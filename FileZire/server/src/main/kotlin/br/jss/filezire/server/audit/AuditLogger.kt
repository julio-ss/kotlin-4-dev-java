package br.jss.filezire.server.audit

import br.jss.filezire.server.db.AuditLog
import org.jetbrains.exposed.sql.insert
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** Registra ações relevantes. Sempre chamado dentro da transação da própria ação. */
class AuditLogger(private val clock: Clock) {

    fun log(
        userId: UUID?,
        action: String,
        targetType: String? = null,
        targetId: Any? = null,
        details: Map<String, String> = emptyMap(),
    ) {
        AuditLog.insert {
            it[AuditLog.userId] = userId
            it[AuditLog.action] = action
            it[AuditLog.targetType] = targetType
            it[AuditLog.targetId] = targetId?.toString()
            it[AuditLog.details] = details.takeIf { d -> d.isNotEmpty() }
                ?.let { d -> JsonObject(d.mapValues { (_, v) -> JsonPrimitive(v) }).toString() }
            it[createdAt] = OffsetDateTime.now(clock)
        }
    }
}

object AuditActions {
    const val LOGIN_SUCCESS = "LOGIN_SUCCESS"
    const val LOGIN_FAILED = "LOGIN_FAILED"
    const val ACCOUNT_LOCKED = "ACCOUNT_LOCKED"
    const val PASSWORD_CHANGED = "PASSWORD_CHANGED"
    const val REFRESH_REUSE_DETECTED = "REFRESH_REUSE_DETECTED"
    const val ADMIN_BOOTSTRAPPED = "ADMIN_BOOTSTRAPPED"
    const val USER_CREATED = "USER_CREATED"
    const val USER_UPDATED = "USER_UPDATED"
}
