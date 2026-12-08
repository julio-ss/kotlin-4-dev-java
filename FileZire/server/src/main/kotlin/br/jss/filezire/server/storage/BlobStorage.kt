package br.jss.filezire.server.storage

import java.io.InputStream
import java.nio.file.Path
import java.util.UUID

/** Armazenamento de conteúdo endereçado por SHA-256. Implementação trocável (disco hoje, S3/MinIO no futuro). */
interface BlobStorage {

    sealed interface PartResult {
        data object Ok : PartResult
        data class SizeMismatch(val expected: Long, val actual: Long) : PartResult
        data class HashMismatch(val expected: String, val actual: String) : PartResult
    }

    sealed interface FinalizeResult {
        data class Ok(val size: Long, val path: String) : FinalizeResult
        data class Mismatch(val actual: String) : FinalizeResult
    }

    /** Grava uma parte. Só substitui a parte anterior se tamanho e hash conferirem. */
    fun writePart(uploadId: UUID, part: Int, source: InputStream, expectedSize: Long, expectedSha256: String): PartResult

    /** Concatena as partes 0 até partCount-1, confere o hash final e move para a área definitiva. */
    fun finalize(uploadId: UUID, partCount: Int, expectedSha256: String): FinalizeResult

    fun open(sha256: String): Path
    fun exists(sha256: String): Boolean
    fun delete(sha256: String)
    fun discard(uploadId: UUID)
    fun freeBytes(): Long
}
