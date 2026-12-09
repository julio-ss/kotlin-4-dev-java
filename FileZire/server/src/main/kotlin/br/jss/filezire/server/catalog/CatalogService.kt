package br.jss.filezire.server.catalog

import br.jss.filezire.server.auth.UserPrincipal
import br.jss.filezire.server.db.Categories
import br.jss.filezire.server.db.Db
import br.jss.filezire.server.db.Products
import br.jss.filezire.server.db.Users
import br.jss.filezire.server.db.Versions
import br.jss.filezire.server.error.ApiException
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.SemVer
import br.jss.filezire.shared.VersionStatus
import br.jss.filezire.shared.dto.CategoryDto
import br.jss.filezire.shared.dto.ProductDto
import br.jss.filezire.shared.dto.SaveCategoryRequest
import br.jss.filezire.shared.dto.SaveProductRequest
import br.jss.filezire.shared.dto.VersionSummaryDto
import io.ktor.http.HttpStatusCode
import org.jetbrains.exposed.sql.Op
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insertAndGetId
import org.jetbrains.exposed.sql.lowerCase
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.util.UUID

class CatalogService(private val db: Db) {

    fun categories(): List<CategoryDto> = db.tx {
        Categories.selectAll().orderBy(Categories.name to SortOrder.ASC).map { it.toCategoryDto() }
    }

    fun products(categoryId: UUID, includeInactive: Boolean): List<ProductDto> = db.tx {
        requireCategory(categoryId)
        Products.selectAll()
            .where { (Products.categoryId eq categoryId) and (if (includeInactive) Op.TRUE else Products.active eq true) }
            .orderBy(Products.name to SortOrder.ASC)
            .map { it.toProductDto() }
    }

    fun product(id: UUID): ProductDto = db.tx {
        Products.selectAll().where { Products.id eq id }.singleOrNull()?.toProductDto() ?: throw ApiException.notFound("Produto")
    }

    /**
     * Versões do produto visíveis ao usuário: publicadas e descontinuadas; rascunhos só do próprio autor (Admin vê todos).
     * Ordem: se todos os números forem SemVer, por versão decrescente; senão, por data decrescente.
     */
    fun versions(productId: UUID, user: UserPrincipal): List<VersionSummaryDto> = db.tx {
        Products.selectAll().where { Products.id eq productId }.singleOrNull() ?: throw ApiException.notFound("Produto")
        val visibleDrafts = Op.build {
            if (user.role == Role.ADMIN) Versions.status eq VersionStatus.DRAFT
            else (Versions.status eq VersionStatus.DRAFT) and (Versions.createdBy eq user.id)
        }
        val rows = Versions.selectAll()
            .where { (Versions.productId eq productId) and ((Versions.status neq VersionStatus.DRAFT) or visibleDrafts) }
            .toList()
        val names = userNames(rows.flatMap { listOfNotNull(it[Versions.createdBy].value, it[Versions.publishedBy]?.value) })
        sortVersions(rows).map { it.toSummary(names) }
    }

    fun createCategory(req: SaveCategoryRequest): CategoryDto = db.tx {
        val (name, slug) = validCategory(req)
        ensureUniqueCategory(name, slug, null)
        val id = Categories.insertAndGetId {
            it[Categories.name] = name
            it[Categories.slug] = slug
            it[releaseNotesRequired] = req.releaseNotesRequired
        }
        Categories.selectAll().where { Categories.id eq id }.single().toCategoryDto()
    }

    fun updateCategory(id: UUID, req: SaveCategoryRequest): CategoryDto = db.tx {
        requireCategory(id)
        val (name, slug) = validCategory(req)
        ensureUniqueCategory(name, slug, id)
        Categories.update({ Categories.id eq id }) {
            it[Categories.name] = name
            it[Categories.slug] = slug
            it[releaseNotesRequired] = req.releaseNotesRequired
        }
        Categories.selectAll().where { Categories.id eq id }.single().toCategoryDto()
    }

    fun createProduct(req: SaveProductRequest): ProductDto = db.tx {
        val categoryId = req.categoryId.toUuid("Categoria")
        requireCategory(categoryId)
        val name = validProductName(req.name)
        ensureUniqueProduct(categoryId, name, null)
        val id = Products.insertAndGetId {
            it[Products.categoryId] = categoryId
            it[Products.name] = name
            it[description] = req.description.trim()
            it[active] = req.active
        }
        Products.selectAll().where { Products.id eq id }.single().toProductDto()
    }

    fun updateProduct(id: UUID, req: SaveProductRequest): ProductDto = db.tx {
        Products.selectAll().where { Products.id eq id }.singleOrNull() ?: throw ApiException.notFound("Produto")
        val categoryId = req.categoryId.toUuid("Categoria")
        requireCategory(categoryId)
        val name = validProductName(req.name)
        ensureUniqueProduct(categoryId, name, id)
        Products.update({ Products.id eq id }) {
            it[Products.categoryId] = categoryId
            it[Products.name] = name
            it[description] = req.description.trim()
            it[active] = req.active
        }
        Products.selectAll().where { Products.id eq id }.single().toProductDto()
    }

    private fun requireCategory(id: UUID) {
        if (Categories.selectAll().where { Categories.id eq id }.empty()) throw ApiException.notFound("Categoria")
    }

    private fun validCategory(req: SaveCategoryRequest): Pair<String, String> {
        val name = req.name.trim()
        val slug = req.slug.trim().lowercase()
        if (name.isEmpty() || name.length > 128) throw ApiException.validation("Nome da categoria deve ter de 1 a 128 caracteres")
        if (!SLUG.matches(slug)) throw ApiException.validation("Identificador deve ter de 2 a 64 caracteres: letras minúsculas, números e hífen")
        return name to slug
    }

    private fun ensureUniqueCategory(name: String, slug: String, exceptId: UUID?) {
        val clash = Categories.selectAll()
            .where { (Categories.name.lowerCase() eq name.lowercase()) or (Categories.slug eq slug) }
            .any { it[Categories.id].value != exceptId }
        if (clash) throw ApiException(HttpStatusCode.Conflict, ErrorCode.VALIDATION, "Já existe uma categoria com esse nome ou identificador")
    }

    private fun validProductName(raw: String): String {
        val name = raw.trim()
        if (name.isEmpty() || name.length > 128) throw ApiException.validation("Nome do produto deve ter de 1 a 128 caracteres")
        return name
    }

    private fun ensureUniqueProduct(categoryId: UUID, name: String, exceptId: UUID?) {
        val clash = Products.selectAll()
            .where { (Products.categoryId eq categoryId) and (Products.name.lowerCase() eq name.lowercase()) }
            .any { it[Products.id].value != exceptId }
        if (clash) throw ApiException(HttpStatusCode.Conflict, ErrorCode.VALIDATION, "Já existe um produto com esse nome nesta categoria")
    }

    companion object {
        private val SLUG = Regex("^[a-z0-9][a-z0-9-]{1,63}$")

        fun sortVersions(rows: List<ResultRow>): List<ResultRow> {
            val byDate = compareByDescending<ResultRow> { it[Versions.publishedAt] ?: it[Versions.createdAt] }
                .thenByDescending { it[Versions.createdAt] }
            val parsed = rows.associateWith { SemVer.parse(it[Versions.number]) }
            return if (parsed.values.all { it != null }) {
                rows.sortedWith(compareByDescending<ResultRow> { parsed[it]!! }.then(byDate))
            } else {
                rows.sortedWith(byDate)
            }
        }

        fun userNames(ids: Collection<UUID>): Map<UUID, String> =
            if (ids.isEmpty()) emptyMap()
            else Users.selectAll().where { Users.id inList ids.distinct() }.associate { it[Users.id].value to it[Users.displayName] }
    }
}

fun String.toUuid(what: String): UUID =
    runCatching { UUID.fromString(this) }.getOrNull() ?: throw ApiException.notFound(what)

fun ResultRow.toCategoryDto() = CategoryDto(
    id = this[Categories.id].value.toString(),
    name = this[Categories.name],
    slug = this[Categories.slug],
    releaseNotesRequired = this[Categories.releaseNotesRequired],
)

fun ResultRow.toProductDto() = ProductDto(
    id = this[Products.id].value.toString(),
    categoryId = this[Products.categoryId].value.toString(),
    name = this[Products.name],
    description = this[Products.description],
    active = this[Products.active],
)

fun ResultRow.toSummary(names: Map<UUID, String>) = VersionSummaryDto(
    id = this[Versions.id].value.toString(),
    productId = this[Versions.productId].value.toString(),
    number = this[Versions.number],
    status = this[Versions.status],
    createdBy = names[this[Versions.createdBy].value] ?: "?",
    publishedBy = this[Versions.publishedBy]?.value?.let { names[it] },
    publishedAt = this[Versions.publishedAt]?.toString(),
    duplicateWithReservation = this[Versions.duplicateReservation],
    releaseType = this[Versions.releaseType],
)
