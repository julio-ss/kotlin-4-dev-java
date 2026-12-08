package br.jss.filezire.server.auth

import br.jss.filezire.server.audit.AuditActions
import br.jss.filezire.server.audit.AuditLogger
import br.jss.filezire.server.db.Db
import br.jss.filezire.server.db.Users
import br.jss.filezire.server.error.ApiException
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.dto.TokenPair
import br.jss.filezire.shared.dto.UserDto
import io.ktor.http.HttpStatusCode
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.insertAndGetId
import org.jetbrains.exposed.sql.lowerCase
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** Usuário autenticado de uma requisição. Carregado do banco a cada chamada (perfil/ativo sempre atuais). */
data class UserPrincipal(
    val id: UUID,
    val login: String,
    val displayName: String,
    val role: Role,
    val mustChangePassword: Boolean,
)

class AuthService(
    private val db: Db,
    private val hasher: PasswordHasher,
    private val jwt: JwtService,
    private val refreshTokens: RefreshTokenStore,
    private val audit: AuditLogger,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(AuthService::class.java)

    fun login(login: String, password: String): TokenPair {
        // Resultado decidido dentro da transação; a exceção é lançada fora para o registro de falha ser gravado.
        val outcome: Result<TokenPair> = db.tx {
            val row = Users.selectAll().where { Users.login.lowerCase() eq login.trim().lowercase() }.forUpdate().singleOrNull()
            if (row == null) {
                hasher.burnTime(password)
                audit.log(null, AuditActions.LOGIN_FAILED, "user", null, mapOf("login" to login.take(64)))
                return@tx Result.failure(invalidCredentials())
            }
            val userId = row[Users.id].value
            val now = OffsetDateTime.now(clock)
            row[Users.lockedUntil]?.let { if (it.isAfter(now)) return@tx Result.failure(locked(it)) }

            if (!hasher.verify(password, row[Users.passwordHash])) {
                val attempts = row[Users.failedAttempts] + 1
                if (attempts >= MAX_FAILED_ATTEMPTS) {
                    val until = now.plus(LOCK_DURATION)
                    Users.update({ Users.id eq userId }) { it[failedAttempts] = 0; it[lockedUntil] = until }
                    audit.log(userId, AuditActions.ACCOUNT_LOCKED, "user", userId)
                    return@tx Result.failure(locked(until))
                }
                Users.update({ Users.id eq userId }) { it[failedAttempts] = attempts }
                audit.log(userId, AuditActions.LOGIN_FAILED, "user", userId)
                return@tx Result.failure(invalidCredentials())
            }
            if (!row[Users.active]) {
                return@tx Result.failure(
                    ApiException(HttpStatusCode.Forbidden, ErrorCode.ACCOUNT_DISABLED, "Usuário desativado. Procure o administrador.")
                )
            }
            Users.update({ Users.id eq userId }) { it[failedAttempts] = 0; it[lockedUntil] = null }
            audit.log(userId, AuditActions.LOGIN_SUCCESS, "user", userId)
            Result.success(tokenPair(row, refreshTokens.issueInTx(userId)))
        }
        return outcome.getOrThrow()
    }

    fun refresh(refreshToken: String): TokenPair {
        return when (val r = refreshTokens.rotate(refreshToken)) {
            is RefreshTokenStore.RotateResult.Ok -> db.tx {
                val row = findRow(r.userId)
                if (row == null || !row[Users.active]) {
                    refreshTokens.revokeAllInTx(r.userId)
                    throw sessionExpired()
                }
                tokenPair(row, r.newToken)
            }
            is RefreshTokenStore.RotateResult.ReuseDetected -> {
                log.warn("Reuso de refresh token detectado para o usuário {}; todas as sessões foram revogadas", r.userId)
                db.tx { audit.log(r.userId, AuditActions.REFRESH_REUSE_DETECTED, "user", r.userId) }
                throw sessionExpired()
            }
            RefreshTokenStore.RotateResult.Invalid -> throw sessionExpired()
        }
    }

    fun logout(refreshToken: String) = refreshTokens.revoke(refreshToken)

    /** Troca a senha, encerra todas as outras sessões e devolve um novo par de tokens. */
    fun changePassword(userId: UUID, current: String, new: String): TokenPair = db.tx {
        val row = findRow(userId) ?: throw sessionExpired()
        if (!hasher.verify(current, row[Users.passwordHash])) {
            throw ApiException(HttpStatusCode.BadRequest, ErrorCode.INVALID_CREDENTIALS, "Senha atual incorreta")
        }
        validateNewPassword(new)
        if (current == new) throw ApiException.validation("A nova senha deve ser diferente da atual")
        Users.update({ Users.id eq userId }) {
            it[passwordHash] = hasher.hash(new)
            it[mustChangePassword] = false
        }
        refreshTokens.revokeAllInTx(userId)
        audit.log(userId, AuditActions.PASSWORD_CHANGED, "user", userId)
        tokenPair(findRow(userId)!!, refreshTokens.issueInTx(userId))
    }

    /** Usado pela autenticação JWT: null se o usuário não existe mais ou está inativo. */
    fun principal(userId: UUID): UserPrincipal? = db.tx {
        findRow(userId)?.takeIf { it[Users.active] }?.let {
            UserPrincipal(it[Users.id].value, it[Users.login], it[Users.displayName], it[Users.role], it[Users.mustChangePassword])
        }
    }

    fun me(userId: UUID): UserDto = db.tx { findRow(userId)?.toUserDto() ?: throw ApiException.notFound("Usuário") }

    /** Cria o administrador inicial se não houver nenhum ADMIN. */
    fun bootstrapAdmin(login: String, password: String?) {
        db.tx {
            val hasAdmin = Users.selectAll().where { Users.role eq Role.ADMIN }.limit(1).any()
            if (hasAdmin) return@tx
            requireNotNull(password) {
                "Nenhum administrador cadastrado: defina FILEZIRE_ADMIN_PASSWORD para criar o administrador inicial"
            }
            validateNewPassword(password)
            val id = Users.insertAndGetId {
                it[Users.login] = login
                it[displayName] = "Administrador"
                it[passwordHash] = hasher.hash(password)
                it[role] = Role.ADMIN
                it[active] = true
                it[mustChangePassword] = true
                it[failedAttempts] = 0
                it[createdAt] = OffsetDateTime.now(clock)
            }
            audit.log(id.value, AuditActions.ADMIN_BOOTSTRAPPED, "user", id.value)
            log.info("Administrador inicial '{}' criado; troca de senha obrigatória no primeiro login", login)
        }
    }

    private fun tokenPair(row: ResultRow, refreshToken: String) = TokenPair(
        accessToken = jwt.issueAccessToken(row[Users.id].value, row[Users.role]),
        refreshToken = refreshToken,
        expiresInSeconds = JwtService.ACCESS_TTL.seconds,
        user = row.toUserDto(),
    )

    private fun findRow(userId: UUID) = Users.selectAll().where { Users.id eq userId }.singleOrNull()

    private fun invalidCredentials() =
        ApiException(HttpStatusCode.Unauthorized, ErrorCode.INVALID_CREDENTIALS, "Login ou senha inválidos")

    private fun locked(until: OffsetDateTime): ApiException {
        val minutes = Duration.between(OffsetDateTime.now(clock), until).toMinutes().coerceAtLeast(1)
        return ApiException(
            HttpStatusCode.Locked, ErrorCode.ACCOUNT_LOCKED,
            "Conta bloqueada após várias tentativas. Tente novamente em $minutes minuto(s).",
            mapOf("lockedUntil" to until.toString()),
        )
    }

    private fun sessionExpired() =
        ApiException(HttpStatusCode.Unauthorized, ErrorCode.UNAUTHORIZED, "Sessão expirada. Faça login novamente.")

    companion object {
        const val MAX_FAILED_ATTEMPTS = 5
        const val MIN_PASSWORD_LENGTH = 10
        val LOCK_DURATION: Duration = Duration.ofMinutes(15)

        fun validateNewPassword(password: String) {
            if (password.length < MIN_PASSWORD_LENGTH) {
                throw ApiException.validation("A senha deve ter pelo menos $MIN_PASSWORD_LENGTH caracteres")
            }
        }
    }
}

fun ResultRow.toUserDto() = UserDto(
    id = this[Users.id].value.toString(),
    login = this[Users.login],
    displayName = this[Users.displayName],
    role = this[Users.role],
    active = this[Users.active],
    mustChangePassword = this[Users.mustChangePassword],
)
