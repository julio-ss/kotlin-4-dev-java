package br.jss.filezire.server.error

import br.jss.filezire.shared.ApiError
import br.jss.filezire.shared.ErrorCode
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("br.jss.filezire.server.error")

/** Converte toda falha em JSON [ApiError]; nunca expõe stacktrace ao cliente. */
fun Application.installErrorHandling() {
    install(StatusPages) {
        exception<ApiException> { call, e ->
            call.respond(e.status, e.toApiError())
        }
        exception<BadRequestException> { call, e ->
            log.debug("Requisição inválida", e)
            call.respond(HttpStatusCode.BadRequest, ApiError(ErrorCode.VALIDATION, "Requisição inválida"))
        }
        exception<Throwable> { call, e ->
            log.error("Erro não tratado em ${call.request.local.uri}", e)
            call.respond(HttpStatusCode.InternalServerError, ApiError(ErrorCode.INTERNAL, "Erro interno no servidor"))
        }
        status(HttpStatusCode.NotFound) { call, _ ->
            call.respond(HttpStatusCode.NotFound, ApiError(ErrorCode.NOT_FOUND, "Recurso não encontrado"))
        }
        status(HttpStatusCode.Unauthorized) { call, _ ->
            call.respond(HttpStatusCode.Unauthorized, ApiError(ErrorCode.UNAUTHORIZED, "Sessão inválida ou expirada"))
        }
    }
}
