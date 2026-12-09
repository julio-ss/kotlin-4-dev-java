package br.jss.filezire.server.db

import br.jss.filezire.shared.FileRole
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.UploadStatus
import br.jss.filezire.shared.VersionStatus
import org.jetbrains.exposed.dao.id.UUIDTable
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.CurrentTimestampWithTimeZone
import org.jetbrains.exposed.sql.javatime.timestampWithTimeZone

// Espelho de V1__init.sql. A coluna gerada release_notes.search não é mapeada (somente leitura, via SQL).

object Users : UUIDTable("users") {
    val login = varchar("login", 64)
    val displayName = varchar("display_name", 128)
    val passwordHash = varchar("password_hash", 100)
    val role = enumerationByName("role", 16, Role::class)
    val active = bool("active")
    val mustChangePassword = bool("must_change_password")
    val failedAttempts = integer("failed_attempts")
    val lockedUntil = timestampWithTimeZone("locked_until").nullable()
    val createdAt = timestampWithTimeZone("created_at").defaultExpression(CurrentTimestampWithTimeZone)
}

object RefreshTokens : UUIDTable("refresh_tokens") {
    val userId = reference("user_id", Users)
    val tokenHash = char("token_hash", 64)
    val expiresAt = timestampWithTimeZone("expires_at")
    val revokedAt = timestampWithTimeZone("revoked_at").nullable()
    val createdAt = timestampWithTimeZone("created_at").defaultExpression(CurrentTimestampWithTimeZone)
}

object Categories : UUIDTable("categories") {
    val name = varchar("name", 128)
    val slug = varchar("slug", 64)
    val releaseNotesRequired = bool("release_notes_required")
    val createdAt = timestampWithTimeZone("created_at").defaultExpression(CurrentTimestampWithTimeZone)
}

object Products : UUIDTable("products") {
    val categoryId = reference("category_id", Categories)
    val name = varchar("name", 128)
    val description = text("description")
    val active = bool("active")
    val createdAt = timestampWithTimeZone("created_at").defaultExpression(CurrentTimestampWithTimeZone)
}

object Versions : UUIDTable("versions") {
    val productId = reference("product_id", Products)
    val number = varchar("number", 64)
    val status = enumerationByName("status", 16, VersionStatus::class)
    val releaseType = enumerationByName("release_type", 16, br.jss.filezire.shared.ReleaseType::class).default(br.jss.filezire.shared.ReleaseType.PRODUCTION)
    val createdBy = reference("created_by", Users)
    val createdAt = timestampWithTimeZone("created_at").defaultExpression(CurrentTimestampWithTimeZone)
    val lastActivityAt = timestampWithTimeZone("last_activity_at").defaultExpression(CurrentTimestampWithTimeZone)
    val publishedBy = optReference("published_by", Users)
    val publishedAt = timestampWithTimeZone("published_at").nullable()
    val duplicateReservation = bool("duplicate_reservation")
    val reservationNote = text("reservation_note").nullable()
    val reservationBy = optReference("reservation_by", Users)
    val reservationAt = timestampWithTimeZone("reservation_at").nullable()
    val discontinuedReason = text("discontinued_reason").nullable()
    val discontinuedBy = optReference("discontinued_by", Users)
    val discontinuedAt = timestampWithTimeZone("discontinued_at").nullable()
}

object ReleaseNotes : Table("release_notes") {
    val versionId = reference("version_id", Versions)
    val news = text("news")
    val fixes = text("fixes")
    val knownIssues = text("known_issues")
    val compatibility = text("compatibility")
    val freeText = text("free_text")
    val revision = integer("revision")
    override val primaryKey = PrimaryKey(versionId)
}

object ReleaseNotesRevisions : UUIDTable("release_notes_revisions") {
    val versionId = reference("version_id", Versions)
    val revision = integer("revision")
    val previousContent = text("previous_content")
    val editedBy = reference("edited_by", Users)
    val editedAt = timestampWithTimeZone("edited_at").defaultExpression(CurrentTimestampWithTimeZone)
    val reason = text("reason")
}

object Blobs : Table("blobs") {
    val sha256 = char("sha256", 64)
    val size = long("size")
    val path = text("path")
    val createdAt = timestampWithTimeZone("created_at").defaultExpression(CurrentTimestampWithTimeZone)
    override val primaryKey = PrimaryKey(sha256)
}

object VersionFiles : UUIDTable("version_files") {
    val versionId = reference("version_id", Versions)
    val sha256 = char("sha256", 64)
    val size = long("size")
    val name = varchar("name", 255)
    val role = enumerationByName("role", 16, FileRole::class)
}

object UploadSessions : UUIDTable("upload_sessions") {
    val versionFileId = reference("version_file_id", VersionFiles)
    val userId = reference("user_id", Users)
    val sha256 = char("sha256", 64)
    val size = long("size")
    val partSize = long("part_size")
    val partCount = integer("part_count")
    val status = enumerationByName("status", 16, UploadStatus::class)
    val restarts = integer("restarts")
    val createdAt = timestampWithTimeZone("created_at").defaultExpression(CurrentTimestampWithTimeZone)
    val expiresAt = timestampWithTimeZone("expires_at")
}

object UploadParts : Table("upload_parts") {
    val uploadId = reference("upload_id", UploadSessions)
    val partNo = integer("part_no")
    val sha256 = char("sha256", 64)
    val size = long("size")
    val receivedAt = timestampWithTimeZone("received_at").defaultExpression(CurrentTimestampWithTimeZone)
    override val primaryKey = PrimaryKey(uploadId, partNo)
}

object Subscriptions : Table("subscriptions") {
    val userId = reference("user_id", Users)
    val categoryId = reference("category_id", Categories)
    override val primaryKey = PrimaryKey(userId, categoryId)
}

object DefaultSubscriptions : Table("default_subscriptions") {
    val categoryId = reference("category_id", Categories)
    override val primaryKey = PrimaryKey(categoryId)
}

enum class NotificationType { PUBLISHED, DISCONTINUED }

object Notifications : UUIDTable("notifications") {
    val userId = reference("user_id", Users)
    val versionId = reference("version_id", Versions)
    val type = enumerationByName("type", 16, NotificationType::class)
    val createdAt = timestampWithTimeZone("created_at").defaultExpression(CurrentTimestampWithTimeZone)
    val readAt = timestampWithTimeZone("read_at").nullable()
}

object AuditLog : Table("audit_log") {
    val id = long("id").autoIncrement()
    val userId = optReference("user_id", Users)
    val action = varchar("action", 64)
    val targetType = varchar("target_type", 32).nullable()
    val targetId = varchar("target_id", 64).nullable()
    val details = text("details").nullable()
    val createdAt = timestampWithTimeZone("created_at").defaultExpression(CurrentTimestampWithTimeZone)
    override val primaryKey = PrimaryKey(id)
}
