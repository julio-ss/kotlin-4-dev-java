package br.jss.filezire.server.error

import br.jss.filezire.shared.ApiError
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.dto.DuplicateConflict
import io.ktor.http.HttpStatusCode

/** Erro de negócio com status HTTP e corpo [ApiError]. [message] é exibida ao usuário (português). */
class ApiException(
    val status: HttpStatusCode,
    val code: ErrorCode,
    override val message: String,
    val details: Map<String, String> = emptyMap(),
    val conflicts: List<DuplicateConflict> = emptyList(),
) : RuntimeException(message) {

    fun toApiError() = ApiError(code, message, details, conflicts)

    companion object {
        fun notFound(what: String) = ApiException(HttpStatusCode.NotFound, ErrorCode.NOT_FOUND, "$what não encontrado(a)")
        fun forbidden(message: String = "Você não tem permissão para esta ação") =
            ApiException(HttpStatusCode.Forbidden, ErrorCode.FORBIDDEN, message)
        fun validation(message: String, details: Map<String, String> = emptyMap()) =
            ApiException(HttpStatusCode.BadRequest, ErrorCode.VALIDATION, message, details)
        fun invalidState(message: String) = ApiException(HttpStatusCode.Conflict, ErrorCode.INVALID_STATE, message)
    }
}
