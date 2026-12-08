package br.jss.filezire.server.auth

import br.jss.filezire.server.audit.AuditActions
import br.jss.filezire.server.audit.AuditLogger
import br.jss.filezire.server.db.Db
import br.jss.filezire.server.db.DefaultSubscriptions
import br.jss.filezire.server.db.Subscriptions
import br.jss.filezire.server.db.Users
import br.jss.filezire.server.error.ApiException
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.dto.CreateUserRequest
import br.jss.filezire.shared.dto.UpdateUserRequest
import br.jss.filezire.shared.dto.UserDto
import io.ktor.http.HttpStatusCode
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.insertAndGetId
import org.jetbrains.exposed.sql.lowerCase
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** Administração de usuários (somente Admin). */
class UserService(
    private val db: Db,
    private val hasher: PasswordHasher,
    private val refreshTokens: RefreshTokenStore,
    private val audit: AuditLogger,
    private val clock: Clock,
) {
    fun list(): List<UserDto> = db.tx {
        Users.selectAll().orderBy(Users.login to SortOrder.ASC).map { it.toUserDto() }
    }

    fun create(adminId: UUID, req: CreateUserRequest): UserDto = db.tx {
        val login = req.login.trim()
        if (!LOGIN_PATTERN.matches(login)) {
            throw ApiException.validation("Login deve ter de 3 a 64 caracteres: letras, números, ponto, hífen ou sublinhado")
        }
        val displayName = validDisplayName(req.displayName)
        AuthService.validateNewPassword(req.temporaryPassword)
        if (Users.selectAll().where { Users.login.lowerCase() eq login.lowercase() }.any()) {
            throw ApiException(HttpStatusCode.Conflict, ErrorCode.VALIDATION, "Já existe um usuário com o login '$login'")
        }
        val id = Users.insertAndGetId {
            it[Users.login] = login
            it[Users.displayName] = displayName
            it[passwordHash] = hasher.hash(req.temporaryPassword)
            it[role] = req.role
            it[active] = true
            it[mustChangePassword] = true
            it[failedAttempts] = 0
            it[createdAt] = OffsetDateTime.now(clock)
        }.value
        DefaultSubscriptions.selectAll().forEach { d ->
            Subscriptions.insert { it[userId] = id; it[categoryId] = d[DefaultSubscriptions.categoryId] }
        }
        audit.log(adminId, AuditActions.USER_CREATED, "user", id, mapOf("login" to login, "role" to req.role.name))
        Users.selectAll().where { Users.id eq id }.single().toUserDto()
    }

    fun update(adminId: UUID, userId: UUID, req: UpdateUserRequest): UserDto = db.tx {
        val row = Users.selectAll().where { Users.id eq userId }.forUpdate().singleOrNull()
            ?: throw ApiException.notFound("Usuário")
        val wasActiveAdmin = row[Users.role] == Role.ADMIN && row[Users.active]
        val losesAdmin = (req.role != null && req.role != Role.ADMIN) || req.active == false
        if (wasActiveAdmin && losesAdmin) {
            val otherActiveAdmins = Users.selectAll()
                .where { (Users.role eq Role.ADMIN) and (Users.active eq true) and (Users.id neq userId) }
                .forUpdate().toList().size // trava as linhas: dois admins não se rebaixam ao mesmo tempo
            if (otherActiveAdmins == 0) {
                throw ApiException.invalidState("Não é possível remover o último administrador ativo")
            }
        }
        if (req.resetPassword != null && userId == adminId) {
            // Redefinir a própria senha gera uma temporária e exige troca: o admin ficaria trancado fora.
            throw ApiException.validation("Para trocar a sua própria senha, use \"Alterar minha senha\" em Preferências")
        }
        req.resetPassword?.let(AuthService::validateNewPassword)
        val displayName = req.displayName?.let(::validDisplayName)

        Users.update({ Users.id eq userId }) {
            displayName?.let { v -> it[Users.displayName] = v }
            req.role?.let { v -> it[role] = v }
            req.active?.let { v -> it[active] = v }
            req.resetPassword?.let { v ->
                it[passwordHash] = hasher.hash(v)
                it[mustChangePassword] = true
                it[failedAttempts] = 0
                it[lockedUntil] = null
            }
        }
        if (req.active == false || req.resetPassword != null || req.role != null) {
            refreshTokens.revokeAllInTx(userId)
        }
        val changes = buildMap {
            displayName?.let { put("displayName", it) }
            req.role?.let { put("role", it.name) }
            req.active?.let { put("active", it.toString()) }
            if (req.resetPassword != null) put("passwordReset", "true")
        }
        audit.log(adminId, AuditActions.USER_UPDATED, "user", userId, changes)
        Users.selectAll().where { Users.id eq userId }.single().toUserDto()
    }

    private fun validDisplayName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > 128) throw ApiException.validation("Nome deve ter de 1 a 128 caracteres")
        return trimmed
    }

    companion object {
        private val LOGIN_PATTERN = Regex("^[A-Za-z0-9._-]{3,64}$")
    }
}
