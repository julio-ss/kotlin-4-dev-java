package br.jss.filezire.client.transfer

import br.jss.filezire.client.api.ApiFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.nio.file.Files
import java.nio.file.Paths
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Fila de transferências: no máximo [maxUploads] uploads e [maxDownloads] downloads simultâneos.
 * Estado persistido a cada mudança relevante; ao reiniciar o app, as pendentes são retomadas.
 */
class TransferManager(
    private val store: TransferStore,
    private val uploads: UploadEngine,
    private val downloads: DownloadEngine,
    private val scope: CoroutineScope,
    private val maxUploads: Int = 1,
    private val maxDownloads: Int = 2,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _items = MutableStateFlow(store.load().map { if (it.status == TransferStatus.RUNNING) it.copy(status = TransferStatus.QUEUED) else it })
    val items: StateFlow<List<TransferItem>> = _items.asStateFlow()

    /** Velocidade (bytes/s) das transferências em andamento. */
    private val _speeds = MutableStateFlow<Map<String, Long>>(emptyMap())
    val speeds: StateFlow<Map<String, Long>> = _speeds.asStateFlow()

    private val _finished = MutableSharedFlow<TransferItem>(extraBufferCapacity = 64)
    val finished: SharedFlow<TransferItem> = _finished

    private val jobs = ConcurrentHashMap<String, Job>()
    private val pausing = ConcurrentHashMap.newKeySet<String>()
    private var lastSave = 0L
    private var started = false

    /** Começa a processar a fila (chamar após o login). */
    fun start() {
        started = true
        pump()
    }

    /** Para tudo (logout): transferências em andamento voltam para a fila. */
    fun stop() {
        started = false
        jobs.keys.forEach { id -> jobs.remove(id)?.cancel() }
        _items.update { list -> list.map { if (it.status == TransferStatus.RUNNING) it.copy(status = TransferStatus.QUEUED, message = null) else it } }
        persist(force = true)
    }

    fun enqueueUpload(label: String, fileName: String, localPath: String, size: Long, sha256: String, uploadId: String, versionId: String): TransferItem {
        val modified = runCatching { Files.getLastModifiedTime(Paths.get(localPath)).toMillis() }.getOrDefault(0L)
        return add(TransferItem(UUID.randomUUID().toString(), TransferKind.UPLOAD, label, fileName, localPath, size, sha256, uploadId = uploadId, versionId = versionId, lastModified = modified))
    }

    fun enqueueDownload(label: String, fileName: String, fileId: String, size: Long, sha256: String, targetPath: String): TransferItem =
        add(TransferItem(UUID.randomUUID().toString(), TransferKind.DOWNLOAD, label, fileName, targetPath, size, sha256, fileId = fileId))

    fun pause(id: String) {
        pausing += id
        jobs[id]?.cancel() ?: setStatus(id, TransferStatus.PAUSED)
    }

    fun resume(id: String) {
        setStatus(id, TransferStatus.QUEUED, null)
        pump()
    }

    /** Remove da lista (cancela se estiver em andamento). Downloads incompletos têm o arquivo parcial apagado. */
    fun remove(id: String) {
        jobs.remove(id)?.cancel()
        val item = _items.value.firstOrNull { it.id == id } ?: return
        if (item.kind == TransferKind.DOWNLOAD && item.status != TransferStatus.DONE) {
            runCatching { Files.deleteIfExists(Paths.get(item.localPath + ".part")) }
        }
        _items.update { list -> list.filterNot { it.id == id } }
        persist(force = true)
    }

    fun clearFinished() {
        _items.update { list -> list.filterNot { it.status == TransferStatus.DONE } }
        persist(force = true)
    }

    private fun add(item: TransferItem): TransferItem {
        _items.update { it + item }
        persist(force = true)
        pump()
        return item
    }

    @Synchronized
    private fun pump() {
        if (!started) return
        for (kind in TransferKind.entries) {
            val limit = if (kind == TransferKind.UPLOAD) maxUploads else maxDownloads
            var running = _items.value.count { it.kind == kind && it.status == TransferStatus.RUNNING }
            for (item in _items.value.filter { it.kind == kind && it.status == TransferStatus.QUEUED }) {
                if (running >= limit) break
                running++
                setStatus(item.id, TransferStatus.RUNNING, null)
                jobs[item.id] = scope.launch { run(item.id) }
            }
        }
    }

    private suspend fun run(id: String) {
        val item = _items.value.first { it.id == id }
        var windowStart = clock()
        var windowBytes = item.transferred
        val sink = ProgressSink { transferred, message ->
            val now = clock()
            if (now - windowStart >= 1000) {
                val speed = (transferred - windowBytes) * 1000 / (now - windowStart)
                _speeds.update { it + (id to speed.coerceAtLeast(0)) }
                windowStart = now
                windowBytes = transferred
            }
            _items.update { list -> list.map { if (it.id == id) it.copy(transferred = transferred, message = message) else it } }
            persist()
        }
        val final = try {
            when (item.kind) {
                TransferKind.UPLOAD -> uploads.upload(item, sink)
                TransferKind.DOWNLOAD -> downloads.download(item, sink)
            }
            TransferStatus.DONE to null
        } catch (e: CancellationException) {
            if (pausing.remove(id)) TransferStatus.PAUSED to null else TransferStatus.QUEUED to null
        } catch (e: ApiFailure) {
            TransferStatus.FAILED to e.message
        } catch (e: TransferException) {
            TransferStatus.FAILED to e.message
        } catch (e: Exception) {
            TransferStatus.FAILED to (e.message ?: e::class.simpleName)
        }
        jobs.remove(id)
        _speeds.update { it - id }
        if (_items.value.none { it.id == id }) return // removido durante a execução
        setStatus(id, final.first, final.second)
        if (final.first == TransferStatus.DONE || final.first == TransferStatus.FAILED) {
            _items.value.firstOrNull { it.id == id }?.let { _finished.tryEmit(it) }
        }
        pump()
    }

    private fun setStatus(id: String, status: TransferStatus, message: String? = null) {
        _items.update { list -> list.map { if (it.id == id) it.copy(status = status, message = message) else it } }
        persist(force = true)
    }

    private fun persist(force: Boolean = false) {
        val now = clock()
        if (!force && now - lastSave < 2000) return
        lastSave = now
        runCatching { store.save(_items.value) }
    }
}
