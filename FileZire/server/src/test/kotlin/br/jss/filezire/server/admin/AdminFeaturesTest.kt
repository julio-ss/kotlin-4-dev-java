package br.jss.filezire.server.admin

import br.jss.filezire.server.TestEnv
import br.jss.filezire.server.auth
import br.jss.filezire.server.auth.UserPrincipal
import br.jss.filezire.server.db.Blobs
import br.jss.filezire.server.db.ReleaseNotes
import br.jss.filezire.server.db.UploadSessions
import br.jss.filezire.server.db.Versions
import br.jss.filezire.server.login
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.UploadStatus
import br.jss.filezire.shared.VersionStatus
import br.jss.filezire.shared.dto.AuditEntryDto
import br.jss.filezire.shared.dto.CreateVersionRequest
import br.jss.filezire.shared.dto.FileDescriptor
import br.jss.filezire.shared.dto.SearchResultDto
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.nio.file.Files
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdminFeaturesTest {

    private val env = TestEnv()

    @Test
    fun `search ignores accents, matches stems, product names and skips drafts`() = env.test { client ->
        val pub = env.createUser("pub", Role.PUBLISHER)
        val so = env.createProduct("SO Terminal Ação")
        val published = env.createVersion(so, "2.4.0", pub)
        val draft = env.createVersion(so, "2.5.0", pub, status = VersionStatus.DRAFT)
        env.services.db.tx {
            ReleaseNotes.update({ ReleaseNotes.versionId eq published }) { it[fixes] = "Corrigidas falhas na impressão de comprovantes" }
            ReleaseNotes.update({ ReleaseNotes.versionId eq draft }) { it[fixes] = "Impressão mais rápida" }
        }
        val t = client.login("pub")

        val byNotes = client.get("/search?q=impressao") { auth(t) }.body<List<SearchResultDto>>()
        assertEquals(listOf("2.4.0"), byNotes.map { it.versionNumber })
        assertTrue("«impressão»" in byNotes.single().snippet, byNotes.single().snippet)

        assertEquals(1, client.get("/search?q=falha corrigida") { auth(t) }.body<List<SearchResultDto>>().size)
        // nome do produto sem acento encontra "SO Terminal Ação" (rascunho 2.5.0 não aparece)
        assertEquals(listOf("2.4.0"), client.get("/search?q=terminal acao") { auth(t) }.body<List<SearchResultDto>>().map { it.versionNumber })
        assertEquals(1, client.get("/search?q=2.4") { auth(t) }.body<List<SearchResultDto>>().size)
        assertEquals(HttpStatusCode.BadRequest, client.get("/search?q=a") { auth(t) }.status)
        assertTrue(client.get("/search?q=100%25") { auth(t) }.body<List<SearchResultDto>>().isEmpty())
    }

    @Test
    fun `audit is admin only and lists recent actions`() = env.test { client ->
        env.createUser("admin", Role.ADMIN)
        env.createUser("pub", Role.PUBLISHER)
        val admin = client.login("admin")
        assertEquals(HttpStatusCode.Forbidden, client.get("/admin/audit") { auth(client.login("pub")) }.status)
        val entries = client.get("/admin/audit?limit=10") { auth(admin) }.body<List<AuditEntryDto>>()
        assertTrue(entries.any { it.action == "LOGIN_SUCCESS" && it.user == "Admin" })
        val older = client.get("/admin/audit?before=${entries.first().id}") { auth(admin) }.body<List<AuditEntryDto>>()
        assertTrue(older.all { it.id < entries.first().id })
    }

    @Test
    fun `cleanup removes idle drafts, expired sessions and old orphan blobs only`() {
        val pubId = env.createUser("pub", Role.PUBLISHER)
        val user = UserPrincipal(pubId, "pub", "Pub", Role.PUBLISHER, false)
        val p = env.createProduct("X", "manual")
        val svc = env.services.versions
        val shaKept = "a".repeat(64)
        val shaOrphan = "b".repeat(64)
        val shaYoung = "c".repeat(64)

        val idle = UUID.fromString(svc.create(user, CreateVersionRequest(p.toString(), "1.0", listOf(FileDescriptor("a", "d".repeat(64), 1)), releaseType = br.jss.filezire.shared.ReleaseType.PRODUCTION)).versionId)
        val active = UUID.fromString(svc.create(user, CreateVersionRequest(p.toString(), "2.0", listOf(FileDescriptor("b", "e".repeat(64), 1)), releaseType = br.jss.filezire.shared.ReleaseType.PRODUCTION)).versionId)
        env.createVersion(p, "0.9", pubId, files = listOf("kept" to shaKept))

        val storage = env.services.storage
        val old = OffsetDateTime.now(env.clock).minusDays(2)
        env.services.db.tx {
            for (sha in listOf(shaKept, shaOrphan)) Blobs.insert { it[sha256] = sha; it[size] = 1; it[path] = "x"; it[createdAt] = old }
            Versions.update({ Versions.id eq idle }) { it[lastActivityAt] = OffsetDateTime.now(env.clock).minusDays(8) }
        }
        for (sha in listOf(shaKept, shaOrphan, shaYoung)) {
            Files.createDirectories(storage.open(sha).parent)
            Files.write(storage.open(sha), byteArrayOf(1))
        }
        env.clock.advance(Duration.ofDays(8)) // os dois rascunhos ficam ociosos (> 7 dias)
        env.services.db.tx { // blob recém-criado e sem referência: ainda dentro do prazo de 24 h
            Blobs.insert { it[sha256] = shaYoung; it[size] = 1; it[path] = "x"; it[createdAt] = OffsetDateTime.now(env.clock) }
        }

        val result = env.services.cleanup.run()
        assertEquals(CleanupService.Result(draftsDeleted = 2, sessionsExpired = 0, blobsDeleted = 1), result)
        assertFalse(storage.exists(shaOrphan))
        assertTrue(storage.exists(shaKept))
        assertTrue(storage.exists(shaYoung))
        env.services.db.tx {
            assertTrue(Versions.selectAll().where { Versions.id eq idle }.empty())
        }
    }

    @Test
    fun `cleanup expires open sessions of recent drafts`() {
        val pubId = env.createUser("pub", Role.PUBLISHER)
        val user = UserPrincipal(pubId, "pub", "Pub", Role.PUBLISHER, false)
        val p = env.createProduct("X", "manual")
        env.services.versions.create(user, CreateVersionRequest(p.toString(), "1.0", listOf(FileDescriptor("a", "d".repeat(64), 1)), releaseType = br.jss.filezire.shared.ReleaseType.PRODUCTION))
        env.services.db.tx {
            UploadSessions.update { it[expiresAt] = OffsetDateTime.now(env.clock).minusMinutes(1) }
        }
        assertEquals(CleanupService.Result(0, 1, 0), env.services.cleanup.run())
        env.services.db.tx {
            assertEquals(UploadStatus.DISCARDED, UploadSessions.selectAll().single()[UploadSessions.status])
        }
    }
}
