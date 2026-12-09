package br.jss.filezire.server.version

import br.jss.filezire.server.audit.AuditLogger
import br.jss.filezire.server.auth.UserPrincipal
import br.jss.filezire.server.catalog.CatalogService
import br.jss.filezire.server.catalog.toUuid
import br.jss.filezire.server.db.Blobs
import br.jss.filezire.server.db.Categories
import br.jss.filezire.server.db.Db
import br.jss.filezire.server.db.Locks
import br.jss.filezire.server.db.NotificationType
import br.jss.filezire.server.db.Products
import br.jss.filezire.server.db.ReleaseNotes
import br.jss.filezire.server.db.ReleaseNotesRevisions
import br.jss.filezire.server.db.UploadSessions
import br.jss.filezire.server.db.Users
import br.jss.filezire.server.db.VersionFiles
import br.jss.filezire.server.db.Versions
import br.jss.filezire.server.error.ApiException
import br.jss.filezire.server.storage.BlobStorage
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.UploadStatus
import br.jss.filezire.shared.VersionStatus
import br.jss.filezire.shared.dto.CreateVersionRequest
import br.jss.filezire.shared.dto.CreateVersionResponse
import br.jss.filezire.shared.dto.DuplicateConflict
import br.jss.filezire.shared.dto.FileDescriptor
import br.jss.filezire.shared.dto.ReleaseNotesDto
import br.jss.filezire.shared.dto.ReleaseNotesRevisionDto
import br.jss.filezire.shared.dto.ReservationDto
import br.jss.filezire.shared.dto.UploadTicket
import br.jss.filezire.shared.dto.VersionCheckRequest
import br.jss.filezire.shared.dto.VersionCheckResponse
import br.jss.filezire.shared.dto.VersionDetailDto
import br.jss.filezire.shared.dto.VersionFileDto
import br.jss.filezire.shared.dto.partCount
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.insertAndGetId
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

class VersionService(
    private val db: Db,
    private val storage: BlobStorage,
    private val audit: AuditLogger,
    private val clock: Clock,
    private val partSize: Long,
    private val minFreeBytes: Long,
) {
    private val listeners = mutableListOf<VersionListener>()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    fun addListener(listener: VersionListener) {
        listeners += listener
    }

    fun check(req: VersionCheckRequest): VersionCheckResponse = db.tx {
        val productId = req.productId.toUuid("Produto")
        requireActiveProduct(productId)
        VersionCheckResponse(DuplicateChecker.check(productId, Validation.versionNumber(req.number), Validation.files(req.files)))
    }

    fun create(user: UserPrincipal, req: CreateVersionRequest): CreateVersionResponse = db.tx {
        // Impede que a limpeza apague um blob órfão que este rascunho está reaproveitando.
        exec("SELECT pg_advisory_xact_lock_shared(${Locks.BLOB_GC})")
        val productId = req.productId.toUuid("Produto")
        requireActiveProduct(productId)
        val number = Validation.versionNumber(req.number)
        val releaseType = req.releaseType ?: throw ApiException.validation("Informe se a versão é de Produção ou de Teste")
        val files = Validation.files(req.files)
        val conflicts = DuplicateChecker.check(productId, number, files)
        val note = if (conflicts.isEmpty()) null else Validation.reservation(req.reservation) ?: throw duplicateConflict(conflicts)

        val existing = Blobs.selectAll().where { Blobs.sha256 inList files.map { it.sha256 } }.map { it[Blobs.sha256] }.toSet()
        val bytesToReceive = files.filter { it.sha256 !in existing }.distinctBy { it.sha256 }.sumOf { it.size }
        if (bytesToReceive > 0 && storage.freeBytes() - bytesToReceive < minFreeBytes) {
            throw ApiException(
                HttpStatusCode.InsufficientStorage, ErrorCode.INSUFFICIENT_STORAGE,
                "Espaço insuficiente no servidor para receber os arquivos. Procure o administrador.",
            )
        }

        val now = OffsetDateTime.now(clock)
        val versionId = Versions.insertAndGetId {
            it[Versions.productId] = productId
            it[Versions.number] = number
            it[Versions.releaseType] = releaseType
            it[status] = VersionStatus.DRAFT
            it[createdBy] = user.id
            it[createdAt] = now
            it[lastActivityAt] = now
            it[duplicateReservation] = note != null
            it[reservationNote] = note
            it[reservationBy] = if (note != null) user.id else null
            it[reservationAt] = if (note != null) now else null
        }.value
        ReleaseNotes.insert {
            it[ReleaseNotes.versionId] = versionId
            it[news] = ""; it[fixes] = ""; it[knownIssues] = ""; it[compatibility] = ""; it[freeText] = ""
            it[revision] = 0
        }
        val tickets = files.map { f -> UploadTicket(f.name, f.sha256, f.size, insertFile(versionId, f, user.id, existing, now), partSize) }

        audit.log(user.id, "VERSION_CREATED", "version", versionId, mapOf("number" to number, "product" to productId.toString()))
        if (note != null) {
            audit.log(user.id, "DUPLICATE_RESERVATION", "version", versionId, mapOf("note" to note, "conflicts" to conflicts.size.toString()))
        }
        CreateVersionResponse(versionId.toString(), tickets)
    }

    /** Retorna o id da sessão de upload, ou null se o conteúdo já existe no servidor. */
    private fun insertFile(versionId: UUID, f: FileDescriptor, userId: UUID, existing: Set<String>, now: OffsetDateTime): String? {
        val fileId = VersionFiles.insertAndGetId {
            it[VersionFiles.versionId] = versionId
            it[sha256] = f.sha256
            it[size] = f.size
            it[name] = f.name
            it[role] = f.role
        }
        if (f.sha256 in existing) return null
        return UploadSessions.insertAndGetId {
            it[versionFileId] = fileId
            it[UploadSessions.userId] = userId
            it[sha256] = f.sha256
            it[size] = f.size
            it[UploadSessions.partSize] = this@VersionService.partSize
            it[partCount] = partCount(f.size, this@VersionService.partSize)
            it[status] = UploadStatus.OPEN
            it[restarts] = 0
            it[createdAt] = now
            it[expiresAt] = now.plus(DRAFT_TTL)
        }.value.toString()
    }

    fun detail(versionId: UUID, user: UserPrincipal): VersionDetailDto = db.tx {
        val row = (Versions innerJoin Products innerJoin Categories).selectAll().where { Versions.id eq versionId }.singleOrNull()
            ?: throw ApiException.notFound("Versão")
        ensureVisible(row, user)
        val notes = ReleaseNotes.selectAll().where { ReleaseNotes.versionId eq versionId }.single()
        val files = VersionFiles.selectAll().where { VersionFiles.versionId eq versionId }.orderBy(VersionFiles.name to SortOrder.ASC).toList()
        val stored = Blobs.selectAll().where { Blobs.sha256 inList files.map { it[VersionFiles.sha256] } }.map { it[Blobs.sha256] }.toSet()
        // Pendente = sessão não concluída cujo conteúdo ainda não chegou ao servidor por nenhum caminho.
        val pending = (UploadSessions innerJoin VersionFiles).selectAll()
            .where { (VersionFiles.versionId eq versionId) and (UploadSessions.status neq UploadStatus.COMPLETED) }
            .filter { it[VersionFiles.sha256] !in stored }
            .map {
                UploadTicket(it[VersionFiles.name], it[VersionFiles.sha256], it[VersionFiles.size], it[UploadSessions.id].value.toString(), it[UploadSessions.partSize])
            }
        val names = CatalogService.userNames(
            listOfNotNull(row[Versions.createdBy].value, row[Versions.publishedBy]?.value, row[Versions.reservationBy]?.value, row[Versions.discontinuedBy]?.value)
        )
        VersionDetailDto(
            id = versionId.toString(),
            productId = row[Products.id].value.toString(),
            productName = row[Products.name],
            categoryId = row[Categories.id].value.toString(),
            categoryName = row[Categories.name],
            number = row[Versions.number],
            status = row[Versions.status],
            releaseType = row[Versions.releaseType],
            createdBy = names[row[Versions.createdBy].value] ?: "?",
            publishedBy = row[Versions.publishedBy]?.value?.let { names[it] },
            publishedAt = row[Versions.publishedAt]?.toString(),
            reservationNote = row[Versions.reservationNote],
            reservationBy = row[Versions.reservationBy]?.value?.let { names[it] },
            reservationAt = row[Versions.reservationAt]?.toString(),
            discontinuedReason = row[Versions.discontinuedReason],
            discontinuedBy = row[Versions.discontinuedBy]?.value?.let { names[it] },
            discontinuedAt = row[Versions.discontinuedAt]?.toString(),
            files = files.map { VersionFileDto(it[VersionFiles.id].value.toString(), it[VersionFiles.name], it[VersionFiles.size], it[VersionFiles.sha256], it[VersionFiles.role]) },
            releaseNotes = notes.toNotesDto(),
            releaseNotesRevision = notes[ReleaseNotes.revision],
            pendingUploads = pending,
        )
    }

    fun updateReleaseNotes(user: UserPrincipal, versionId: UUID, notes: ReleaseNotesDto, reason: String?) {
        db.tx {
            val row = Versions.selectAll().where { Versions.id eq versionId }.forUpdate().singleOrNull() ?: throw ApiException.notFound("Versão")
            val clean = Validation.notesLength(notes)
            val current = ReleaseNotes.selectAll().where { ReleaseNotes.versionId eq versionId }.forUpdate().single()
            if (row[Versions.status] == VersionStatus.DRAFT) {
                ensureOwnerOrAdmin(row, user)
                writeNotes(versionId, clean, current[ReleaseNotes.revision])
                Versions.update({ Versions.id eq versionId }) { it[lastActivityAt] = OffsetDateTime.now(clock) }
            } else {
                // Versão publicada é imutável, exceto correção de texto pelo Admin (com histórico).
                if (user.role != Role.ADMIN) throw ApiException.forbidden("Somente o administrador pode corrigir o release notes de uma versão publicada")
                val why = Validation.reason(reason, "correção")
                Validation.notesComplete(clean, categoryRequiresNotes(row[Versions.productId].value))
                val next = current[ReleaseNotes.revision] + 1
                ReleaseNotesRevisions.insert {
                    it[ReleaseNotesRevisions.versionId] = versionId
                    it[revision] = next
                    it[previousContent] = json.encodeToString(ReleaseNotesDto.serializer(), current.toNotesDto())
                    it[editedBy] = user.id
                    it[editedAt] = OffsetDateTime.now(clock)
                    it[ReleaseNotesRevisions.reason] = why
                }
                writeNotes(versionId, clean, next)
                audit.log(user.id, "RELEASE_NOTES_EDITED", "version", versionId, mapOf("revision" to next.toString(), "reason" to why))
            }
        }
    }

    fun revisions(versionId: UUID, user: UserPrincipal): List<ReleaseNotesRevisionDto> = db.tx {
        val row = (Versions innerJoin Products innerJoin Categories).selectAll().where { Versions.id eq versionId }.singleOrNull()
            ?: throw ApiException.notFound("Versão")
        ensureVisible(row, user)
        (ReleaseNotesRevisions innerJoin Users).selectAll()
            .where { ReleaseNotesRevisions.versionId eq versionId }
            .orderBy(ReleaseNotesRevisions.revision to SortOrder.DESC)
            .map {
                ReleaseNotesRevisionDto(
                    revision = it[ReleaseNotesRevisions.revision],
                    previous = json.decodeFromString(ReleaseNotesDto.serializer(), it[ReleaseNotesRevisions.previousContent]),
                    editedBy = it[Users.displayName],
                    editedAt = it[ReleaseNotesRevisions.editedAt].toString(),
                    reason = it[ReleaseNotesRevisions.reason],
                )
            }
    }

    fun publish(user: UserPrincipal, versionId: UUID, reservation: ReservationDto?) {
        val event = db.tx {
            // Publicações são serializadas: a checagem de conteúdo é global (entre produtos).
            exec("SELECT pg_advisory_xact_lock(${Locks.PUBLISH})")
            val row = (Versions innerJoin Products).selectAll().where { Versions.id eq versionId }.forUpdate().singleOrNull()
                ?: throw ApiException.notFound("Versão")
            ensureOwnerOrAdmin(row, user)
            if (row[Versions.status] != VersionStatus.DRAFT) throw ApiException.invalidState("Esta versão já foi publicada")

            val files = VersionFiles.selectAll().where { VersionFiles.versionId eq versionId }.toList()
            val stored = Blobs.selectAll().where { Blobs.sha256 inList files.map { it[VersionFiles.sha256] } }.map { it[Blobs.sha256] }.toSet()
            val missing = files.filter { it[VersionFiles.sha256] !in stored }
            if (missing.isNotEmpty()) {
                throw ApiException.invalidState("Envio pendente: ${missing.joinToString(", ") { it[VersionFiles.name] }}")
            }

            val productId = row[Versions.productId].value
            val notes = ReleaseNotes.selectAll().where { ReleaseNotes.versionId eq versionId }.single().toNotesDto()
            Validation.notesComplete(notes, categoryRequiresNotes(productId))

            val descriptors = files.map { FileDescriptor(it[VersionFiles.name], it[VersionFiles.sha256], it[VersionFiles.size], it[VersionFiles.role]) }
            val conflicts = DuplicateChecker.check(productId, row[Versions.number], descriptors, excludeVersionId = versionId)
            val now = OffsetDateTime.now(clock)
            if (conflicts.isNotEmpty() && !row[Versions.duplicateReservation]) {
                val note = Validation.reservation(reservation) ?: throw duplicateConflict(conflicts)
                Versions.update({ Versions.id eq versionId }) {
                    it[duplicateReservation] = true
                    it[reservationNote] = note
                    it[reservationBy] = user.id
                    it[reservationAt] = now
                }
                audit.log(user.id, "DUPLICATE_RESERVATION", "version", versionId, mapOf("note" to note, "conflicts" to conflicts.size.toString()))
            }

            Versions.update({ Versions.id eq versionId }) {
                it[status] = VersionStatus.PUBLISHED
                it[publishedBy] = user.id
                it[publishedAt] = now
                it[lastActivityAt] = now
            }
            audit.log(user.id, "VERSION_PUBLISHED", "version", versionId, mapOf("number" to row[Versions.number]))
            VersionEvent(NotificationType.PUBLISHED, versionId, row[Products.categoryId].value, row[Products.name], row[Versions.number], user.id, user.displayName)
                .also { e -> listeners.forEach { it.inTransaction(e) } }
        }
        listeners.forEach { it.afterCommit(event) }
    }

    fun discontinue(user: UserPrincipal, versionId: UUID, reason: String) {
        val event = db.tx {
            val why = Validation.reason(reason, "descontinuação")
            val row = (Versions innerJoin Products).selectAll().where { Versions.id eq versionId }.forUpdate().singleOrNull()
                ?: throw ApiException.notFound("Versão")
            if (row[Versions.status] != VersionStatus.PUBLISHED) throw ApiException.invalidState("Somente versões publicadas podem ser descontinuadas")
            val now = OffsetDateTime.now(clock)
            Versions.update({ Versions.id eq versionId }) {
                it[status] = VersionStatus.DISCONTINUED
                it[discontinuedReason] = why
                it[discontinuedBy] = user.id
                it[discontinuedAt] = now
            }
            audit.log(user.id, "VERSION_DISCONTINUED", "version", versionId, mapOf("reason" to why))
            VersionEvent(NotificationType.DISCONTINUED, versionId, row[Products.categoryId].value, row[Products.name], row[Versions.number], user.id, user.displayName, why)
                .also { e -> listeners.forEach { it.inTransaction(e) } }
        }
        listeners.forEach { it.afterCommit(event) }
    }

    /** Admin reclassifica Produção/Teste de uma versão já publicada (ou descontinuada), com motivo na auditoria. */
    fun changeReleaseType(user: UserPrincipal, versionId: UUID, type: br.jss.filezire.shared.ReleaseType, reason: String) = db.tx {
        val why = Validation.reason(reason, "mudança de tipo")
        val row = Versions.selectAll().where { Versions.id eq versionId }.forUpdate().singleOrNull() ?: throw ApiException.notFound("Versão")
        if (row[Versions.status] == VersionStatus.DRAFT) throw ApiException.invalidState("Rascunhos não são reclassificados: exclua e crie de novo")
        val from = row[Versions.releaseType]
        if (from == type) return@tx
        Versions.update({ Versions.id eq versionId }) { it[Versions.releaseType] = type }
        audit.log(user.id, "VERSION_RELEASE_TYPE_CHANGED", "version", versionId, mapOf("from" to from.name, "to" to type.name, "reason" to why))
    }

    /** Exclui um rascunho (autor ou Admin). Partes temporárias são descartadas; blobs órfãos ficam para a limpeza. */
    fun deleteDraft(user: UserPrincipal, versionId: UUID) {
        val uploads = db.tx {
            val row = Versions.selectAll().where { Versions.id eq versionId }.forUpdate().singleOrNull() ?: throw ApiException.notFound("Versão")
            ensureOwnerOrAdmin(row, user)
            if (row[Versions.status] != VersionStatus.DRAFT) throw ApiException.invalidState("Somente rascunhos podem ser excluídos")
            val ids = (UploadSessions innerJoin VersionFiles).selectAll().where { VersionFiles.versionId eq versionId }.map { it[UploadSessions.id].value }
            Versions.deleteWhere { Versions.id eq versionId }
            audit.log(user.id, "DRAFT_DELETED", "version", versionId)
            ids
        }
        uploads.forEach(storage::discard)
    }

    private fun writeNotes(versionId: UUID, n: ReleaseNotesDto, revision: Int) {
        ReleaseNotes.update({ ReleaseNotes.versionId eq versionId }) {
            it[news] = n.news; it[fixes] = n.fixes; it[knownIssues] = n.knownIssues
            it[compatibility] = n.compatibility; it[freeText] = n.freeText
            it[ReleaseNotes.revision] = revision
        }
    }

    private fun categoryRequiresNotes(productId: UUID): Boolean =
        (Products innerJoin Categories).selectAll().where { Products.id eq productId }.single()[Categories.releaseNotesRequired]

    private fun requireActiveProduct(productId: UUID) {
        val p = Products.selectAll().where { Products.id eq productId }.singleOrNull() ?: throw ApiException.notFound("Produto")
        if (!p[Products.active]) throw ApiException.invalidState("Produto inativo não aceita novas versões")
    }

    private fun ensureVisible(row: ResultRow, user: UserPrincipal) {
        if (row[Versions.status] == VersionStatus.DRAFT && user.role != Role.ADMIN && row[Versions.createdBy].value != user.id) {
            throw ApiException.notFound("Versão")
        }
    }

    private fun ensureOwnerOrAdmin(row: ResultRow, user: UserPrincipal) {
        if (user.role != Role.ADMIN && row[Versions.createdBy].value != user.id) {
            throw ApiException.forbidden("Somente o autor do rascunho ou um administrador pode fazer isso")
        }
    }

    private fun duplicateConflict(conflicts: List<DuplicateConflict>) = ApiException(
        HttpStatusCode.Conflict, ErrorCode.DUPLICATE_CONFLICT,
        "Duplicidade encontrada. Cancele ou marque \"Duplicidade com ressalva\" informando o motivo.",
        conflicts = conflicts,
    )

    companion object {
        val DRAFT_TTL: Duration = Duration.ofDays(7)
    }
}

fun ResultRow.toNotesDto() = ReleaseNotesDto(
    news = this[ReleaseNotes.news],
    fixes = this[ReleaseNotes.fixes],
    knownIssues = this[ReleaseNotes.knownIssues],
    compatibility = this[ReleaseNotes.compatibility],
    freeText = this[ReleaseNotes.freeText],
)
