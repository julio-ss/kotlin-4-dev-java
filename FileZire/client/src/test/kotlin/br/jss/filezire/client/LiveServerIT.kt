package br.jss.filezire.client

import br.jss.filezire.client.api.ApiClient
import br.jss.filezire.client.api.ApiFailure
import br.jss.filezire.client.api.InMemoryTokenStore
import br.jss.filezire.client.transfer.DownloadEngine
import br.jss.filezire.client.transfer.FileHasher
import br.jss.filezire.client.transfer.ProgressSink
import br.jss.filezire.client.transfer.TransferItem
import br.jss.filezire.client.transfer.TransferKind
import br.jss.filezire.client.transfer.UploadEngine
import br.jss.filezire.shared.ConflictType
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.VersionStatus
import br.jss.filezire.shared.dto.CreateUserRequest
import br.jss.filezire.shared.dto.CreateVersionRequest
import br.jss.filezire.shared.dto.FileDescriptor
import br.jss.filezire.shared.dto.ReleaseNotesDto
import br.jss.filezire.shared.dto.ReservationDto
import br.jss.filezire.shared.dto.SaveProductRequest
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Teste de ponta a ponta contra um servidor de verdade. Só roda com FILEZIRE_IT_URL definido, ex.:
 *   FILEZIRE_PORT=18080 ./gradlew :server:runDev   (outro terminal)
 *   FILEZIRE_IT_URL=http://localhost:18080 ./gradlew :client:test --tests '*LiveServerIT*'
 */
class LiveServerIT {
    private val url: String? = System.getenv("FILEZIRE_IT_URL")
    private val sink = ProgressSink { _, _ -> }

    @Test
    fun `full publish and download flow`() = runBlocking {
        assumeTrue(url != null, "FILEZIRE_IT_URL não definido")
        val suffix = System.currentTimeMillis().toString(36)
        val admin = ApiClient(url!!, InMemoryTokenStore(), CIO.create())
        // Mesma regra do UiTourIT: FILEZIRE_IT_ADMIN_PASSWORD é a senha final do admin; num banco novo,
        // o 1º acesso troca a senha inicial do servidor de dev por ela.
        val password = System.getenv("FILEZIRE_IT_ADMIN_PASSWORD") ?: "admin-dev-123-it"
        if (runCatching { admin.login("admin", password) }.isFailure) {
            admin.login("admin", "admin-dev-123")
            admin.changePassword("admin-dev-123", password)
        }

        // publicador novo: senha temporária + troca obrigatória
        admin.createUser(CreateUserRequest("pub$suffix", "Publicador $suffix", Role.PUBLISHER, "temporaria-123"))
        val pub = ApiClient(url, InMemoryTokenStore(), CIO.create())
        pub.login("pub$suffix", "temporaria-123")
        assertTrue(pub.currentUser!!.mustChangePassword)
        pub.changePassword("temporaria-123", "definitiva-456")

        val so = admin.categories().first { it.releaseNotesRequired }
        admin.setSubscriptions(listOf(so.id))
        val unreadBefore = admin.unreadCount()
        val product = admin.createProduct(SaveProductRequest(so.id, "Terminal IT $suffix"))

        // arquivo de ~3,5 partes (tamanho de parte do servidor dev)
        val content = Random.nextBytes(9 * 1024 * 1024 + 12345)
        val file = Files.createTempFile("fz-it", ".img").also { Files.write(it, content) }
        val sha = FileHasher.sha256(file)
        val desc = FileDescriptor("terminal-$suffix.img", sha, content.size.toLong())

        assertTrue(pub.check(product.id, "2.4.0", listOf(desc)).conflicts.isEmpty())
        val created = pub.createVersion(CreateVersionRequest(product.id, "2.4.0", listOf(desc), releaseType = br.jss.filezire.shared.ReleaseType.PRODUCTION))
        val ticket = created.uploads.single()
        pub.saveReleaseNotes(created.versionId, ReleaseNotesDto(news = "- Suporte a NFC"))
        val item = TransferItem("t", TransferKind.UPLOAD, "IT", desc.name, file.toString(), desc.size, sha, uploadId = ticket.uploadId,
            lastModified = Files.getLastModifiedTime(file).toMillis())
        UploadEngine(pub).upload(item, sink)
        assertEquals(VersionStatus.PUBLISHED, pub.publish(created.versionId).status)
        assertEquals(unreadBefore + 1, admin.unreadCount(), "assinante da categoria recebe aviso")

        // mesmo número e mesmo conteúdo em outro rascunho: bloqueado sem ressalva
        val dup = assertFailsWith<ApiFailure> { pub.createVersion(CreateVersionRequest(product.id, "2.4.0", listOf(desc), releaseType = br.jss.filezire.shared.ReleaseType.PRODUCTION)) }
        assertEquals(ErrorCode.DUPLICATE_CONFLICT, dup.code)
        assertEquals(setOf(ConflictType.NUMBER, ConflictType.CONTENT), dup.error!!.conflicts.map { it.type }.toSet())
        // com ressalva: aceito, e o conteúdo já existente não é reenviado
        val again = pub.createVersion(CreateVersionRequest(product.id, "2.4.1", listOf(desc), ReservationDto("Reempacotamento do mesmo build para o lote B"), releaseType = br.jss.filezire.shared.ReleaseType.PRODUCTION))
        assertEquals(null, again.uploads.single().uploadId)
        pub.deleteDraft(again.versionId)

        // busca sem acento encontra o release notes; download confere o hash
        assertTrue(admin.search("nfc").any { it.versionId == created.versionId })
        val f = admin.version(created.versionId).files.single()
        val target = Files.createTempDirectory("fz-it-dl").resolve(f.name)
        DownloadEngine(admin).download(TransferItem("d", TransferKind.DOWNLOAD, "IT", f.name, target.toString(), f.size, f.sha256, fileId = f.id), sink)
        assertContentEquals(content, Files.readAllBytes(target))

        admin.discontinue(created.versionId, "Falha crítica no boot")
        assertEquals(VersionStatus.DISCONTINUED, admin.version(created.versionId).status)
        admin.close(); pub.close()
    }
}
