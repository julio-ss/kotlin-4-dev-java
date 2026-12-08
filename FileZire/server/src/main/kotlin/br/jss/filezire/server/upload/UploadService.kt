package br.jss.filezire.server.upload

import br.jss.filezire.server.audit.AuditLogger
import br.jss.filezire.server.auth.UserPrincipal
import br.jss.filezire.server.db.Blobs
import br.jss.filezire.server.db.Db
import br.jss.filezire.server.db.UploadParts
import br.jss.filezire.server.db.UploadSessions
import br.jss.filezire.server.db.VersionFiles
import br.jss.filezire.server.db.Versions
import br.jss.filezire.server.error.ApiException
import br.jss.filezire.server.storage.BlobStorage
import br.jss.filezire.server.storage.BlobStorage.FinalizeResult
import br.jss.filezire.server.storage.BlobStorage.PartResult
import br.jss.filezire.server.storage.FileSystemBlobStorage
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.UploadStatus
import br.jss.filezire.shared.VersionStatus
import br.jss.filezire.shared.dto.UploadStatusDto
import io.ktor.http.HttpStatusCode
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insertIgnore
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import org.jetbrains.exposed.sql.upsert
import java.io.InputStream
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** Upload em partes, retomável e idempotente (spec §6.1). */
class UploadService(
    private val db: Db,
    private val storage: BlobStorage,
    private val audit: AuditLogger,
    private val clock: Clock,
) {
    fun status(user: UserPrincipal, uploadId: UUID): UploadStatusDto = db.tx { toDto(session(user, uploadId)) }

    fun putPart(user: UserPrincipal, uploadId: UUID, part: Int, partSha256: String?, body: InputStream) {
        val session = db.tx { session(user, uploadId).also(::requireOpen) }
        val count = session[UploadSessions.partCount]
        if (part !in 0 until count) throw ApiException.validation("Parte $part fora do intervalo (0 a ${count - 1})")
        val sha = partSha256?.trim()?.lowercase()
        if (sha == null || !FileSystemBlobStorage.SHA256.matches(sha)) {
            throw ApiException.validation("Cabeçalho X-Part-Sha256 ausente ou inválido")
        }
        val expectedSize = expectedPartSize(session, part)

        when (val r = storage.writePart(uploadId, part, body, expectedSize, sha)) {
            PartResult.Ok -> Unit
            is PartResult.HashMismatch -> throw ApiException(
                HttpStatusCode.BadRequest, ErrorCode.HASH_MISMATCH, "Parte $part chegou corrompida; reenvie",
                mapOf("expected" to r.expected, "actual" to r.actual),
            )
            is PartResult.SizeMismatch -> throw ApiException.validation(
                "Parte $part com tamanho errado: esperado ${r.expected} bytes, recebido ${r.actual}",
            )
        }
        db.tx {
            val now = OffsetDateTime.now(clock)
            UploadParts.upsert {
                it[UploadParts.uploadId] = uploadId
                it[partNo] = part
                it[UploadParts.sha256] = sha
                it[size] = expectedSize
                it[receivedAt] = now
            }
            touchVersion(session, now)
        }
    }

    fun complete(user: UserPrincipal, uploadId: UUID): UploadStatusDto {
        val session = db.tx {
            session(user, uploadId).also { if (it[UploadSessions.status] != UploadStatus.COMPLETED) requireOpen(it) }
        }
        if (session[UploadSessions.status] == UploadStatus.COMPLETED) return db.tx { toDto(session) }
        val sha = session[UploadSessions.sha256]
        val count = session[UploadSessions.partCount]
        val missing = db.tx { missingParts(uploadId, count) }
        if (missing.isNotEmpty()) {
            throw ApiException(
                HttpStatusCode.Conflict, ErrorCode.INVALID_STATE, "Ainda faltam ${missing.size} parte(s)",
                mapOf("missing" to missing.take(50).joinToString(",")),
            )
        }

        val result = if (storage.exists(sha)) {
            storage.discard(uploadId) // conteúdo chegou por outro upload enquanto este estava em andamento
            FinalizeResult.Ok(session[UploadSessions.size], "")
        } else {
            storage.finalize(uploadId, count, sha)
        }

        if (result is FinalizeResult.Mismatch) {
            // Grava o descarte antes de responder com erro (lançar dentro da transação a desfaria).
            db.tx {
                discardInTx(uploadId)
                audit.log(user.id, "UPLOAD_HASH_MISMATCH", "upload", uploadId, mapOf("expected" to sha, "actual" to result.actual))
            }
            throw ApiException(
                HttpStatusCode.UnprocessableEntity, ErrorCode.HASH_MISMATCH,
                "O arquivo recebido não confere com o original. Reinicie o envio.",
                mapOf("expected" to sha, "actual" to result.actual),
            )
        }
        return db.tx {
            when (result) {
                is FinalizeResult.Ok -> {
                    if (result.path.isNotEmpty()) {
                        Blobs.insertIgnore {
                            it[Blobs.sha256] = sha
                            it[size] = result.size
                            it[path] = result.path
                            it[createdAt] = OffsetDateTime.now(clock)
                        }
                    }
                    UploadSessions.update({ UploadSessions.id eq uploadId }) { it[status] = UploadStatus.COMPLETED }
                    UploadParts.deleteWhere { UploadParts.uploadId eq uploadId }
                    audit.log(user.id, "FILE_UPLOADED", "upload", uploadId, mapOf("sha256" to sha, "size" to session[UploadSessions.size].toString()))
                    toDto(UploadSessions.selectAll().where { UploadSessions.id eq uploadId }.single())
                }
                is FinalizeResult.Mismatch -> error("tratado acima")
            }
        }
    }

    /** Reabre uma sessão (ex.: após hash final divergente): apaga as partes e recomeça do zero. */
    fun restart(user: UserPrincipal, uploadId: UUID): UploadStatusDto {
        val dto = db.tx {
            val s = session(user, uploadId)
            if (s[UploadSessions.status] == UploadStatus.COMPLETED) throw ApiException.invalidState("Este envio já foi concluído")
            ensureDraft(s)
            UploadParts.deleteWhere { UploadParts.uploadId eq uploadId }
            UploadSessions.update({ UploadSessions.id eq uploadId }) {
                it[status] = UploadStatus.OPEN
                it[restarts] = s[UploadSessions.restarts] + 1
                it[expiresAt] = OffsetDateTime.now(clock).plusDays(7)
            }
            toDto(UploadSessions.selectAll().where { UploadSessions.id eq uploadId }.single())
        }
        storage.discard(uploadId)
        return dto
    }

    private fun discardInTx(uploadId: UUID) {
        UploadSessions.update({ UploadSessions.id eq uploadId }) { it[status] = UploadStatus.DISCARDED }
        UploadParts.deleteWhere { UploadParts.uploadId eq uploadId }
        storage.discard(uploadId)
    }

    private fun session(user: UserPrincipal, uploadId: UUID): ResultRow {
        val s = UploadSessions.selectAll().where { UploadSessions.id eq uploadId }.singleOrNull() ?: throw ApiException.notFound("Envio")
        if (user.role != Role.ADMIN && s[UploadSessions.userId].value != user.id) throw ApiException.forbidden()
        return s
    }

    private fun requireOpen(s: ResultRow) {
        when (s[UploadSessions.status]) {
            UploadStatus.OPEN -> Unit
            UploadStatus.COMPLETED -> throw ApiException.invalidState("Este envio já foi concluído")
            UploadStatus.DISCARDED -> throw ApiException.invalidState("Este envio foi descartado; reinicie o envio")
        }
        if (s[UploadSessions.expiresAt].isBefore(OffsetDateTime.now(clock))) throw ApiException.invalidState("Este envio expirou")
        ensureDraft(s)
    }

    private fun ensureDraft(s: ResultRow) {
        val status = (VersionFiles innerJoin Versions).selectAll()
            .where { VersionFiles.id eq s[UploadSessions.versionFileId] }.single()[Versions.status]
        if (status != VersionStatus.DRAFT) throw ApiException.invalidState("A versão não é mais um rascunho")
    }

    private fun touchVersion(s: ResultRow, now: OffsetDateTime) {
        val versionId = VersionFiles.selectAll().where { VersionFiles.id eq s[UploadSessions.versionFileId] }.single()[VersionFiles.versionId]
        Versions.update({ Versions.id eq versionId }) { it[lastActivityAt] = now }
    }

    private fun missingParts(uploadId: UUID, count: Int): List<Int> {
        val received = UploadParts.selectAll().where { UploadParts.uploadId eq uploadId }.map { it[UploadParts.partNo] }.toSet()
        return (0 until count).filter { it !in received }
    }

    private fun expectedPartSize(s: ResultRow, part: Int): Long {
        val size = s[UploadSessions.size]
        val partSize = s[UploadSessions.partSize]
        val count = s[UploadSessions.partCount]
        return if (part < count - 1) partSize else size - partSize * (count - 1)
    }

    private fun toDto(s: ResultRow): UploadStatusDto {
        val id = s[UploadSessions.id].value
        val file = VersionFiles.selectAll().where { VersionFiles.id eq s[UploadSessions.versionFileId] }.single()
        val received = if (s[UploadSessions.status] == UploadStatus.COMPLETED) (0 until s[UploadSessions.partCount]).toList()
        else UploadParts.selectAll().where { UploadParts.uploadId eq id }.orderBy(UploadParts.partNo to SortOrder.ASC).map { it[UploadParts.partNo] }
        return UploadStatusDto(
            uploadId = id.toString(),
            fileName = file[VersionFiles.name],
            sha256 = s[UploadSessions.sha256],
            size = s[UploadSessions.size],
            partSize = s[UploadSessions.partSize],
            partCount = s[UploadSessions.partCount],
            receivedParts = received,
            status = s[UploadSessions.status],
        )
    }
}
