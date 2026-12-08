package br.jss.filezire.server.notification

import br.jss.filezire.server.auth.authorized
import br.jss.filezire.server.auth.toUuidOrNotFound
import br.jss.filezire.server.auth.user
import br.jss.filezire.server.io
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.dto.SubscriptionsDto
import br.jss.filezire.shared.dto.UnreadCountDto
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.websocket.webSocket
import kotlinx.coroutines.channels.consumeEach

fun Route.notificationRoutes(notifications: NotificationService, hub: EventHub) {
    authorized {
        get("/subscriptions") { call.respond(SubscriptionsDto(io { notifications.subscriptions(call.user.id) })) }
        put("/subscriptions") {
            val req = call.receive<SubscriptionsDto>()
            call.respond(SubscriptionsDto(io { notifications.setSubscriptions(call.user.id, req.categoryIds) }))
        }
        get("/notifications") {
            val unreadOnly = call.request.queryParameters["unread"] == "true"
            call.respond(io { notifications.list(call.user.id, unreadOnly) })
        }
        get("/notifications/unread-count") { call.respond(UnreadCountDto(io { notifications.unreadCount(call.user.id) })) }
        post("/notifications/{id}/read") {
            io { notifications.markRead(call.user.id, call.parameters["id"].toUuidOrNotFound("Notificação")) }
            call.respond(HttpStatusCode.NoContent)
        }
        post("/notifications/read-all") {
            io { notifications.markAllRead(call.user.id) }
            call.respond(HttpStatusCode.NoContent)
        }
        webSocket("/events") {
            val userId = call.user.id
            hub.register(userId, this)
            try {
                hub.push(userId, null, io { notifications.unreadCount(userId) }) // estado inicial
                incoming.consumeEach { } // o cliente não envia nada; mantém a conexão até fechar
            } finally {
                hub.unregister(userId, this)
            }
        }
    }
    authorized(Role.ADMIN) {
        get("/admin/default-subscriptions") { call.respond(SubscriptionsDto(io { notifications.defaultSubscriptions() })) }
        put("/admin/default-subscriptions") {
            val req = call.receive<SubscriptionsDto>()
            call.respond(SubscriptionsDto(io { notifications.setDefaultSubscriptions(req.categoryIds) }))
        }
    }
}
