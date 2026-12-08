package br.jss.filezire.server.storage

import br.jss.filezire.server.storage.BlobStorage.FinalizeResult
import br.jss.filezire.server.storage.BlobStorage.PartResult
import java.nio.file.Files
import java.util.UUID
import kotlin.io.path.readBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FileSystemBlobStorageTest {

    private val root = Files.createTempDirectory("blobs-test")
    private val storage = FileSystemBlobStorage(root)
    private val content = ByteArray(25_000) { (it % 251).toByte() }
    private val parts = content.toList().chunked(10_000).map { it.toByteArray() }
    private val sha = sha256Hex(content)

    private fun upload(id: UUID, order: List<Int> = parts.indices.toList()) = order.forEach { i ->
        assertEquals(PartResult.Ok, storage.writePart(id, i, parts[i].inputStream(), parts[i].size.toLong(), sha256Hex(parts[i])))
    }

    @Test
    fun `parts out of order are assembled and stored by hash`() {
        val id = UUID.randomUUID()
        upload(id, listOf(2, 0, 1))
        val result = assertIs<FinalizeResult.Ok>(storage.finalize(id, parts.size, sha))
        assertEquals(content.size.toLong(), result.size)
        assertEquals("blobs/${sha.take(2)}/${sha.substring(2, 4)}/$sha", result.path)
        assertContentEquals(content, storage.open(sha).readBytes())
        assertFalse(Files.exists(root.resolve("tmp/$id")), "área temporária deve ser limpa")
    }

    @Test
    fun `part with wrong hash or size is rejected and not kept`() {
        val id = UUID.randomUUID()
        assertIs<PartResult.HashMismatch>(storage.writePart(id, 0, parts[0].inputStream(), parts[0].size.toLong(), "0".repeat(64)))
        assertIs<PartResult.SizeMismatch>(storage.writePart(id, 0, parts[0].inputStream(), 5, sha256Hex(parts[0])))
        assertIs<PartResult.SizeMismatch>(storage.writePart(id, 0, parts[0].inputStream(), 20_000, sha256Hex(parts[0])))
        assertFalse(Files.exists(root.resolve("tmp/$id/0.part")))
    }

    @Test
    fun `resending a part is idempotent`() {
        val id = UUID.randomUUID()
        upload(id)
        upload(id, listOf(1))
        assertIs<FinalizeResult.Ok>(storage.finalize(id, parts.size, sha))
    }

    @Test
    fun `final hash mismatch is reported`() {
        val id = UUID.randomUUID()
        upload(id)
        val wrong = "f".repeat(64)
        assertEquals(sha, assertIs<FinalizeResult.Mismatch>(storage.finalize(id, parts.size, wrong)).actual)
        assertFalse(storage.exists(wrong))
    }

    @Test
    fun `second upload of same content reuses existing blob`() {
        val a = UUID.randomUUID()
        val b = UUID.randomUUID()
        upload(a); upload(b)
        assertIs<FinalizeResult.Ok>(storage.finalize(a, parts.size, sha))
        assertIs<FinalizeResult.Ok>(storage.finalize(b, parts.size, sha))
        assertTrue(storage.exists(sha))
        assertTrue(storage.freeBytes() > 0)
    }

    @Test
    fun `temp dir outside root keeps partial uploads out of the synced folder`() {
        val synced = Files.createTempDirectory("onedrive-like")
        val local = Files.createTempDirectory("local-tmp")
        val st = FileSystemBlobStorage(synced, local)
        val id = UUID.randomUUID()
        parts.forEachIndexed { i, p -> assertEquals(PartResult.Ok, st.writePart(id, i, p.inputStream(), p.size.toLong(), sha256Hex(p))) }
        assertTrue(Files.exists(local.resolve("$id/0.part")))
        assertFalse(Files.exists(synced.resolve("tmp")), "nada de partes na pasta sincronizada")
        assertIs<FinalizeResult.Ok>(st.finalize(id, parts.size, sha))
        assertContentEquals(content, st.open(sha).readBytes())
        assertFalse(Files.exists(local.resolve(id.toString())))
        Files.list(synced.resolve("blobs/${sha.take(2)}/${sha.substring(2, 4)}")).use { files ->
            assertEquals(listOf(sha), files.map { it.fileName.toString() }.toList(), "nenhum arquivo provisório sobrando")
        }
    }
}
