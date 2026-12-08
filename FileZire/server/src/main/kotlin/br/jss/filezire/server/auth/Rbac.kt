package br.jss.filezire.server.auth

import br.jss.filezire.server.error.ApiException
import br.jss.filezire.shared.ApiError
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.Role
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.install
import io.ktor.server.auth.AuthenticationChecked
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RouteSelector
import io.ktor.server.routing.RouteSelectorEvaluation
import io.ktor.server.routing.RoutingResolveContext

const val AUTH_ACCESS = "access"

class RoleAuthorizationConfig {
    var roles: Set<Role> = emptySet()
    var allowPendingPasswordChange: Boolean = false
}

private val RoleAuthorization = createRouteScopedPlugin("RoleAuthorization", ::RoleAuthorizationConfig) {
    val roles = pluginConfig.roles
    val allowPending = pluginConfig.allowPendingPasswordChange
    on(AuthenticationChecked) { call ->
        val user = call.principal<UserPrincipal>() ?: return@on // sem principal: a autenticação já respondeu 401
        when {
            user.mustChangePassword && !allowPending -> call.respond(
                HttpStatusCode.Forbidden,
                ApiError(ErrorCode.PASSWORD_CHANGE_REQUIRED, "Troque sua senha antes de continuar"),
            )
            roles.isNotEmpty() && user.role !in roles -> call.respond(
                HttpStatusCode.Forbidden,
                ApiError(ErrorCode.FORBIDDEN, "Você não tem permissão para esta ação"),
            )
        }
    }
}

/** Seletor transparente; instância única por chamada para cada bloco ter seu próprio nó de rota. */
private class AuthorizationSelector(private val description: String) : RouteSelector() {
    override suspend fun evaluate(context: RoutingResolveContext, segmentIndex: Int) = RouteSelectorEvaluation.Transparent
    override fun toString() = "(authorize $description)"
}

/**
 * Rotas que exigem login. [roles] vazio = qualquer perfil autenticado.
 * Usuários com troca de senha pendente só acessam blocos com [allowPendingPasswordChange].
 */
fun Route.authorized(
    vararg roles: Role,
    allowPendingPasswordChange: Boolean = false,
    build: Route.() -> Unit,
) {
    authenticate(AUTH_ACCESS) {
        val child = createChild(AuthorizationSelector(roles.joinToString().ifEmpty { "any" }))
        child.install(RoleAuthorization) {
            this.roles = roles.toSet()
            this.allowPendingPasswordChange = allowPendingPasswordChange
        }
        child.build()
    }
}

val ApplicationCall.user: UserPrincipal
    get() = principal<UserPrincipal>() ?: throw ApiException(HttpStatusCode.Unauthorized, ErrorCode.UNAUTHORIZED, "Não autenticado")
