package br.jss.filezire.server.version

import br.jss.filezire.server.db.NotificationType
import java.util.UUID

data class VersionEvent(
    val type: NotificationType,
    val versionId: UUID,
    val categoryId: UUID,
    val productName: String,
    val versionNumber: String,
    val actorId: UUID,
    val actorName: String,
    val reason: String? = null,
)

/**
 * Ponto de extensão para publicação/descontinuação.
 * [inTransaction] roda na mesma transação da mudança de status (ex.: criar notificações);
 * [afterCommit] roda depois que a transação foi confirmada (ex.: enviar pelo WebSocket).
 */
interface VersionListener {
    fun inTransaction(event: VersionEvent) {}
    fun afterCommit(event: VersionEvent) {}
}
