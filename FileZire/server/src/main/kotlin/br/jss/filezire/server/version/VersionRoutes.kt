package br.jss.filezire.server.version

import br.jss.filezire.server.auth.authorized
import br.jss.filezire.server.auth.toUuidOrNotFound
import br.jss.filezire.server.auth.user
import br.jss.filezire.server.io
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.dto.CreateVersionRequest
import br.jss.filezire.shared.dto.DiscontinueRequest
import br.jss.filezire.shared.dto.PublishRequest
import br.jss.filezire.shared.dto.UpdateReleaseNotesRequest
import br.jss.filezire.shared.dto.VersionCheckRequest
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.request.receiveNullable
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put

fun Route.versionRoutes(versions: VersionService) {
    authorized {
        get("/versions/{id}") {
            call.respond(io { versions.detail(call.parameters["id"].toUuidOrNotFound("Versão"), call.user) })
        }
        get("/versions/{id}/release-notes/revisions") {
            call.respond(io { versions.revisions(call.parameters["id"].toUuidOrNotFound("Versão"), call.user) })
        }
    }
    authorized(Role.PUBLISHER, Role.ADMIN) {
        post("/versions/check") {
            val req = call.receive<VersionCheckRequest>()
            call.respond(io { versions.check(req) })
        }
        post("/versions") {
            val req = call.receive<CreateVersionRequest>()
            call.respond(HttpStatusCode.Created, io { versions.create(call.user, req) })
        }
        put("/versions/{id}/release-notes") {
            val id = call.parameters["id"].toUuidOrNotFound("Versão")
            val req = call.receive<UpdateReleaseNotesRequest>()
            io { versions.updateReleaseNotes(call.user, id, req.notes, req.reason) }
            call.respond(HttpStatusCode.NoContent)
        }
        post("/versions/{id}/publish") {
            val id = call.parameters["id"].toUuidOrNotFound("Versão")
            val req = runCatching { call.receiveNullable<PublishRequest>() }.getOrNull() ?: PublishRequest()
            io { versions.publish(call.user, id, req.reservation) }
            call.respond(io { versions.detail(id, call.user) })
        }
        delete("/versions/{id}") {
            io { versions.deleteDraft(call.user, call.parameters["id"].toUuidOrNotFound("Versão")) }
            call.respond(HttpStatusCode.NoContent)
        }
    }
    authorized(Role.ADMIN) {
        post("/versions/{id}/release-type") {
            val id = call.parameters["id"].toUuidOrNotFound("Versão")
            val req = call.receive<br.jss.filezire.shared.dto.ChangeReleaseTypeRequest>()
            io { versions.changeReleaseType(call.user, id, req.releaseType, req.reason) }
            call.respond(io { versions.detail(id, call.user) })
        }
        post("/versions/{id}/discontinue") {
            val id = call.parameters["id"].toUuidOrNotFound("Versão")
            val req = call.receive<DiscontinueRequest>()
            io { versions.discontinue(call.user, id, req.reason) }
            call.respond(io { versions.detail(id, call.user) })
        }
    }
}
