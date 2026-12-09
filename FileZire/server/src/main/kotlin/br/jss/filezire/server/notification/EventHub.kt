package br.jss.filezire.server.notification

import br.jss.filezire.server.AppJson
import br.jss.filezire.shared.dto.NotificationDto
import br.jss.filezire.shared.dto.ServerEvent
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Conexões WebSocket abertas por usuário (um usuário pode ter vários clientes). */
class EventHub {
    private val sessions = ConcurrentHashMap<UUID, MutableSet<WebSocketSession>>()

    fun register(userId: UUID, session: WebSocketSession) {
        sessions.computeIfAbsent(userId) { ConcurrentHashMap.newKeySet() }.add(session)
    }

    fun unregister(userId: UUID, session: WebSocketSession) {
        sessions.computeIfPresent(userId) { _, set -> set.remove(session); if (set.isEmpty()) null else set }
    }

    fun connected(userId: UUID): Int = sessions[userId]?.size ?: 0

    /** Usuários com o FileZire aberto agora → nº de janelas/PCs conectados. */
    fun connectedUsers(): Map<UUID, Int> = sessions.mapValues { it.value.size }.filterValues { it > 0 }

    fun push(userId: UUID, notification: NotificationDto?, unread: Long) {
        val text = AppJson.encodeToString(ServerEvent.serializer(), ServerEvent(notification, unread))
        // trySend não bloqueia: cliente lento perde o evento em tempo real, mas recebe as pendências ao reconectar.
        sessions[userId]?.forEach { it.outgoing.trySend(Frame.Text(text)) }
    }
}
