package br.jss.filezire.server.upload

import br.jss.filezire.server.TestEnv
import br.jss.filezire.server.auth
import br.jss.filezire.server.json
import br.jss.filezire.server.login
import br.jss.filezire.server.storage.sha256Hex
import br.jss.filezire.shared.ApiError
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.UploadStatus
import br.jss.filezire.shared.dto.CreateVersionRequest
import br.jss.filezire.shared.dto.CreateVersionResponse
import br.jss.filezire.shared.dto.FileDescriptor
import br.jss.filezire.shared.dto.TokenPair
import br.jss.filezire.shared.dto.TransferHeaders
import br.jss.filezire.shared.dto.UploadStatusDto
import br.jss.filezire.shared.dto.VersionDetailDto
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TransferTest {

    private val env = TestEnv()
    private val content = Random(42).nextBytes(2500) // 3 partes de 1024 (última com 452)
    private fun part(i: Int) = content.copyOfRange(i * 1024, minOf(content.size, (i + 1) * 1024))

    private suspend fun HttpClient.putPart(t: TokenPair, uploadId: String, i: Int, bytes: ByteArray = part(i), sha: String = sha256Hex(bytes)): HttpResponse =
        put("/uploads/$uploadId/parts/$i") { auth(t); header(TransferHeaders.PART_SHA256, sha); setBody(bytes) }

    private suspend fun HttpClient.newVersion(t: TokenPair, declaredSha: String = sha256Hex(content), name: String = "imagem.zip"): CreateVersionResponse {
        val p = env.createProduct("Manual ${Random.nextInt()}", "manual")
        return post("/versions") { auth(t); json(CreateVersionRequest(p.toString(), "1.0", listOf(FileDescriptor(name, declaredSha, content.size.toLong())), releaseType = br.jss.filezire.shared.ReleaseType.PRODUCTION)) }.body()
    }

    @Test
    fun `chunked upload out of order, resume, complete, publish and download with range`() = env.test { client ->
        env.createUser("pub", Role.PUBLISHER)
        env.createUser("leitor", Role.READER)
        val pub = client.login("pub")
        val res = client.newVersion(pub, name = "Imagem Ação.zip")
        val ticket = res.uploads.single()
        val id = ticket.uploadId!!
        assertEquals(1024, ticket.partSize)

        assertEquals(HttpStatusCode.NoContent, client.putPart(pub, id, 2).status)
        assertEquals(HttpStatusCode.NoContent, client.putPart(pub, id, 0).status)
        val st = client.get("/uploads/$id") { auth(pub) }.body<UploadStatusDto>()
        assertEquals(listOf(0, 2), st.receivedParts)
        assertEquals(3, st.partCount)

        val early = client.post("/uploads/$id/complete") { auth(pub) }
        assertEquals(HttpStatusCode.Conflict, early.status)
        assertEquals("1", early.body<ApiError>().details["missing"])

        val corrupted = client.putPart(pub, id, 1, part(1), sha = "0".repeat(64))
        assertEquals(ErrorCode.HASH_MISMATCH, corrupted.body<ApiError>().code)
        assertEquals(HttpStatusCode.BadRequest, client.putPart(pub, id, 1, part(1).copyOf(10)).status) // tamanho errado
        assertEquals(HttpStatusCode.BadRequest, client.putPart(pub, id, 3, part(2)).status) // fora do intervalo
        assertEquals(HttpStatusCode.BadRequest, client.put("/uploads/$id/parts/1") { auth(pub); setBody(part(1)) }.status) // sem hash

        assertEquals(HttpStatusCode.NoContent, client.putPart(pub, id, 1).status)
        assertEquals(HttpStatusCode.NoContent, client.putPart(pub, id, 1).status) // reenvio idempotente

        val done = client.post("/uploads/$id/complete") { auth(pub) }
        assertEquals(HttpStatusCode.OK, done.status)
        assertEquals(UploadStatus.COMPLETED, done.body<UploadStatusDto>().status)
        assertEquals(HttpStatusCode.OK, client.post("/uploads/$id/complete") { auth(pub) }.status) // idempotente

        val published = client.post("/versions/${res.versionId}/publish") { auth(pub) }.body<VersionDetailDto>()
        val fileId = published.files.single().id

        val leitor = client.login("leitor")
        val full = client.get("/files/$fileId") { auth(leitor) }
        assertEquals(HttpStatusCode.OK, full.status)
        assertContentEquals(content, full.readRawBytes())
        assertEquals(sha256Hex(content), full.headers[TransferHeaders.FILE_SHA256])
        assertTrue("filename*=UTF-8''Imagem%20A%C3%A7%C3%A3o.zip" in full.headers[HttpHeaders.ContentDisposition]!!)

        val ranged = client.get("/files/$fileId") { auth(leitor); header(HttpHeaders.Range, "bytes=1000-1999") }
        assertEquals(HttpStatusCode.PartialContent, ranged.status)
        assertContentEquals(content.copyOfRange(1000, 2000), ranged.readRawBytes())
    }

    @Test
    fun `final hash mismatch discards session and restart reopens it`() = env.test { client ->
        env.createUser("pub", Role.PUBLISHER)
        val pub = client.login("pub")
        val id = client.newVersion(pub, declaredSha = "c".repeat(64)).uploads.single().uploadId!!
        (0..2).forEach { client.putPart(pub, id, it) }

        val res = client.post("/uploads/$id/complete") { auth(pub) }
        assertEquals(HttpStatusCode.UnprocessableEntity, res.status)
        assertEquals(ErrorCode.HASH_MISMATCH, res.body<ApiError>().code)
        assertEquals(UploadStatus.DISCARDED, client.get("/uploads/$id") { auth(pub) }.body<UploadStatusDto>().status)
        assertEquals(HttpStatusCode.Conflict, client.putPart(pub, id, 0).status)

        val restarted = client.post("/uploads/$id/restart") { auth(pub) }.body<UploadStatusDto>()
        assertEquals(UploadStatus.OPEN, restarted.status)
        assertTrue(restarted.receivedParts.isEmpty())
        assertEquals(HttpStatusCode.NoContent, client.putPart(pub, id, 0).status)
    }

    @Test
    fun `uploads and draft files are private to their owner`() = env.test { client ->
        env.createUser("ana", Role.PUBLISHER)
        env.createUser("bia", Role.PUBLISHER)
        val ana = client.login("ana")
        val res = client.newVersion(ana)
        val id = res.uploads.single().uploadId!!
        (0..2).forEach { client.putPart(ana, id, it) }
        client.post("/uploads/$id/complete") { auth(ana) }
        val fileId = client.get("/versions/${res.versionId}") { auth(ana) }.body<VersionDetailDto>().files.single().id

        val bia = client.login("bia")
        assertEquals(HttpStatusCode.Forbidden, client.get("/uploads/$id") { auth(bia) }.status)
        assertEquals(HttpStatusCode.Forbidden, client.putPart(bia, id, 0).status)
        assertEquals(HttpStatusCode.NotFound, client.get("/files/$fileId") { auth(bia) }.status)
        assertEquals(HttpStatusCode.OK, client.get("/files/$fileId") { auth(ana) }.status)
    }

    @Test
    fun `content disposition escapes quotes and non ascii`() {
        assertEquals(
            "attachment; filename=\"a_b_.txt\"; filename*=UTF-8''a%22b%C3%A9.txt",
            contentDisposition("a\"bé.txt"),
        )
    }
}
