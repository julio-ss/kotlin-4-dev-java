package br.jss.filezire.server.upload

import br.jss.filezire.server.auth.UserPrincipal
import br.jss.filezire.server.auth.authorized
import br.jss.filezire.server.auth.toUuidOrNotFound
import br.jss.filezire.server.auth.user
import br.jss.filezire.server.db.Blobs
import br.jss.filezire.server.db.Db
import br.jss.filezire.server.db.VersionFiles
import br.jss.filezire.server.db.Versions
import br.jss.filezire.server.error.ApiException
import br.jss.filezire.server.io
import br.jss.filezire.server.storage.BlobStorage
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.VersionStatus
import br.jss.filezire.shared.dto.TransferHeaders
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.http.content.LocalPathContent
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.utils.io.jvm.javaio.toInputStream
import org.jetbrains.exposed.sql.selectAll
import java.net.URLEncoder
import java.nio.file.Files
import java.util.UUID

fun Route.uploadRoutes(uploads: UploadService) {
    authorized(Role.PUBLISHER, Role.ADMIN) {
        get("/uploads/{id}") {
            call.respond(io { uploads.status(call.user, call.parameters["id"].toUuidOrNotFound("Envio")) })
        }
        put("/uploads/{id}/parts/{n}") {
            val id = call.parameters["id"].toUuidOrNotFound("Envio")
            val n = call.parameters["n"]?.toIntOrNull() ?: throw ApiException.validation("Número da parte inválido")
            val sha = call.request.headers[TransferHeaders.PART_SHA256]
            val stream = call.receiveChannel().toInputStream()
            io { stream.use { uploads.putPart(call.user, id, n, sha, it) } }
            call.respond(HttpStatusCode.NoContent)
        }
        post("/uploads/{id}/complete") {
            call.respond(io { uploads.complete(call.user, call.parameters["id"].toUuidOrNotFound("Envio")) })
        }
        post("/uploads/{id}/restart") {
            call.respond(io { uploads.restart(call.user, call.parameters["id"].toUuidOrNotFound("Envio")) })
        }
    }
}

/** Download com suporte a Range (plugin PartialContent) e hash no cabeçalho para verificação no cliente. */
fun Route.downloadRoutes(db: Db, storage: BlobStorage) {
    authorized {
        get("/files/{id}") {
            val id = call.parameters["id"].toUuidOrNotFound("Arquivo")
            val (name, sha) = io { downloadable(db, call.user, id) }
            val path = storage.open(sha)
            if (!Files.isRegularFile(path)) throw ApiException.notFound("Conteúdo do arquivo")
            call.response.header(HttpHeaders.ContentDisposition, contentDisposition(name))
            call.response.header(TransferHeaders.FILE_SHA256, sha)
            call.respond(LocalPathContent(path))
        }
    }
}

private fun downloadable(db: Db, user: UserPrincipal, fileId: UUID): Pair<String, String> = db.tx {
    val row = (VersionFiles innerJoin Versions).selectAll().where { VersionFiles.id eq fileId }.singleOrNull()
        ?: throw ApiException.notFound("Arquivo")
    val draft = row[Versions.status] == VersionStatus.DRAFT
    if (draft && user.role != Role.ADMIN && row[Versions.createdBy].value != user.id) throw ApiException.notFound("Arquivo")
    val sha = row[VersionFiles.sha256]
    if (Blobs.selectAll().where { Blobs.sha256 eq sha }.empty()) throw ApiException.invalidState("O conteúdo deste arquivo ainda não foi enviado")
    row[VersionFiles.name] to sha
}

/** Nome ASCII de reserva + nome UTF-8 (RFC 6266/5987) para acentos. */
fun contentDisposition(name: String): String {
    val ascii = name.map { if (it.code in 0x20..0x7e && it != '"' && it != '\\') it else '_' }.joinToString("")
    val encoded = URLEncoder.encode(name, Charsets.UTF_8).replace("+", "%20")
    return "attachment; filename=\"$ascii\"; filename*=UTF-8''$encoded"
}
