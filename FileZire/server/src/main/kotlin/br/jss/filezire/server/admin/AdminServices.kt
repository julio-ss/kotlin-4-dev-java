package br.jss.filezire.server.admin

import br.jss.filezire.server.catalog.CatalogService
import br.jss.filezire.server.db.AuditLog
import br.jss.filezire.server.db.Blobs
import br.jss.filezire.server.db.Db
import br.jss.filezire.server.db.Locks
import br.jss.filezire.server.db.UploadParts
import br.jss.filezire.server.db.UploadSessions
import br.jss.filezire.server.db.VersionFiles
import br.jss.filezire.server.db.Versions
import br.jss.filezire.server.error.ApiException
import br.jss.filezire.server.storage.BlobStorage
import br.jss.filezire.shared.UploadStatus
import br.jss.filezire.shared.VersionStatus
import br.jss.filezire.shared.dto.AuditEntryDto
import br.jss.filezire.shared.dto.SearchResultDto
import org.jetbrains.exposed.sql.Op
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.TextColumnType
import org.jetbrains.exposed.sql.statements.StatementType
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** Busca em produtos, números de versão e release notes (sem diferenciar acentos). Rascunhos não aparecem. */
class SearchService(private val db: Db) {

    fun search(raw: String): List<SearchResultDto> {
        val q = raw.trim()
        if (q.length < 2) throw ApiException.validation("Digite ao menos 2 caracteres para buscar")
        if (q.length > 200) throw ApiException.validation("Busca muito longa")
        val like = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val sql = """
            WITH q AS (SELECT plainto_tsquery('portuguese', fz_normalize(?)) AS tq, '%' || fz_normalize(?) || '%' AS pat)
            SELECT v.id, p.id AS pid, p.name AS pname, c.name AS cname, v.number, v.status, v.release_type, v.published_at,
                   concat_ws(' · ', nullif(rn.news, ''), nullif(rn.fixes, ''), nullif(rn.known_issues, ''),
                             nullif(rn.compatibility, ''), nullif(rn.free_text, '')) AS notes,
                   ts_rank(rn.search, q.tq)
                     + CASE WHEN fz_normalize(p.name) LIKE q.pat OR fz_normalize(v.number) LIKE q.pat THEN 1 ELSE 0 END AS rank
            FROM versions v
            JOIN products p ON p.id = v.product_id
            JOIN categories c ON c.id = p.category_id
            JOIN release_notes rn ON rn.version_id = v.id, q
            WHERE v.status <> 'DRAFT'
              AND (rn.search @@ q.tq OR fz_normalize(p.name) LIKE q.pat OR fz_normalize(v.number) LIKE q.pat)
            ORDER BY rank DESC, v.published_at DESC NULLS LAST
            LIMIT 100
        """.trimIndent()
        return db.tx {
            exec(sql, listOf(TextColumnType() to q, TextColumnType() to like), explicitStatementType = StatementType.SELECT) { rs ->
                buildList {
                    while (rs.next()) add(
                        SearchResultDto(
                            versionId = rs.getString("id"),
                            productId = rs.getString("pid"),
                            productName = rs.getString("pname"),
                            categoryName = rs.getString("cname"),
                            versionNumber = rs.getString("number"),
                            status = VersionStatus.valueOf(rs.getString("status")),
                            publishedAt = rs.getObject("published_at", OffsetDateTime::class.java)?.toString(),
                            releaseType = br.jss.filezire.shared.ReleaseType.valueOf(rs.getString("release_type")),
                            snippet = snippet(rs.getString("notes").orEmpty(), q),
                        )
                    )
                }
            } ?: emptyList()
        }
    }
}

/** Mesmo mapeamento de fz_normalize (1 caractere -> 1 caractere, então as posições coincidem). */
fun normalize(text: String): String {
    val from = "áàâãäåéèêëíìîïóòôõöúùûüçñ"
    val to = "aaaaaaeeeeiiiiooooouuuucn"
    return text.lowercase().map { c -> from.indexOf(c).let { if (it >= 0) to[it] else c } }.joinToString("")
}

/** Trecho de até ~160 caracteres em torno do primeiro termo encontrado, com os termos entre « ». */
fun snippet(text: String, query: String, width: Int = 160): String {
    if (text.isBlank()) return ""
    val norm = normalize(text)
    // Prefixo do termo aproxima o radical: "impressoes" casa com "impressão", "corrigida" com "corrigidas".
    val stems = normalize(query).split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length >= 3 }
        .map { it.take(maxOf(3, it.length - 2)) }.distinct()
    val hits = stems.flatMap { stem -> Regex("""(?<![\p{L}\p{N}])""" + Regex.escape(stem) + """[\p{L}\p{N}]*""").findAll(norm).map { it.range } }
        .sortedBy { it.first }
    val center = hits.firstOrNull()?.first ?: 0
    val start = (center - width / 3).coerceAtLeast(0).let { s -> if (s == 0) 0 else text.indexOf(' ', s).takeIf { it in s until center } ?: s }
    val end = (start + width).coerceAtMost(text.length)
    val sb = StringBuilder()
    if (start > 0) sb.append("… ")
    var pos = start
    for (r in hits.filter { it.first >= start && it.last < end }) {
        if (r.first < pos) continue
        sb.append(text, pos, r.first).append('«').append(text, r.first, r.last + 1).append('»')
        pos = r.last + 1
    }
    sb.append(text, pos, end)
    if (end < text.length) sb.append(" …")
    return sb.toString().replace(Regex("""\s+"""), " ").trim()
}

class AuditService(private val db: Db) {
    fun list(limit: Int, beforeId: Long?): List<AuditEntryDto> = db.tx {
        val rows = AuditLog.selectAll()
            .where { if (beforeId != null) AuditLog.id less beforeId else Op.TRUE }
            .orderBy(AuditLog.id to SortOrder.DESC)
            .limit(limit.coerceIn(1, 500))
            .toList()
        val names = CatalogService.userNames(rows.mapNotNull { it[AuditLog.userId]?.value })
        rows.map {
            AuditEntryDto(
                id = it[AuditLog.id],
                user = it[AuditLog.userId]?.value?.let { id -> names[id] },
                action = it[AuditLog.action],
                targetType = it[AuditLog.targetType],
                targetId = it[AuditLog.targetId],
                details = it[AuditLog.details],
                at = it[AuditLog.createdAt].toString(),
            )
        }
    }
}

/** Limpeza periódica: rascunhos abandonados, envios expirados e conteúdo sem referência. */
class CleanupService(private val db: Db, private val storage: BlobStorage, private val clock: Clock) {
    private val log = LoggerFactory.getLogger(CleanupService::class.java)

    data class Result(val draftsDeleted: Int, val sessionsExpired: Int, val blobsDeleted: Int)

    fun run(): Result {
        val now = OffsetDateTime.now(clock)

        val (drafts, draftUploads) = db.tx {
            val ids = Versions.selectAll()
                .where { (Versions.status eq VersionStatus.DRAFT) and (Versions.lastActivityAt less now.minus(DRAFT_IDLE)) }
                .map { it[Versions.id].value }
            val uploads = if (ids.isEmpty()) emptyList() else (UploadSessions innerJoin VersionFiles).selectAll()
                .where { VersionFiles.versionId inList ids }.map { it[UploadSessions.id].value }
            if (ids.isNotEmpty()) Versions.deleteWhere { Versions.id inList ids }
            ids.size to uploads
        }
        draftUploads.forEach(storage::discard)

        val expired = db.tx {
            val ids = UploadSessions.selectAll()
                .where { (UploadSessions.status eq UploadStatus.OPEN) and (UploadSessions.expiresAt less now) }
                .map { it[UploadSessions.id].value }
            if (ids.isNotEmpty()) {
                UploadParts.deleteWhere { UploadParts.uploadId inList ids }
                UploadSessions.update({ UploadSessions.id inList ids }) { it[status] = UploadStatus.DISCARDED }
            }
            ids
        }
        expired.forEach(storage::discard)

        val orphans: List<String> = db.tx {
            exec("SELECT pg_advisory_xact_lock(${Locks.BLOB_GC})")
            val shas = exec(
                "SELECT b.sha256 FROM blobs b WHERE b.created_at < ? AND NOT EXISTS (SELECT 1 FROM version_files f WHERE f.sha256 = b.sha256)",
                listOf(org.jetbrains.exposed.sql.javatime.JavaOffsetDateTimeColumnType() to now.minus(ORPHAN_GRACE)),
            ) { rs -> buildList { while (rs.next()) add(rs.getString(1)) } } ?: emptyList()
            if (shas.isNotEmpty()) Blobs.deleteWhere { Blobs.sha256 inList shas }
            shas
        }
        orphans.forEach(storage::delete)

        return Result(drafts, expired.size, orphans.size).also {
            if (it != Result(0, 0, 0)) log.info("Limpeza: {}", it)
        }
    }

    companion object {
        val DRAFT_IDLE: Duration = Duration.ofDays(7)
        val ORPHAN_GRACE: Duration = Duration.ofHours(24)
    }
}

fun String?.toUuidOrNull(): UUID? = this?.let { runCatching { UUID.fromString(it) }.getOrNull() }
