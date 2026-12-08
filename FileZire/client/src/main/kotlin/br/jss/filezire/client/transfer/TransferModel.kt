package br.jss.filezire.client.transfer

import br.jss.filezire.client.api.ApiFailure
import br.jss.filezire.client.api.ClientJson
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

@Serializable
enum class TransferKind { UPLOAD, DOWNLOAD }

@Serializable
enum class TransferStatus { QUEUED, RUNNING, PAUSED, DONE, FAILED }

@Serializable
data class TransferItem(
    val id: String,
    val kind: TransferKind,
    /** Ex.: "SO Terminal X 2.4.0". */
    val label: String,
    val fileName: String,
    val localPath: String,
    val size: Long,
    val sha256: String,
    val uploadId: String? = null,
    val fileId: String? = null,
    val versionId: String? = null,
    /** Data de modificação do arquivo local quando o hash foi calculado (upload). */
    val lastModified: Long = 0,
    val status: TransferStatus = TransferStatus.QUEUED,
    val transferred: Long = 0,
    /** Último erro, ou aviso transitório (ex.: aguardando conexão) enquanto RUNNING. */
    val message: String? = null,
)

/** Erro definitivo de transferência (não adianta tentar de novo automaticamente). */
class TransferException(message: String) : Exception(message)

/** Fila persistida em %APPDATA%\FileZire\transfers.json (escrita atômica). */
class TransferStore(private val file: Path) {
    private val serializer = ListSerializer(TransferItem.serializer())

    fun load(): List<TransferItem> = runCatching { ClientJson.decodeFromString(serializer, Files.readString(file)) }.getOrElse { emptyList() }

    @Synchronized
    fun save(items: List<TransferItem>) {
        Files.createDirectories(file.parent)
        val tmp = file.resolveSibling(file.fileName.toString() + ".tmp")
        Files.writeString(tmp, ClientJson.encodeToString(serializer, items))
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}

/** Repetição com espera exponencial (1 s → 60 s) para falhas de rede/servidor. */
class Backoff(private val initialMs: Long = 1_000, private val maxMs: Long = 60_000, private val maxAttempts: Int = Int.MAX_VALUE) {
    suspend fun <T> retry(onRetry: (ApiFailure, Long) -> Unit = { _, _ -> }, block: suspend () -> T): T {
        var wait = initialMs
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: ApiFailure) {
                attempt++
                if (!e.isRetryable || attempt >= maxAttempts) throw e
                onRetry(e, wait)
                delay(wait)
                wait = (wait * 2).coerceAtMost(maxMs)
            }
        }
    }
}

object FileHasher {
    private const val BUFFER = 1024 * 1024

    /** SHA-256 em streaming; cancelável; [onProgress] recebe bytes lidos acumulados. */
    suspend fun sha256(path: Path, onProgress: (Long) -> Unit = {}): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteBuffer.allocate(BUFFER)
        var total = 0L
        FileChannel.open(path, StandardOpenOption.READ).use { ch ->
            while (true) {
                coroutineContext.ensureActive()
                buffer.clear()
                val n = ch.read(buffer)
                if (n < 0) break
                buffer.flip()
                digest.update(buffer)
                total += n
                onProgress(total)
            }
        }
        return digest.digest().toHex()
    }

    fun sha256(bytes: ByteArray, length: Int = bytes.size): String {
        val d = MessageDigest.getInstance("SHA-256")
        d.update(bytes, 0, length)
        return d.digest().toHex()
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
