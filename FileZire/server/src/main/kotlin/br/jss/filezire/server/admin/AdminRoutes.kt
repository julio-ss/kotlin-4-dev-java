package br.jss.filezire.server.admin

import br.jss.filezire.server.auth.authorized
import br.jss.filezire.server.io
import br.jss.filezire.shared.Role
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

fun Route.searchAndAuditRoutes(search: SearchService, audit: AuditService) {
    authorized {
        get("/search") {
            val q = call.request.queryParameters["q"].orEmpty()
            call.respond(io { search.search(q) })
        }
    }
    authorized(Role.ADMIN) {
        get("/admin/audit") {
            val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: 100
            val before = call.request.queryParameters["before"]?.toLongOrNull()
            call.respond(io { audit.list(limit, before) })
        }
    }
}
