package br.jss.filezire.server

import br.jss.filezire.server.auth.AUTH_ACCESS
import br.jss.filezire.server.auth.adminUserRoutes
import br.jss.filezire.server.auth.authRoutes
import br.jss.filezire.server.catalog.catalogRoutes
import br.jss.filezire.server.admin.searchAndAuditRoutes
import br.jss.filezire.server.notification.notificationRoutes
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import kotlin.time.Duration.Companion.seconds
import br.jss.filezire.server.upload.downloadRoutes
import br.jss.filezire.server.upload.uploadRoutes
import br.jss.filezire.server.version.versionRoutes
import io.ktor.server.plugins.partialcontent.PartialContent
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import br.jss.filezire.server.error.installErrorHandling
import br.jss.filezire.shared.ApiError
import br.jss.filezire.shared.ErrorCode
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import org.slf4j.event.Level
import java.util.UUID

val AppJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

fun Application.fileZireModule(services: Services) {
    install(ContentNegotiation) { json(AppJson) }
    install(CallLogging) { level = Level.INFO }
    install(DefaultHeaders) { header("X-Content-Type-Options", "nosniff") }
    install(PartialContent)
    install(WebSockets) {
        pingPeriod = 30.seconds
        timeout = 90.seconds
    }
    installErrorHandling()

    install(Authentication) {
        jwt(AUTH_ACCESS) {
            verifier(services.jwt.verifier)
            validate { credential ->
                val id = credential.payload.subject?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                id?.let { io { services.auth.principal(it) } }
            }
            challenge { _, _ ->
                call.respond(HttpStatusCode.Unauthorized, ApiError(ErrorCode.UNAUTHORIZED, "Sessão inválida ou expirada"))
            }
        }
    }

    routing {
        get("/health") { call.respond(mapOf("status" to "ok")) }
        authRoutes(services.auth)
        adminUserRoutes(services.users)
        catalogRoutes(services.catalog)
        versionRoutes(services.versions)
        uploadRoutes(services.uploads)
        downloadRoutes(services.db, services.storage)
        notificationRoutes(services.notifications, services.hub)
        searchAndAuditRoutes(services.search, services.auditQuery)
    }
}
