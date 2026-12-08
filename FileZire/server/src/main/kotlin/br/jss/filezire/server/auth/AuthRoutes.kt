package br.jss.filezire.server.auth

import br.jss.filezire.server.error.ApiException
import br.jss.filezire.server.io
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.dto.ChangePasswordRequest
import br.jss.filezire.shared.dto.CreateUserRequest
import br.jss.filezire.shared.dto.LoginRequest
import br.jss.filezire.shared.dto.RefreshRequest
import br.jss.filezire.shared.dto.UpdateUserRequest
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import java.util.UUID

fun Route.authRoutes(auth: AuthService) {
    route("/auth") {
        post("/login") {
            val req = call.receive<LoginRequest>()
            call.respond(io { auth.login(req.login, req.password) })
        }
        post("/refresh") {
            val req = call.receive<RefreshRequest>()
            call.respond(io { auth.refresh(req.refreshToken) })
        }
        post("/logout") {
            val req = call.receive<RefreshRequest>()
            io { auth.logout(req.refreshToken) }
            call.respond(HttpStatusCode.NoContent)
        }
        authorized(allowPendingPasswordChange = true) {
            get("/me") { call.respond(io { auth.me(call.user.id) }) }
            post("/change-password") {
                val req = call.receive<ChangePasswordRequest>()
                call.respond(io { auth.changePassword(call.user.id, req.currentPassword, req.newPassword) })
            }
        }
    }
}

fun Route.adminUserRoutes(users: UserService) {
    authorized(Role.ADMIN) {
        route("/admin/users") {
            get { call.respond(io { users.list() }) }
            post {
                val req = call.receive<CreateUserRequest>()
                call.respond(HttpStatusCode.Created, io { users.create(call.user.id, req) })
            }
            put("/{id}") {
                val id = call.parameters["id"].toUuidOrNotFound("Usuário")
                val req = call.receive<UpdateUserRequest>()
                call.respond(io { users.update(call.user.id, id, req) })
            }
        }
    }
}

fun String?.toUuidOrNotFound(what: String): UUID =
    this?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: throw ApiException.notFound(what)
