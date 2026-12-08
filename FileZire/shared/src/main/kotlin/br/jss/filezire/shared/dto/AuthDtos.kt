package br.jss.filezire.shared.dto

import br.jss.filezire.shared.Role
import kotlinx.serialization.Serializable

@Serializable
data class LoginRequest(val login: String, val password: String)

@Serializable
data class RefreshRequest(val refreshToken: String)

@Serializable
data class ChangePasswordRequest(val currentPassword: String, val newPassword: String)

@Serializable
data class UserDto(
    val id: String,
    val login: String,
    val displayName: String,
    val role: Role,
    val active: Boolean,
    val mustChangePassword: Boolean,
)

@Serializable
data class TokenPair(
    val accessToken: String,
    val refreshToken: String,
    val expiresInSeconds: Long,
    val user: UserDto,
)

/** Admin: criar usuário com senha temporária (troca obrigatória no primeiro login). */
@Serializable
data class CreateUserRequest(
    val login: String,
    val displayName: String,
    val role: Role,
    val temporaryPassword: String,
)

/** Admin: alterar perfil, nome ou ativar/desativar. Campos nulos não são alterados. */
@Serializable
data class UpdateUserRequest(
    val displayName: String? = null,
    val role: Role? = null,
    val active: Boolean? = null,
    val resetPassword: String? = null,
)
