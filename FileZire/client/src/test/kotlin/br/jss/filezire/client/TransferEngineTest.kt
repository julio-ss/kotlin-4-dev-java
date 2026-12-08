package br.jss.filezire.client

import br.jss.filezire.client.api.ApiFailure
import br.jss.filezire.client.transfer.Backoff
import br.jss.filezire.client.transfer.DownloadEngine
import br.jss.filezire.client.transfer.FileHasher
import br.jss.filezire.client.transfer.ProgressSink
import br.jss.filezire.client.transfer.TransferException
import br.jss.filezire.client.transfer.TransferItem
import br.jss.filezire.client.transfer.TransferKind
import br.jss.filezire.client.transfer.TransferManager
import br.jss.filezire.client.transfer.TransferStatus
import br.jss.filezire.client.transfer.TransferStore
import br.jss.filezire.client.transfer.UploadEngine
import br.jss.filezire.shared.ErrorCode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.lang.reflect.Field
import java.nio.file.Files
import java.nio.file.Path
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TransferEngineTest {

    private val dir: Path = Files.createTempDirectory("fz-client")
    private val content = Random(7).nextBytes(2500) // 3 partes de 1024
    private val file: Path = dir.resolve("imagem.zip").also { Files.write(it, content) }
    private val server = FakeServer()
    private val api = server.client().also { it.loggedIn(server) }
    private val fastBackoff = Backoff(initialMs = 1, maxMs = 5)

    private fun uploadItem(id: String = "up1") = TransferItem(
        "t1", TransferKind.UPLOAD, "SO 1.0", "imagem.zip", file.toString(), content.size.toLong(),
        FileHasher.sha256(content), uploadId = id, lastModified = Files.getLastModifiedTime(file).toMillis(),
    )

    private val progress = mutableListOf<Pair<Long, String?>>()
    private val sink = ProgressSink { t, m -> synchronized(progress) { progress += t to m } }

    @Test
    fun `file hasher matches known sha256`() = runBlocking {
        val f = dir.resolve("abc.txt").also { Files.writeString(it, "abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", FileHasher.sha256(f))
    }

    @Test
    fun `upload survives network drops and server errors`() = runBlocking {
        server.newUpload("up1", content)
        server.fail("PUT /uploads/up1/parts/1", "io", "500")
        server.fail("POST /uploads/up1/complete", "io")
        UploadEngine(api, fastBackoff).upload(uploadItem(), sink)
        assertContentEquals(content, server.assembled("up1"))
        assertEquals(content.size.toLong(), progress.last().first)
        assertTrue(progress.any { it.second?.contains("nova tentativa") == true }, "deve avisar que está tentando de novo")
    }

    @Test
    fun `upload resumes sending only missing parts`() = runBlocking {
        val u = server.newUpload("up1", content)
        u.parts[0] = content.copyOfRange(0, 1024)
        UploadEngine(api, fastBackoff).upload(uploadItem(), sink)
        assertEquals(2, server.requests.count { it.startsWith("PUT /uploads/up1/parts/") })
        assertContentEquals(content, server.assembled("up1"))
    }

    @Test
    fun `final hash mismatch restarts once then fails`() = runBlocking {
        server.newUpload("up1", content)
        server.corruptOnComplete = true
        val e = assertFailsWith<ApiFailure> { UploadEngine(api, fastBackoff).upload(uploadItem(), sink) }
        assertEquals(ErrorCode.HASH_MISMATCH, e.code)
        assertEquals(2, server.uploads.getValue("up1").completes)
        assertEquals(1, server.requests.count { it == "POST /uploads/up1/restart" })
    }

    @Test
    fun `changed local file is refused`() = runBlocking {
        server.newUpload("up1", content)
        val item = uploadItem()
        Files.write(file, content + byteArrayOf(1))
        assertFailsWith<TransferException> { UploadEngine(api, fastBackoff).upload(item, sink) }
        Unit
    }

    @Test
    fun `expired access token is renewed transparently during upload`() = runBlocking {
        server.newUpload("up1", content)
        server.accessToken = "access-5" // token do cliente (access-1) deixa de valer
        server.refreshToken = "refresh-1"
        UploadEngine(api, fastBackoff).upload(uploadItem(), sink)
        assertContentEquals(content, server.assembled("up1"))
        assertEquals(1, server.requests.count { it == "POST /auth/refresh" }, "várias partes em paralelo, uma única renovação")
    }

    @Test
    fun `session expired callback when refresh is rejected`() = runBlocking {
        var expired = false
        api.onSessionExpired = { expired = true }
        server.accessToken = "access-9"
        server.refreshAllowed = false
        val e = assertFailsWith<ApiFailure> { api.unreadCount() }
        assertEquals(ErrorCode.UNAUTHORIZED, e.code)
        assertTrue(expired)
        assertEquals(null, api.session.value)
    }

    @Test
    fun `download resumes from partial file and verifies hash`() = runBlocking {
        server.files["f1"] = content
        val target = dir.resolve("out/imagem.zip")
        Files.createDirectories(target.parent)
        Files.write(target.resolveSibling("imagem.zip.part"), content.copyOfRange(0, 1000))
        server.fail("GET /files/f1", "io")
        val item = TransferItem("d1", TransferKind.DOWNLOAD, "SO", "imagem.zip", target.toString(), content.size.toLong(), FileHasher.sha256(content), fileId = "f1")
        DownloadEngine(api, fastBackoff).download(item, sink)
        assertContentEquals(content, Files.readAllBytes(target))
        assertFalse(Files.exists(target.resolveSibling("imagem.zip.part")))
    }

    @Test
    fun `download with wrong hash is discarded`() = runBlocking {
        server.files["f1"] = content
        val target = dir.resolve("bad/imagem.zip")
        val item = TransferItem("d1", TransferKind.DOWNLOAD, "SO", "imagem.zip", target.toString(), content.size.toLong(), "0".repeat(64), fileId = "f1")
        assertFailsWith<TransferException> { DownloadEngine(api, fastBackoff).download(item, sink) }
        assertFalse(Files.exists(target))
        assertFalse(Files.exists(target.resolveSibling("imagem.zip.part")))
    }

    @Test
    fun `manager runs queue, persists and emits finished`() = runBlocking {
        server.newUpload("up1", content)
        val store = TransferStore(dir.resolve("transfers.json"))
        val manager = TransferManager(store, UploadEngine(api, fastBackoff), DownloadEngine(api, fastBackoff), this)
        manager.start()
        manager.enqueueUpload("SO 1.0", "imagem.zip", file.toString(), content.size.toLong(), FileHasher.sha256(content), "up1", "v1")
        val done = withTimeout(10_000) { manager.finished.first() }
        assertEquals(TransferStatus.DONE, done.status)
        assertEquals(TransferStatus.DONE, store.load().single().status)
        manager.stop()
    }
}

/** Injeta uma sessão já logada no ApiClient (sem passar pelo /auth/login). */
fun br.jss.filezire.client.api.ApiClient.loggedIn(server: FakeServer) {
    val f: Field = this::class.java.getDeclaredField("_session").apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST")
    (f.get(this) as kotlinx.coroutines.flow.MutableStateFlow<br.jss.filezire.shared.dto.TokenPair?>).value = server.session()
}
