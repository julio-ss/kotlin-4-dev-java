package br.jss.filezire.client.transfer

import br.jss.filezire.client.api.ApiClient
import br.jss.filezire.client.api.ApiFailure
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.UploadStatus
import br.jss.filezire.shared.dto.UploadStatusDto
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.atomic.AtomicLong

/** Callback de progresso: bytes confirmados e mensagem transitória (null = tudo normal). */
fun interface ProgressSink {
    fun update(transferred: Long, message: String?)
}

/**
 * Upload retomável: pergunta ao servidor quais partes faltam, envia até [parallelism] em paralelo
 * (com hash por parte) e conclui. Hash final divergente → reinicia uma vez; na segunda, erro.
 */
class UploadEngine(
    private val api: ApiClient,
    private val backoff: Backoff = Backoff(),
    private val parallelism: Int = 3,
) {
    suspend fun upload(item: TransferItem, progress: ProgressSink) = withContext(Dispatchers.IO) {
        val uploadId = requireNotNull(item.uploadId)
        val path = Paths.get(item.localPath)
        checkUnchanged(item, path)
        var restartsLeft = 1

        while (true) {
            var status = backoff.retry(retryMessage(progress, item.transferred)) { api.uploadStatus(uploadId) }
            if (status.status == UploadStatus.COMPLETED) {
                progress.update(item.size, null)
                return@withContext
            }
            if (status.status == UploadStatus.DISCARDED) status = api.restartUpload(uploadId)

            sendMissingParts(path, status, progress)

            try {
                backoff.retry(retryMessage(progress, item.size)) { api.completeUpload(uploadId) }
                progress.update(item.size, null)
                return@withContext
            } catch (e: ApiFailure) {
                if (e.code != ErrorCode.HASH_MISMATCH || restartsLeft-- <= 0) throw e
                progress.update(0, "Arquivo chegou corrompido; reenviando do início…")
                api.restartUpload(uploadId)
            }
        }
    }

    private suspend fun sendMissingParts(path: Path, status: UploadStatusDto, progress: ProgressSink) = coroutineScope {
        val received = status.receivedParts.toSet()
        val confirmed = AtomicLong(received.sumOf { partLength(status, it) })
        progress.update(confirmed.get(), null)
        val gate = Semaphore(parallelism)
        FileChannel.open(path, StandardOpenOption.READ).use { channel ->
            (0 until status.partCount).filter { it !in received }.map { part ->
                async {
                    gate.withPermit {
                        val len = partLength(status, part).toInt()
                        sendPart(channel, status, part, len, progress, confirmed)
                        progress.update(confirmed.addAndGet(len.toLong()), null)
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun sendPart(channel: FileChannel, status: UploadStatusDto, part: Int, len: Int, progress: ProgressSink, confirmed: AtomicLong) {
        var corruptRetries = 3
        while (true) {
            val bytes = ByteArray(len)
            val buf = ByteBuffer.wrap(bytes)
            var pos = part.toLong() * status.partSize
            while (buf.hasRemaining()) {
                val n = channel.read(buf, pos)
                if (n < 0) throw TransferException("O arquivo local ficou menor durante o envio")
                pos += n
            }
            val sha = FileHasher.sha256(bytes)
            try {
                backoff.retry(retryMessage(progress, confirmed.get())) { api.putPart(status.uploadId, part, bytes, sha) }
                return
            } catch (e: ApiFailure) {
                // Corrompeu no caminho: tenta a mesma parte mais algumas vezes.
                if (e.code != ErrorCode.HASH_MISMATCH || corruptRetries-- <= 0) throw e
            }
        }
    }

    private fun checkUnchanged(item: TransferItem, path: Path) {
        if (!Files.isRegularFile(path)) throw TransferException("Arquivo local não encontrado: ${item.localPath}")
        val size = Files.size(path)
        val modified = Files.getLastModifiedTime(path).toMillis()
        if (size != item.size || (item.lastModified != 0L && modified != item.lastModified)) {
            throw TransferException("O arquivo foi alterado depois da seleção. Exclua o rascunho e crie a versão novamente.")
        }
    }

    private fun partLength(s: UploadStatusDto, part: Int): Long =
        if (part < s.partCount - 1) s.partSize else s.size - s.partSize * (s.partCount - 1)
}

/** Download retomável (Range) com verificação de SHA-256 ao final. */
class DownloadEngine(
    private val api: ApiClient,
    private val backoff: Backoff = Backoff(),
) {
    suspend fun download(item: TransferItem, progress: ProgressSink): Path = withContext(Dispatchers.IO) {
        val target = Paths.get(item.localPath)
        val partial = target.resolveSibling(target.fileName.toString() + ".part")
        Files.createDirectories(target.parent)

        backoff.retry(retryMessage(progress, item.transferred)) {
            val offset = if (Files.exists(partial)) Files.size(partial) else 0L
            if (offset < item.size || item.size == 0L) {
                api.download(requireNotNull(item.fileId), offset) { status, _, body ->
                    // 200 = servidor ignorou o Range: recomeça do zero.
                    val append = status == 206 && offset > 0
                    val options = if (append) arrayOf(StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND)
                    else arrayOf(StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)
                    var written = if (append) offset else 0L
                    FileChannel.open(partial, *options).use { out ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            val n = body.readAvailable(buffer)
                            if (n < 0) break
                            if (n == 0) continue
                            out.write(ByteBuffer.wrap(buffer, 0, n))
                            written += n
                            progress.update(written, null)
                        }
                    }
                }
            }
        }

        progress.update(item.size, "Verificando integridade…")
        val actual = FileHasher.sha256(partial)
        if (!actual.equals(item.sha256, ignoreCase = true)) {
            Files.deleteIfExists(partial)
            throw TransferException("O arquivo baixado não confere com o original (hash diferente). Baixe novamente.")
        }
        Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING)
        progress.update(item.size, null)
        target
    }
}

private fun retryMessage(progress: ProgressSink, transferred: Long): (ApiFailure, Long) -> Unit = { e, wait ->
    progress.update(transferred, "${e.message} — nova tentativa em ${wait / 1000}s")
}
