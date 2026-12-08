package br.jss.filezire.shared

import kotlinx.serialization.Serializable

@Serializable
enum class ErrorCode {
    INVALID_CREDENTIALS,
    ACCOUNT_LOCKED,
    ACCOUNT_DISABLED,
    PASSWORD_CHANGE_REQUIRED,
    UNAUTHORIZED,
    FORBIDDEN,
    NOT_FOUND,
    VALIDATION,
    DUPLICATE_CONFLICT,
    INVALID_STATE,
    HASH_MISMATCH,
    INSUFFICIENT_STORAGE,
    INTERNAL,
}

/** Corpo padrão de toda resposta de erro da API. [message] é em português, pronta para exibir. */
@Serializable
data class ApiError(
    val code: ErrorCode,
    val message: String,
    val details: Map<String, String> = emptyMap(),
    /** Preenchido quando [code] == [ErrorCode.DUPLICATE_CONFLICT]. */
    val conflicts: List<br.jss.filezire.shared.dto.DuplicateConflict> = emptyList(),
)
