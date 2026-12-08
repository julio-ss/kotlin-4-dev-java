package br.jss.filezire.server.version

import br.jss.filezire.server.db.Products
import br.jss.filezire.server.db.VersionFiles
import br.jss.filezire.server.db.Versions
import br.jss.filezire.server.error.ApiException
import br.jss.filezire.shared.ConflictType
import br.jss.filezire.shared.VersionStatus
import br.jss.filezire.shared.dto.DuplicateConflict
import br.jss.filezire.shared.dto.FileDescriptor
import org.jetbrains.exposed.sql.JoinType
import org.jetbrains.exposed.sql.Op
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.lowerCase
import org.jetbrains.exposed.sql.selectAll
import java.util.UUID

/**
 * Regras de duplicidade (spec §5.1). Rascunhos não contam; versões descontinuadas contam.
 * Deve ser chamado dentro de uma transação.
 */
object DuplicateChecker {

    fun check(productId: UUID, number: String, files: List<FileDescriptor>, excludeVersionId: UUID? = null): List<DuplicateConflict> {
        val repeated = files.groupBy { it.sha256.lowercase() }.filterValues { it.size > 1 }
        if (repeated.isNotEmpty()) {
            val names = repeated.values.first().joinToString(", ") { it.name }
            throw ApiException.validation("Arquivos idênticos selecionados na mesma versão: $names")
        }
        val notSelf = excludeVersionId?.let { id -> Op.build { Versions.id neq id } } ?: Op.TRUE
        val counted = Op.build { Versions.status neq VersionStatus.DRAFT }

        val numberConflicts = (Versions innerJoin Products).selectAll()
            .where {
                (Versions.productId eq productId) and
                    (Versions.number.lowerCase() eq number.trim().lowercase()) and counted and notSelf
            }
            .map {
                DuplicateConflict(
                    type = ConflictType.NUMBER,
                    productName = it[Products.name],
                    versionNumber = it[Versions.number],
                    versionId = it[Versions.id].value.toString(),
                )
            }

        val bySha = files.associateBy { it.sha256.lowercase() }
        val contentConflicts = if (bySha.isEmpty()) emptyList() else
            VersionFiles
                .join(Versions, JoinType.INNER, VersionFiles.versionId, Versions.id)
                .join(Products, JoinType.INNER, Versions.productId, Products.id)
                .selectAll()
                .where { (VersionFiles.sha256 inList bySha.keys) and counted and notSelf }
                .map {
                    DuplicateConflict(
                        type = ConflictType.CONTENT,
                        productName = it[Products.name],
                        versionNumber = it[Versions.number],
                        versionId = it[Versions.id].value.toString(),
                        existingFileName = it[VersionFiles.name],
                        localFileName = bySha[it[VersionFiles.sha256]]?.name,
                    )
                }

        return numberConflicts + contentConflicts
    }
}
