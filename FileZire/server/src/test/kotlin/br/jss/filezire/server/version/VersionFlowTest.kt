package br.jss.filezire.server.version

import br.jss.filezire.server.TestEnv
import br.jss.filezire.server.auth
import br.jss.filezire.server.auth.UserPrincipal
import br.jss.filezire.server.db.Blobs
import br.jss.filezire.server.error.ApiException
import br.jss.filezire.server.json
import br.jss.filezire.server.login
import br.jss.filezire.shared.ApiError
import br.jss.filezire.shared.ConflictType
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.VersionStatus
import br.jss.filezire.shared.dto.CreateVersionRequest
import br.jss.filezire.shared.dto.CreateVersionResponse
import br.jss.filezire.shared.dto.DiscontinueRequest
import br.jss.filezire.shared.dto.FileDescriptor
import br.jss.filezire.shared.dto.PublishRequest
import br.jss.filezire.shared.dto.ReleaseNotesDto
import br.jss.filezire.shared.dto.ReleaseNotesRevisionDto
import br.jss.filezire.shared.dto.ReservationDto
import br.jss.filezire.shared.dto.UpdateReleaseNotesRequest
import br.jss.filezire.shared.dto.VersionCheckRequest
import br.jss.filezire.shared.dto.VersionCheckResponse
import br.jss.filezire.shared.dto.VersionDetailDto
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.http.HttpStatusCode
import org.jetbrains.exposed.sql.insertIgnore
import org.jetbrains.exposed.sql.update
import br.jss.filezire.server.db.ReleaseNotes
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VersionFlowTest {

    private val env = TestEnv()
    private val shaA = "a".repeat(64)
    private val shaB = "b".repeat(64)
    private val notes = ReleaseNotesDto(news = "Suporte a NFC", fixes = "Corrige travamento na impressão")

    private fun file(name: String, sha: String, size: Long = 100) = FileDescriptor(name, sha, size)

    private fun markUploaded(vararg shas: String) = env.services.db.tx {
        shas.forEach { s -> Blobs.insertIgnore { it[sha256] = s; it[size] = 100; it[path] = "blobs/$s" } }
    }

    @Test
    fun `happy path - create, upload pending, notes required, publish`() = env.test { client ->
        env.createUser("pub", Role.PUBLISHER)
        val p = env.createProduct("SO Terminal X")
        val pub = client.login("pub")

        val created = client.post("/versions") { auth(pub); json(CreateVersionRequest(p.toString(), "2.4.0", listOf(file("imagem.zip", shaA)))) }
        assertEquals(HttpStatusCode.Created, created.status)
        val res = created.body<CreateVersionResponse>()
        assertNotNull(res.uploads.single().uploadId, "conteúdo novo precisa de upload")
        val v = res.versionId

        val early = client.post("/versions/$v/publish") { auth(pub) }
        assertEquals(HttpStatusCode.Conflict, early.status)
        assertTrue("imagem.zip" in early.body<ApiError>().message)

        markUploaded(shaA)
        val noNotes = client.post("/versions/$v/publish") { auth(pub) }
        assertEquals(HttpStatusCode.BadRequest, noNotes.status)

        assertEquals(HttpStatusCode.NoContent, client.put("/versions/$v/release-notes") { auth(pub); json(UpdateReleaseNotesRequest(notes)) }.status)
        val published = client.post("/versions/$v/publish") { auth(pub) }
        assertEquals(HttpStatusCode.OK, published.status)
        val detail = published.body<VersionDetailDto>()
        assertEquals(VersionStatus.PUBLISHED, detail.status)
        assertEquals("Pub", detail.publishedBy)
        assertEquals(notes, detail.releaseNotes)
        assertTrue(detail.pendingUploads.isEmpty())
    }

    @Test
    fun `release notes optional for manuals`() = env.test { client ->
        env.createUser("pub", Role.PUBLISHER)
        val p = env.createProduct("Manual X", "manual")
        val pub = client.login("pub")
        val v = client.post("/versions") { auth(pub); json(CreateVersionRequest(p.toString(), "1.0", listOf(file("m.pdf", shaA)))) }
            .body<CreateVersionResponse>().versionId
        markUploaded(shaA)
        assertEquals(HttpStatusCode.OK, client.post("/versions/$v/publish") { auth(pub) }.status)
    }

    @Test
    fun `duplicate number is blocked unless reservation with note`() = env.test { client ->
        val pubId = env.createUser("pub", Role.PUBLISHER)
        val p = env.createProduct("SO Terminal X")
        env.createVersion(p, "2.3.1", pubId)
        val pub = client.login("pub")
        val req = CreateVersionRequest(p.toString(), " 2.3.1 ", listOf(file("nova.zip", shaB)))

        val check = client.post("/versions/check") { auth(pub); json(VersionCheckRequest(req.productId, req.number, req.files)) }
        assertEquals(ConflictType.NUMBER, check.body<VersionCheckResponse>().conflicts.single().type)

        val blocked = client.post("/versions") { auth(pub); json(req) }
        assertEquals(HttpStatusCode.Conflict, blocked.status)
        val err = blocked.body<ApiError>()
        assertEquals(ErrorCode.DUPLICATE_CONFLICT, err.code)
        assertEquals("2.3.1", err.conflicts.single().versionNumber)

        val shortNote = client.post("/versions") { auth(pub); json(req.copy(reservation = ReservationDto("curta"))) }
        assertEquals(HttpStatusCode.BadRequest, shortNote.status)

        val note = "Mesma versão recompilada com assinatura nova do fabricante"
        val ok = client.post("/versions") { auth(pub); json(req.copy(reservation = ReservationDto(note))) }
        assertEquals(HttpStatusCode.Created, ok.status)
        val detail = client.get("/versions/${ok.body<CreateVersionResponse>().versionId}") { auth(pub) }.body<VersionDetailDto>()
        assertEquals(note, detail.reservationNote)
        assertEquals("Pub", detail.reservationBy)
    }

    @Test
    fun `identical content anywhere is a conflict and existing blob is reused`() = env.test { client ->
        val pubId = env.createUser("pub", Role.PUBLISHER)
        val other = env.createProduct("SDK Pagamentos", "sdk")
        env.createVersion(other, "4.2.0", pubId, files = listOf("sdk.zip" to shaA))
        markUploaded(shaA)
        val p = env.createProduct("SO Terminal X")
        val pub = client.login("pub")
        val req = CreateVersionRequest(p.toString(), "1.0.0", listOf(file("copia.zip", shaA), file("novo.bin", shaB)))

        val conflict = client.post("/versions") { auth(pub); json(req) }.body<ApiError>().conflicts.single()
        assertEquals(ConflictType.CONTENT, conflict.type)
        assertEquals("SDK Pagamentos", conflict.productName)
        assertEquals("sdk.zip", conflict.existingFileName)
        assertEquals("copia.zip", conflict.localFileName)

        val res = client.post("/versions") { auth(pub); json(req.copy(reservation = ReservationDto("Mesmo SDK é distribuído junto com o SO desta linha"))) }
            .body<CreateVersionResponse>()
        assertNull(res.uploads.single { it.fileName == "copia.zip" }.uploadId, "blob existente não é reenviado")
        assertNotNull(res.uploads.single { it.fileName == "novo.bin" }.uploadId)
    }

    @Test
    fun `invalid input is rejected`() = env.test { client ->
        env.createUser("pub", Role.PUBLISHER)
        val p = env.createProduct("SO Terminal X").toString()
        val pub = client.login("pub")
        val cases = listOf(
            CreateVersionRequest(p, "1.0", listOf(file("a.zip", shaA), file("b.zip", shaA))), // mesmo hash 2x
            CreateVersionRequest(p, "1.0", listOf(file("..\\evil.zip", shaA))),
            CreateVersionRequest(p, "1.0", listOf(file("a.zip", "xyz"))),
            CreateVersionRequest(p, "1.0", emptyList()),
            CreateVersionRequest(p, "", listOf(file("a.zip", shaA))),
            CreateVersionRequest(p, "1.0", listOf(file("a.zip", shaA), file("A.ZIP", shaB))),
            CreateVersionRequest(p, "Rev/B", listOf(file("a.zip", shaA))), // nome com caractere proibido em pasta
            CreateVersionRequest(p, "x".repeat(65), listOf(file("a.zip", shaA))),
        )
        cases.forEach { assertEquals(HttpStatusCode.BadRequest, client.post("/versions") { auth(pub); json(it) }.status, it.toString()) }
    }

    @Test
    fun `version name is free text, compared without case and content is still checked`() = env.test { client ->
        val pubId = env.createUser("pub", Role.PUBLISHER)
        val p = env.createProduct("Manual POS X9", "manual")
        env.createVersion(p, "Manual de instalação (Rev. B)", pubId, files = listOf("manual.pdf" to shaA))
        markUploaded(shaA)
        val pub = client.login("pub")

        // nome novo, mesmo arquivo: acusa conteúdo idêntico
        val sameFile = client.post("/versions/check") { auth(pub); json(VersionCheckRequest(p.toString(), "Guia rápido, 2026", listOf(file("guia.pdf", shaA)))) }
        assertEquals(HttpStatusCode.OK, sameFile.status)
        assertEquals(listOf(ConflictType.CONTENT), sameFile.body<VersionCheckResponse>().conflicts.map { it.type })

        // mesmo nome (outra caixa e espaços), arquivo novo: acusa o nome
        val sameName = client.post("/versions/check") { auth(pub); json(VersionCheckRequest(p.toString(), "  manual de INSTALAÇÃO  (rev. b) ", listOf(file("novo.pdf", shaB)))) }
        assertEquals(listOf(ConflictType.NUMBER), sameName.body<VersionCheckResponse>().conflicts.map { it.type })

        val ok = client.post("/versions") { auth(pub); json(CreateVersionRequest(p.toString(), "Guia rápido, 2026", listOf(file("guia.pdf", shaB)))) }
        assertEquals(HttpStatusCode.Created, ok.status)
    }

    @Test
    fun `drafts do not count as duplicates, discontinued versions do`() = env.test { client ->
        val ana = env.createUser("ana", Role.PUBLISHER)
        env.createUser("bia", Role.PUBLISHER)
        val p = env.createProduct("SO Terminal X")
        env.createVersion(p, "1.0", ana, status = VersionStatus.DRAFT, files = listOf("x.zip" to shaA))
        env.createVersion(p, "0.9", ana, status = VersionStatus.DISCONTINUED)
        val bia = client.login("bia")
        assertEquals(HttpStatusCode.Created, client.post("/versions") { auth(bia); json(CreateVersionRequest(p.toString(), "1.0", listOf(file("x.zip", shaA)))) }.status)
        assertEquals(HttpStatusCode.Conflict, client.post("/versions") { auth(bia); json(CreateVersionRequest(p.toString(), "0.9", listOf(file("y.zip", shaB)))) }.status)
    }

    @Test
    fun `concurrent publication of the same number - only one wins without reservation`() {
        val pubId = env.createUser("pub", Role.PUBLISHER)
        val p = env.createProduct("SO Terminal X")
        val user = UserPrincipal(pubId, "pub", "Pub", Role.PUBLISHER, false)
        val svc = env.services.versions
        val drafts = listOf(shaA, shaB).map { sha ->
            UUID.fromString(svc.create(user, CreateVersionRequest(p.toString(), "3.0.0", listOf(file("$sha.zip", sha)))).versionId)
                .also { svc.updateReleaseNotes(user, it, notes, null) }
        }
        markUploaded(shaA, shaB)

        val barrier = CyclicBarrier(2)
        val pool = Executors.newFixedThreadPool(2)
        val results = drafts.map { id ->
            pool.submit(Callable { barrier.await(); runCatching { svc.publish(user, id, null) } })
        }.map { it.get() }
        pool.shutdown()

        assertEquals(1, results.count { it.isSuccess })
        val failure = results.single { it.isFailure }.exceptionOrNull() as ApiException
        assertEquals(ErrorCode.DUPLICATE_CONFLICT, failure.code)

        // Com ressalva, o segundo pode publicar.
        val loser = drafts[results.indexOfFirst { it.isFailure }]
        svc.publish(user, loser, ReservationDto("Build alternativo para o lote piloto do cliente"))
    }

    @Test
    fun `permissions - reader cannot create, publisher cannot touch others drafts`() = env.test { client ->
        env.createUser("leitor", Role.READER)
        env.createUser("ana", Role.PUBLISHER)
        env.createUser("bia", Role.PUBLISHER)
        val p = env.createProduct("SO Terminal X").toString()
        val req = CreateVersionRequest(p, "1.0", listOf(file("a.zip", shaA)))

        assertEquals(HttpStatusCode.Forbidden, client.post("/versions") { auth(client.login("leitor")); json(req) }.status)
        val v = client.post("/versions") { auth(client.login("ana")); json(req) }.body<CreateVersionResponse>().versionId
        val bia = client.login("bia")
        assertEquals(HttpStatusCode.NotFound, client.get("/versions/$v") { auth(bia) }.status)
        assertEquals(HttpStatusCode.Forbidden, client.post("/versions/$v/publish") { auth(bia) }.status)
        assertEquals(HttpStatusCode.Forbidden, client.put("/versions/$v/release-notes") { auth(bia); json(UpdateReleaseNotesRequest(notes)) }.status)
        assertEquals(HttpStatusCode.Forbidden, client.delete("/versions/$v") { auth(bia) }.status)
    }

    @Test
    fun `published release notes - only admin corrects, with reason and history`() = env.test { client ->
        val pubId = env.createUser("pub", Role.PUBLISHER)
        env.createUser("admin", Role.ADMIN)
        val v = env.createVersion(env.createProduct("SO Terminal X"), "1.0", pubId)
        env.services.db.tx {
            ReleaseNotes.update({ ReleaseNotes.versionId eq v }) { it[ReleaseNotes.news] = "Texto com erro de digitaçao" }
        }
        val fixed = notes.copy(news = "Texto com erro de digitação corrigido")

        assertEquals(HttpStatusCode.Forbidden, client.put("/versions/$v/release-notes") { auth(client.login("pub")); json(UpdateReleaseNotesRequest(fixed, "motivo qualquer")) }.status)
        val admin = client.login("admin")
        assertEquals(HttpStatusCode.BadRequest, client.put("/versions/$v/release-notes") { auth(admin); json(UpdateReleaseNotesRequest(fixed)) }.status)
        assertEquals(HttpStatusCode.NoContent, client.put("/versions/$v/release-notes") { auth(admin); json(UpdateReleaseNotesRequest(fixed, "Correção ortográfica")) }.status)

        val detail = client.get("/versions/$v") { auth(admin) }.body<VersionDetailDto>()
        assertEquals(fixed, detail.releaseNotes)
        assertEquals(1, detail.releaseNotesRevision)
        val history = client.get("/versions/$v/release-notes/revisions") { auth(admin) }.body<List<ReleaseNotesRevisionDto>>()
        assertEquals("Texto com erro de digitaçao", history.single().previous.news)
        assertEquals("Correção ortográfica", history.single().reason)
    }

    @Test
    fun `admin discontinues published version and listeners are notified`() = env.test { client ->
        val pubId = env.createUser("pub", Role.PUBLISHER)
        env.createUser("admin", Role.ADMIN)
        val v = env.createVersion(env.createProduct("SO Terminal X"), "1.0", pubId)
        val events = mutableListOf<VersionEvent>()
        env.services.versions.addListener(object : VersionListener {
            override fun afterCommit(event: VersionEvent) { events += event }
        })

        assertEquals(HttpStatusCode.Forbidden, client.post("/versions/$v/discontinue") { auth(client.login("pub")); json(DiscontinueRequest("bug crítico")) }.status)
        val admin = client.login("admin")
        assertEquals(HttpStatusCode.BadRequest, client.post("/versions/$v/discontinue") { auth(admin); json(DiscontinueRequest("x")) }.status)
        val res = client.post("/versions/$v/discontinue") { auth(admin); json(DiscontinueRequest("Bug crítico na comunicação")) }
        assertEquals(VersionStatus.DISCONTINUED, res.body<VersionDetailDto>().status)
        assertEquals("Bug crítico na comunicação", events.single().reason)
        assertEquals(HttpStatusCode.Conflict, client.post("/versions/$v/discontinue") { auth(admin); json(DiscontinueRequest("de novo")) }.status)
    }

    @Test
    fun `author deletes own draft`() = env.test { client ->
        env.createUser("pub", Role.PUBLISHER)
        val pub = client.login("pub")
        val v = client.post("/versions") { auth(pub); json(CreateVersionRequest(env.createProduct("X").toString(), "1.0", listOf(file("a.zip", shaA)))) }
            .body<CreateVersionResponse>().versionId
        assertEquals(HttpStatusCode.NoContent, client.delete("/versions/$v") { auth(pub) }.status)
        assertEquals(HttpStatusCode.NotFound, client.get("/versions/$v") { auth(pub) }.status)
    }

    @Test
    fun `publish with late conflict accepts reservation in request`() = env.test { client ->
        val pubId = env.createUser("pub", Role.PUBLISHER)
        val p = env.createProduct("SO Terminal X")
        val pub = client.login("pub")
        val v = client.post("/versions") { auth(pub); json(CreateVersionRequest(p.toString(), "5.0", listOf(file("a.zip", shaA)))) }
            .body<CreateVersionResponse>().versionId
        client.put("/versions/$v/release-notes") { auth(pub); json(UpdateReleaseNotesRequest(notes)) }
        markUploaded(shaA)
        env.createVersion(p, "5.0", pubId) // alguém publicou 5.0 no meio do caminho

        val late = client.post("/versions/$v/publish") { auth(pub) }
        assertEquals(ErrorCode.DUPLICATE_CONFLICT, late.body<ApiError>().code)
        val ok = client.post("/versions/$v/publish") { auth(pub); json(PublishRequest(ReservationDto("Republicação com instalador corrigido"))) }
        assertEquals(HttpStatusCode.OK, ok.status)
        assertTrue(ok.body<VersionDetailDto>().reservationNote!!.startsWith("Republicação"))
    }
}
