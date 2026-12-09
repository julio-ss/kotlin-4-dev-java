package br.jss.filezire.shared.dto

import br.jss.filezire.shared.ConflictType
import br.jss.filezire.shared.FileRole
import br.jss.filezire.shared.ReleaseType
import br.jss.filezire.shared.VersionStatus
import kotlinx.serialization.Serializable

/** Arquivo local descrito pelo cliente antes do envio (hash calculado localmente). */
@Serializable
data class FileDescriptor(
    val name: String,
    val sha256: String,
    val size: Long,
    val role: FileRole = FileRole.MAIN,
)

@Serializable
data class DuplicateConflict(
    val type: ConflictType,
    val productName: String,
    val versionNumber: String,
    val versionId: String,
    /** Preenchido para [ConflictType.CONTENT]: nome do arquivo já existente. */
    val existingFileName: String? = null,
    /** Preenchido para [ConflictType.CONTENT]: nome do arquivo local que conflita. */
    val localFileName: String? = null,
)

@Serializable
data class VersionCheckRequest(
    val productId: String,
    val number: String,
    val files: List<FileDescriptor>,
)

@Serializable
data class VersionCheckResponse(val conflicts: List<DuplicateConflict>)

/** "Duplicidade com ressalva": observação obrigatória (mínimo [MIN_NOTE_LENGTH] caracteres). */
@Serializable
data class ReservationDto(val note: String) {
    companion object {
        const val MIN_NOTE_LENGTH = 20
    }
}

@Serializable
data class CreateVersionRequest(
    val productId: String,
    val number: String,
    val files: List<FileDescriptor>,
    val reservation: ReservationDto? = null,
    /** Obrigatório: Produção ou Teste (nulo é recusado pelo servidor). */
    val releaseType: ReleaseType? = null,
)

/** Um ticket por arquivo. [uploadId] nulo = conteúdo já existe no servidor, nada a enviar. */
@Serializable
data class UploadTicket(
    val fileName: String,
    val sha256: String,
    val size: Long,
    val uploadId: String?,
    val partSize: Long,
)

@Serializable
data class CreateVersionResponse(
    val versionId: String,
    val uploads: List<UploadTicket>,
)

@Serializable
data class ReleaseNotesDto(
    val news: String = "",
    val fixes: String = "",
    val knownIssues: String = "",
    val compatibility: String = "",
    val freeText: String = "",
)

@Serializable
data class VersionSummaryDto(
    val id: String,
    val productId: String,
    val number: String,
    val status: VersionStatus,
    val createdBy: String,
    val publishedBy: String?,
    val publishedAt: String?,
    val duplicateWithReservation: Boolean,
    val releaseType: ReleaseType = ReleaseType.PRODUCTION,
)

@Serializable
data class VersionFileDto(
    val id: String,
    val name: String,
    val size: Long,
    val sha256: String,
    val role: FileRole,
)

@Serializable
data class VersionDetailDto(
    val id: String,
    val productId: String,
    val productName: String,
    val categoryId: String,
    val categoryName: String,
    val number: String,
    val status: VersionStatus,
    val releaseType: ReleaseType = ReleaseType.PRODUCTION,
    val createdBy: String,
    val publishedBy: String?,
    val publishedAt: String?,
    val reservationNote: String?,
    val reservationBy: String?,
    val reservationAt: String?,
    val discontinuedReason: String?,
    val discontinuedBy: String?,
    val discontinuedAt: String?,
    val files: List<VersionFileDto>,
    val releaseNotes: ReleaseNotesDto,
    /** Quantas vezes o release notes publicado foi corrigido pelo Admin. */
    val releaseNotesRevision: Int = 0,
    /** Uploads ainda pendentes (só para rascunhos). */
    val pendingUploads: List<UploadTicket> = emptyList(),
)

/** Rascunho: autor ou Admin, sem motivo. Publicada: só Admin, com [reason] obrigatório (gera histórico). */
@Serializable
data class UpdateReleaseNotesRequest(
    val notes: ReleaseNotesDto,
    val reason: String? = null,
)

@Serializable
data class ReleaseNotesRevisionDto(
    val revision: Int,
    val previous: ReleaseNotesDto,
    val editedBy: String,
    val editedAt: String,
    val reason: String,
)

/** [reservation] permite publicar quando surgiu duplicidade depois da criação do rascunho. */
@Serializable
data class PublishRequest(val reservation: ReservationDto? = null)

@Serializable
data class DiscontinueRequest(val reason: String)

/** Admin reclassifica a versão (ex.: build de teste aprovado para produção); [reason] obrigatório. */
@Serializable
data class ChangeReleaseTypeRequest(val releaseType: ReleaseType, val reason: String)
