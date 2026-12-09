package br.jss.filezire.shared.dto

import kotlinx.serialization.Serializable

@Serializable
enum class NotificationKind { PUBLISHED, DISCONTINUED }

@Serializable
data class NotificationDto(
    val id: String,
    val kind: NotificationKind,
    val versionId: String,
    val productName: String,
    val versionNumber: String,
    val releaseType: br.jss.filezire.shared.ReleaseType = br.jss.filezire.shared.ReleaseType.PRODUCTION,
    val categoryId: String,
    val categoryName: String,
    /** Quem publicou ou descontinuou. */
    val actor: String,
    /** Motivo da descontinuação. */
    val reason: String? = null,
    val createdAt: String,
    val read: Boolean,
)

@Serializable
data class SubscriptionsDto(val categoryIds: List<String>)

@Serializable
data class UnreadCountDto(val unread: Long)

/** Mensagens enviadas pelo servidor no WebSocket /events. */
@Serializable
data class ServerEvent(
    val notification: NotificationDto? = null,
    val unread: Long? = null,
)
