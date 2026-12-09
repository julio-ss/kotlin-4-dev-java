package br.jss.filezire.shared.dto

import br.jss.filezire.shared.VersionStatus
import kotlinx.serialization.Serializable

@Serializable
data class AuditEntryDto(
    val id: Long,
    val user: String?,
    val action: String,
    val targetType: String?,
    val targetId: String?,
    val details: String?,
    val at: String,
)

@Serializable
data class SearchResultDto(
    val versionId: String,
    val productId: String,
    val productName: String,
    val categoryName: String,
    val versionNumber: String,
    val status: VersionStatus,
    val publishedAt: String?,
    val releaseType: br.jss.filezire.shared.ReleaseType = br.jss.filezire.shared.ReleaseType.PRODUCTION,
    /** Trecho do release notes com os termos encontrados entre « ». */
    val snippet: String,
)
