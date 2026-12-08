package br.jss.filezire.server

import br.jss.filezire.server.db.Categories
import br.jss.filezire.server.db.Products
import br.jss.filezire.server.db.ReleaseNotes
import br.jss.filezire.server.db.Users
import br.jss.filezire.server.db.VersionFiles
import br.jss.filezire.server.db.Versions
import br.jss.filezire.shared.FileRole
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.VersionStatus
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import br.jss.filezire.shared.dto.LoginRequest
import br.jss.filezire.shared.dto.TokenPair
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.sql.insertAndGetId
import java.nio.file.Files
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals

class MutableClock(var now: Instant = Instant.parse("2026-12-08T12:00:00Z")) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?): Clock = this
    override fun instant(): Instant = now
    fun advance(d: Duration) { now = now.plus(d) }
}

/** Ambiente de teste: banco novo, relógio controlável, bcrypt rápido. */
class TestEnv {
    val clock = MutableClock()
    val config = Config(
        port = 0,
        dbUrl = "", dbUser = "", dbPassword = "",
        storageDir = Files.createTempDirectory("filezire-test"),
        jwtSecret = "test-secret-with-at-least-32-bytes!!",
        adminLogin = "admin",
        adminPassword = null,
        partSize = 1024, // partes pequenas: testes exercitam vários pedaços com arquivos pequenos
        minFreeBytes = 0,
        tls = null,
    )
    val services = Services(config, TestDb.fresh(), clock, bcryptCost = 4)

    fun createUser(login: String, role: Role, password: String = DEFAULT_PASSWORD, mustChange: Boolean = false, active: Boolean = true): UUID =
        services.db.tx {
            Users.insertAndGetId {
                it[Users.login] = login
                it[displayName] = login.replaceFirstChar(Char::uppercase)
                it[passwordHash] = services.hasher.hash(password)
                it[Users.role] = role
                it[Users.active] = active
                it[mustChangePassword] = mustChange
                it[failedAttempts] = 0
                it[createdAt] = OffsetDateTime.now(clock)
            }.value
        }

    fun categoryId(slug: String): UUID = services.db.tx {
        Categories.selectAll().where { Categories.slug eq slug }.single()[Categories.id].value
    }

    fun createProduct(name: String, categorySlug: String = "sistema-operacional"): UUID = services.db.tx {
        Products.insertAndGetId {
            it[categoryId] = Categories.selectAll().where { Categories.slug eq categorySlug }.single()[Categories.id]
            it[Products.name] = name
            it[description] = ""
            it[active] = true
        }.value
    }

    /** Cria versão direto no banco (atalho para testes de leitura). */
    fun createVersion(
        productId: UUID,
        number: String,
        createdBy: UUID,
        status: VersionStatus = VersionStatus.PUBLISHED,
        publishedAt: OffsetDateTime? = OffsetDateTime.now(clock),
        files: List<Pair<String, String>> = emptyList(), // nome -> sha256
    ): UUID = services.db.tx {
        val id = Versions.insertAndGetId {
            it[Versions.productId] = productId
            it[Versions.number] = number
            it[Versions.status] = status
            it[Versions.createdBy] = createdBy
            it[createdAt] = OffsetDateTime.now(clock)
            it[lastActivityAt] = OffsetDateTime.now(clock)
            if (status != VersionStatus.DRAFT) {
                it[Versions.publishedBy] = createdBy
                it[Versions.publishedAt] = publishedAt
            }
            it[duplicateReservation] = false
        }.value
        ReleaseNotes.insert {
            it[versionId] = id; it[news] = ""; it[fixes] = ""; it[knownIssues] = ""; it[compatibility] = ""; it[freeText] = ""; it[revision] = 0
        }
        files.forEach { (name, sha) ->
            VersionFiles.insert {
                it[versionId] = id; it[sha256] = sha; it[size] = 1; it[VersionFiles.name] = name; it[role] = FileRole.MAIN
            }
        }
        id
    }

    fun test(block: suspend ApplicationTestBuilder.(HttpClient) -> Unit) = testApplication {
        application { fileZireModule(services) }
        val client = createClient { install(ContentNegotiation) { json(AppJson) } }
        block(client)
    }

    companion object {
        const val DEFAULT_PASSWORD = "senha-forte-123"
    }
}

fun HttpRequestBuilder.json(body: Any) {
    contentType(ContentType.Application.Json)
    setBody(body)
}

suspend fun HttpClient.login(login: String, password: String = TestEnv.DEFAULT_PASSWORD): TokenPair {
    val res = post("/auth/login") { json(LoginRequest(login, password)) }
    assertEquals(HttpStatusCode.OK, res.status, "login de '$login' falhou")
    return res.body()
}

fun HttpRequestBuilder.auth(tokens: TokenPair) = bearerAuth(tokens.accessToken)
