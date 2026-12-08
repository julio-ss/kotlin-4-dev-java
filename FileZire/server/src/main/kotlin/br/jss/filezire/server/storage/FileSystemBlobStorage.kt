package br.jss.filezire.server.storage

import br.jss.filezire.server.storage.BlobStorage.FinalizeResult
import br.jss.filezire.server.storage.BlobStorage.PartResult
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.UUID

/**
 * Layout em disco:
 * - `<tempDir>/<uploadId>/<n>.part`   partes recebidas (padrão: `<root>/tmp`)
 * - `<root>/blobs/ab/cd/<sha256>`      conteúdo definitivo
 *
 * [tempDir] pode ficar fora de [root] (ex.: root numa pasta sincronizada pelo OneDrive/SharePoint,
 * partes temporárias em disco local para não serem sincronizadas).
 */
class FileSystemBlobStorage(root: Path, tempDir: Path? = null) : BlobStorage {
    private val root: Path = root.toAbsolutePath().normalize()
    private val tmp = (tempDir ?: this.root.resolve("tmp")).toAbsolutePath().normalize()
    private val blobs = this.root.resolve("blobs")

    init {
        Files.createDirectories(tmp)
        Files.createDirectories(blobs)
    }

    override fun writePart(uploadId: UUID, part: Int, source: InputStream, expectedSize: Long, expectedSha256: String): PartResult {
        val dir = Files.createDirectories(uploadDir(uploadId))
        val staging = Files.createTempFile(dir, "$part.", ".incoming")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            Files.newOutputStream(staging).use { out ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val n = source.read(buffer)
                    if (n < 0) break
                    written += n
                    if (written > expectedSize) return PartResult.SizeMismatch(expectedSize, written)
                    digest.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                }
            }
            if (written != expectedSize) return PartResult.SizeMismatch(expectedSize, written)
            val actual = digest.digest().toHex()
            if (!actual.equals(expectedSha256, ignoreCase = true)) return PartResult.HashMismatch(expectedSha256, actual)
            Files.move(staging, dir.resolve("$part.part"), REPLACE_EXISTING, ATOMIC_MOVE)
            return PartResult.Ok
        } finally {
            Files.deleteIfExists(staging)
        }
    }

    override fun finalize(uploadId: UUID, partCount: Int, expectedSha256: String): FinalizeResult {
        val dir = uploadDir(uploadId)
        val assembled = dir.resolve("assembled")
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        Files.newOutputStream(assembled).use { out ->
            val buffer = ByteArray(BUFFER)
            for (i in 0 until partCount) {
                Files.newInputStream(dir.resolve("$i.part")).use { input ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                        size += n
                    }
                }
            }
        }
        val actual = digest.digest().toHex()
        if (!actual.equals(expectedSha256, ignoreCase = true)) {
            Files.deleteIfExists(assembled)
            return FinalizeResult.Mismatch(actual)
        }
        val target = blobPath(actual)
        Files.createDirectories(target.parent)
        // Se outro upload do mesmo conteúdo terminou antes, o conteúdo é idêntico: mantém o existente
        // (no Windows, substituir um arquivo aberto para download falharia).
        if (!Files.exists(target)) {
            try {
                moveIntoPlace(assembled, target)
            } catch (_: FileAlreadyExistsException) {
            } catch (_: java.nio.file.AccessDeniedException) {
                if (!Files.exists(target)) throw IllegalStateException("Não foi possível gravar o blob $actual")
            }
        }
        discard(uploadId)
        return FinalizeResult.Ok(size, root.relativize(target).toString().replace('\\', '/'))
    }

    /**
     * Move atômico quando possível. Se origem e destino estão em volumes diferentes, copia para um
     * arquivo provisório ao lado do destino e renomeia, para nunca expor um blob pela metade.
     */
    private fun moveIntoPlace(source: Path, target: Path) {
        try {
            Files.move(source, target, ATOMIC_MOVE)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            val staging = target.resolveSibling(target.fileName.toString() + ".incoming")
            Files.copy(source, staging, REPLACE_EXISTING)
            try {
                Files.move(staging, target, ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(staging)
            }
            Files.deleteIfExists(source)
        }
    }

    override fun open(sha256: String): Path = blobPath(sha256)

    override fun exists(sha256: String): Boolean = Files.isRegularFile(blobPath(sha256))

    override fun delete(sha256: String) {
        Files.deleteIfExists(blobPath(sha256))
    }

    override fun discard(uploadId: UUID) {
        val dir = uploadDir(uploadId)
        if (!Files.exists(dir)) return
        Files.walk(dir).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
    }

    override fun freeBytes(): Long = Files.getFileStore(root).usableSpace

    private fun uploadDir(uploadId: UUID): Path = tmp.resolve(uploadId.toString())

    private fun blobPath(sha256: String): Path {
        require(SHA256.matches(sha256)) { "SHA-256 inválido" }
        val sha = sha256.lowercase()
        return blobs.resolve(sha.substring(0, 2)).resolve(sha.substring(2, 4)).resolve(sha)
    }

    companion object {
        private const val BUFFER = 1024 * 1024
        val SHA256 = Regex("^[0-9a-fA-F]{64}$")
    }
}

fun ByteArray.toHex(): String {
    val chars = CharArray(size * 2)
    for (i in indices) {
        val v = this[i].toInt() and 0xff
        chars[i * 2] = HEX[v ushr 4]
        chars[i * 2 + 1] = HEX[v and 0x0f]
    }
    return String(chars)
}

private val HEX = "0123456789abcdef".toCharArray()

fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
