package br.jss.filezire.client

import br.jss.filezire.client.api.ApiClient
import br.jss.filezire.client.api.ClientJson
import br.jss.filezire.client.api.InMemoryTokenStore
import br.jss.filezire.client.transfer.FileHasher
import br.jss.filezire.shared.ApiError
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.UploadStatus
import br.jss.filezire.shared.dto.RefreshRequest
import br.jss.filezire.shared.dto.TokenPair
import br.jss.filezire.shared.dto.TransferHeaders
import br.jss.filezire.shared.dto.UploadStatusDto
import br.jss.filezire.shared.dto.UserDto
import br.jss.filezire.shared.dto.partCount
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** API falsa em memória para testar o cliente sem rede, com falhas injetáveis. */
class FakeServer(val partSize: Long = 1024) {
    class Upload(val id: String, val sha256: String, val size: Long) {
        val parts = ConcurrentHashMap<Int, ByteArray>()
        var status = UploadStatus.OPEN
        var completes = 0
    }

    val uploads = ConcurrentHashMap<String, Upload>()
    val files = ConcurrentHashMap<String, ByteArray>()
    val requests = CopyOnWriteArrayList<String>()

    /** Falhas a injetar: chave "METODO caminho" -> lista de ações (consumidas na ordem). */
    val failures = ConcurrentHashMap<String, MutableList<String>>()

    /** Se true, o complete sempre responde hash divergente. */
    var corruptOnComplete = false
    var accessToken = "access-1"
    var refreshToken = "refresh-1"
    var refreshAllowed = true

    fun fail(key: String, vararg actions: String) {
        failures.getOrPut(key) { CopyOnWriteArrayList() }.addAll(actions)
    }

    fun newUpload(id: String, content: ByteArray) = Upload(id, FileHasher.sha256(content), content.size.toLong()).also { uploads[id] = it }

    fun assembled(id: String): ByteArray {
        val u = uploads.getValue(id)
        return (0 until partCount(u.size, partSize)).flatMap { u.parts.getValue(it).toList() }.toByteArray()
    }

    val engine = MockEngine { req -> handle(req) }

    fun client(): ApiClient = ApiClient("http://fake", InMemoryTokenStore(), engine)

    fun session(user: UserDto = UserDto("u1", "pub", "Pub", Role.PUBLISHER, true, false)) =
        TokenPair(accessToken, refreshToken, 900, user)

    private suspend fun MockRequestHandleScope.handle(req: HttpRequestData): HttpResponseData {
        val path = req.url.encodedPath
        val key = "${req.method.value} $path"
        requests += key
        failures.entries.firstOrNull { (k, v) -> key.startsWith(k) && v.isNotEmpty() }?.let { (_, v) ->
            when (v.removeAt(0)) {
                "io" -> throw IOException("conexão caiu")
                "500" -> return error(HttpStatusCode.InternalServerError, ErrorCode.INTERNAL)
                "401" -> return error(HttpStatusCode.Unauthorized, ErrorCode.UNAUTHORIZED)
            }
        }
        if (path == "/auth/refresh") {
            val body = ClientJson.decodeFromString(RefreshRequest.serializer(), (req.body as TextContent).text)
            if (!refreshAllowed || body.refreshToken != refreshToken) return error(HttpStatusCode.Unauthorized, ErrorCode.UNAUTHORIZED)
            accessToken = "access-" + (accessToken.substringAfter('-').toInt() + 1)
            refreshToken = "refresh-" + (refreshToken.substringAfter('-').toInt() + 1)
            return json(ClientJson.encodeToString(TokenPair.serializer(), session()))
        }
        if (req.headers[HttpHeaders.Authorization] != "Bearer $accessToken") return error(HttpStatusCode.Unauthorized, ErrorCode.UNAUTHORIZED)

        val seg = path.trim('/').split('/')
        return when {
            seg[0] == "uploads" && req.method == HttpMethod.Get -> status(uploads.getValue(seg[1]))
            seg[0] == "uploads" && seg.getOrNull(2) == "parts" -> {
                val u = uploads.getValue(seg[1])
                val bytes = req.body.toByteArray()
                if (FileHasher.sha256(bytes) != req.headers[TransferHeaders.PART_SHA256]) return error(HttpStatusCode.BadRequest, ErrorCode.HASH_MISMATCH)
                u.parts[seg[3].toInt()] = bytes
                respond("", HttpStatusCode.NoContent)
            }
            seg[0] == "uploads" && seg.getOrNull(2) == "complete" -> {
                val u = uploads.getValue(seg[1])
                u.completes++
                val count = partCount(u.size, partSize)
                if (u.parts.size < count) return error(HttpStatusCode.Conflict, ErrorCode.INVALID_STATE)
                if (corruptOnComplete || FileHasher.sha256(assembled(u.id)) != u.sha256) {
                    u.status = UploadStatus.DISCARDED
                    u.parts.clear()
                    return error(HttpStatusCode.UnprocessableEntity, ErrorCode.HASH_MISMATCH)
                }
                u.status = UploadStatus.COMPLETED
                status(u)
            }
            seg[0] == "uploads" && seg.getOrNull(2) == "restart" -> {
                val u = uploads.getValue(seg[1])
                u.parts.clear(); u.status = UploadStatus.OPEN
                status(u)
            }
            seg[0] == "files" -> {
                val content = files.getValue(seg[1])
                val range = req.headers[HttpHeaders.Range]
                val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toLong() ?: 0
                val slice = content.copyOfRange(start.toInt(), content.size)
                respond(
                    slice, if (range != null) HttpStatusCode.PartialContent else HttpStatusCode.OK,
                    headersOf(TransferHeaders.FILE_SHA256, FileHasher.sha256(content)),
                )
            }
            path == "/notifications/unread-count" -> json("""{"unread":3}""")
            else -> error(HttpStatusCode.NotFound, ErrorCode.NOT_FOUND)
        }
    }

    private fun MockRequestHandleScope.status(u: Upload) = json(
        ClientJson.encodeToString(
            UploadStatusDto.serializer(),
            UploadStatusDto(u.id, "f", u.sha256, u.size, partSize, partCount(u.size, partSize), u.parts.keys.sorted(), u.status),
        )
    )

    private fun MockRequestHandleScope.json(text: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(text, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun MockRequestHandleScope.error(status: HttpStatusCode, code: ErrorCode) =
        json(ClientJson.encodeToString(ApiError.serializer(), ApiError(code, "erro $code")), status)
}
