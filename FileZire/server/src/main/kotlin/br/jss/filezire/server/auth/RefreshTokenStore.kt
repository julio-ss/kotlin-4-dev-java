package br.jss.filezire.server.auth

import br.jss.filezire.server.db.Db
import br.jss.filezire.server.db.RefreshTokens
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.util.Base64
import java.util.UUID

/**
 * Refresh tokens opacos e rotativos. Só o SHA-256 é persistido.
 * Reapresentar um token já revogado indica roubo: todos os tokens do usuário são revogados.
 */
class RefreshTokenStore(private val db: Db, private val clock: Clock) {
    private val random = SecureRandom()

    sealed interface RotateResult {
        data class Ok(val userId: UUID, val newToken: String) : RotateResult
        data object Invalid : RotateResult
        data class ReuseDetected(val userId: UUID) : RotateResult
    }

    /** Deve ser chamado dentro de uma transação ([Db.tx]). */
    fun issueInTx(userId: UUID): String {
        val token = newToken()
        val now = OffsetDateTime.now(clock)
        RefreshTokens.insert {
            it[RefreshTokens.userId] = userId
            it[tokenHash] = sha256(token)
            it[expiresAt] = now.plus(TTL)
            it[createdAt] = now
        }
        return token
    }

    fun issue(userId: UUID): String = db.tx { issueInTx(userId) }

    fun rotate(token: String): RotateResult = db.tx {
        val row = RefreshTokens.selectAll().where { RefreshTokens.tokenHash eq sha256(token) }.forUpdate().singleOrNull()
            ?: return@tx RotateResult.Invalid
        val userId = row[RefreshTokens.userId].value
        val now = OffsetDateTime.now(clock)
        when {
            row[RefreshTokens.revokedAt] != null -> {
                revokeAllInTx(userId)
                RotateResult.ReuseDetected(userId)
            }
            !row[RefreshTokens.expiresAt].isAfter(now) -> RotateResult.Invalid
            else -> {
                RefreshTokens.update({ RefreshTokens.id eq row[RefreshTokens.id] }) { it[revokedAt] = now }
                RotateResult.Ok(userId, issueInTx(userId))
            }
        }
    }

    fun revoke(token: String) {
        db.tx {
            RefreshTokens.update({ (RefreshTokens.tokenHash eq sha256(token)) and RefreshTokens.revokedAt.isNull() }) {
                it[revokedAt] = OffsetDateTime.now(clock)
            }
        }
    }

    /** Deve ser chamado dentro de uma transação ([Db.tx]). */
    fun revokeAllInTx(userId: UUID) {
        RefreshTokens.update({ (RefreshTokens.userId eq userId) and RefreshTokens.revokedAt.isNull() }) {
            it[revokedAt] = OffsetDateTime.now(clock)
        }
    }

    private fun newToken(): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        val TTL: Duration = Duration.ofDays(7)

        fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
