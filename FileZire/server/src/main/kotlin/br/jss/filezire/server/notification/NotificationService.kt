package br.jss.filezire.server.notification

import br.jss.filezire.server.catalog.CatalogService
import br.jss.filezire.server.db.Categories
import br.jss.filezire.server.db.Db
import br.jss.filezire.server.db.DefaultSubscriptions
import br.jss.filezire.server.db.NotificationType
import br.jss.filezire.server.db.Notifications
import br.jss.filezire.server.db.Products
import br.jss.filezire.server.db.Subscriptions
import br.jss.filezire.server.db.Users
import br.jss.filezire.server.db.Versions
import br.jss.filezire.server.error.ApiException
import br.jss.filezire.server.version.VersionEvent
import br.jss.filezire.server.version.VersionListener
import br.jss.filezire.shared.dto.NotificationDto
import br.jss.filezire.shared.dto.NotificationKind
import org.jetbrains.exposed.sql.Op
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.batchInsert
import org.jetbrains.exposed.sql.deleteAll
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Cria notificações para assinantes da categoria (na mesma transação da publicação/descontinuação)
 * e as envia pelo WebSocket depois do commit. Quem fez a ação não é notificado.
 */
class NotificationService(
    private val db: Db,
    private val hub: EventHub,
    private val clock: Clock,
) : VersionListener {
    private val log = LoggerFactory.getLogger(NotificationService::class.java)

    override fun inTransaction(event: VersionEvent) {
        val recipients = (Subscriptions innerJoin Users).selectAll()
            .where { (Subscriptions.categoryId eq event.categoryId) and (Users.active eq true) and (Users.id neq event.actorId) }
            .map { it[Users.id].value }
        val now = OffsetDateTime.now(clock)
        Notifications.batchInsert(recipients, shouldReturnGeneratedValues = false) { userId ->
            this[Notifications.userId] = userId
            this[Notifications.versionId] = event.versionId
            this[Notifications.type] = event.type
            this[Notifications.createdAt] = now
        }
    }

    override fun afterCommit(event: VersionEvent) {
        try {
            val byUser = db.tx {
                val rows = query { (Notifications.versionId eq event.versionId) and (Notifications.type eq event.type) and Notifications.readAt.isNull() }
                val dtos = toDtos(rows)
                rows.zip(dtos).groupBy({ it.first[Notifications.userId].value }, { it.second })
                    .mapValues { (userId, list) -> list to unreadCountInTx(userId) }
            }
            byUser.forEach { (userId, pair) -> pair.first.forEach { hub.push(userId, it, pair.second) } }
        } catch (e: Exception) {
            // Falha no envio em tempo real não desfaz nada: o cliente busca as pendências ao reconectar.
            log.warn("Falha ao enviar notificações em tempo real da versão {}", event.versionId, e)
        }
    }

    fun list(userId: UUID, unreadOnly: Boolean, limit: Int = 200): List<NotificationDto> = db.tx {
        toDtos(query(limit) { (Notifications.userId eq userId) and (if (unreadOnly) Notifications.readAt.isNull() else Op.TRUE) })
    }

    fun unreadCount(userId: UUID): Long = db.tx { unreadCountInTx(userId) }

    fun markRead(userId: UUID, id: UUID) {
        db.tx {
            val n = Notifications.update({ (Notifications.id eq id) and (Notifications.userId eq userId) and Notifications.readAt.isNull() }) {
                it[readAt] = OffsetDateTime.now(clock)
            }
            if (n == 0 && Notifications.selectAll().where { (Notifications.id eq id) and (Notifications.userId eq userId) }.empty()) {
                throw ApiException.notFound("Notificação")
            }
        }
    }

    fun markAllRead(userId: UUID) {
        db.tx {
            Notifications.update({ (Notifications.userId eq userId) and Notifications.readAt.isNull() }) { it[readAt] = OffsetDateTime.now(clock) }
        }
    }

    fun subscriptions(userId: UUID): List<String> = db.tx {
        Subscriptions.selectAll().where { Subscriptions.userId eq userId }.map { it[Subscriptions.categoryId].value.toString() }
    }

    fun setSubscriptions(userId: UUID, categoryIds: List<String>): List<String> = db.tx {
        val ids = validCategories(categoryIds)
        Subscriptions.deleteWhere { Subscriptions.userId eq userId }
        Subscriptions.batchInsert(ids, shouldReturnGeneratedValues = false) { this[Subscriptions.userId] = userId; this[Subscriptions.categoryId] = it }
        ids.map(UUID::toString)
    }

    fun defaultSubscriptions(): List<String> = db.tx {
        DefaultSubscriptions.selectAll().map { it[DefaultSubscriptions.categoryId].value.toString() }
    }

    fun setDefaultSubscriptions(categoryIds: List<String>): List<String> = db.tx {
        val ids = validCategories(categoryIds)
        DefaultSubscriptions.deleteAll()
        DefaultSubscriptions.batchInsert(ids, shouldReturnGeneratedValues = false) { this[DefaultSubscriptions.categoryId] = it }
        ids.map(UUID::toString)
    }

    private fun validCategories(raw: List<String>): List<UUID> {
        val ids = raw.map { runCatching { UUID.fromString(it) }.getOrNull() ?: throw ApiException.notFound("Categoria") }.distinct()
        val existing = Categories.selectAll().where { Categories.id inList ids }.map { it[Categories.id].value }.toSet()
        if (existing.size != ids.size) throw ApiException.notFound("Categoria")
        return ids
    }

    private fun unreadCountInTx(userId: UUID): Long =
        Notifications.selectAll().where { (Notifications.userId eq userId) and Notifications.readAt.isNull() }.count()

    private fun query(limit: Int = 1000, where: SqlExpressionBuilder.() -> Op<Boolean>): List<ResultRow> =
        (Notifications innerJoin Versions innerJoin Products innerJoin Categories).selectAll()
            .where(where)
            .orderBy(Notifications.createdAt to SortOrder.DESC)
            .limit(limit)
            .toList()

    private fun toDtos(rows: List<ResultRow>): List<NotificationDto> {
        val names = CatalogService.userNames(rows.flatMap { listOfNotNull(it[Versions.publishedBy]?.value, it[Versions.discontinuedBy]?.value) })
        return rows.map {
            val kind = if (it[Notifications.type] == NotificationType.PUBLISHED) NotificationKind.PUBLISHED else NotificationKind.DISCONTINUED
            val actorId = if (kind == NotificationKind.PUBLISHED) it[Versions.publishedBy] else it[Versions.discontinuedBy]
            NotificationDto(
                id = it[Notifications.id].value.toString(),
                kind = kind,
                versionId = it[Versions.id].value.toString(),
                productName = it[Products.name],
                versionNumber = it[Versions.number],
                releaseType = it[Versions.releaseType],
                categoryId = it[Categories.id].value.toString(),
                categoryName = it[Categories.name],
                actor = actorId?.value?.let { id -> names[id] } ?: "?",
                reason = if (kind == NotificationKind.DISCONTINUED) it[Versions.discontinuedReason] else null,
                createdAt = it[Notifications.createdAt].toString(),
                read = it[Notifications.readAt] != null,
            )
        }
    }
}
