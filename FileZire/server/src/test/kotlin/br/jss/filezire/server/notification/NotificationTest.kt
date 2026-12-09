package br.jss.filezire.server.notification

import br.jss.filezire.server.AppJson
import br.jss.filezire.server.TestEnv
import br.jss.filezire.server.auth
import br.jss.filezire.server.db.Blobs
import br.jss.filezire.server.json
import br.jss.filezire.server.login
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.dto.CreateUserRequest
import br.jss.filezire.shared.dto.CreateVersionRequest
import br.jss.filezire.shared.dto.CreateVersionResponse
import br.jss.filezire.shared.dto.DiscontinueRequest
import br.jss.filezire.shared.dto.FileDescriptor
import br.jss.filezire.shared.dto.NotificationDto
import br.jss.filezire.shared.dto.NotificationKind
import br.jss.filezire.shared.dto.ServerEvent
import br.jss.filezire.shared.dto.SubscriptionsDto
import br.jss.filezire.shared.dto.UnreadCountDto
import br.jss.filezire.shared.dto.UserDto
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.withTimeout
import org.jetbrains.exposed.sql.insertIgnore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotificationTest {

    private val env = TestEnv()

    private fun markUploaded(sha: String) = env.services.db.tx {
        Blobs.insertIgnore { it[sha256] = sha; it[size] = 1; it[path] = "x" }
    }

    @Test
    fun `subscribers of the category are notified, others and the actor are not`() = env.test { client ->
        env.createUser("pub", Role.PUBLISHER)
        env.createUser("ana", Role.READER)
        env.createUser("bia", Role.READER)
        val p = env.createProduct("Manual X", "manual")
        val manual = env.categoryId("manual").toString()
        val sdk = env.categoryId("sdk").toString()
        val pub = client.login("pub")
        val ana = client.login("ana")
        val bia = client.login("bia")

        client.put("/subscriptions") { auth(ana); json(SubscriptionsDto(listOf(manual))) }
        client.put("/subscriptions") { auth(bia); json(SubscriptionsDto(listOf(sdk))) }
        client.put("/subscriptions") { auth(pub); json(SubscriptionsDto(listOf(manual))) }
        assertEquals(listOf(manual), client.get("/subscriptions") { auth(ana) }.body<SubscriptionsDto>().categoryIds)

        val v = client.post("/versions") { auth(pub); json(CreateVersionRequest(p.toString(), "1.0", listOf(FileDescriptor("m.pdf", "a".repeat(64), 1)), releaseType = br.jss.filezire.shared.ReleaseType.PRODUCTION)) }
            .body<CreateVersionResponse>().versionId
        markUploaded("a".repeat(64))
        client.post("/versions/$v/publish") { auth(pub) }

        val anaList = client.get("/notifications?unread=true") { auth(ana) }.body<List<NotificationDto>>()
        val n = anaList.single()
        assertEquals(NotificationKind.PUBLISHED, n.kind)
        assertEquals("Manual X", n.productName)
        assertEquals("Pub", n.actor)
        assertTrue(client.get("/notifications") { auth(bia) }.body<List<NotificationDto>>().isEmpty())
        assertTrue(client.get("/notifications") { auth(pub) }.body<List<NotificationDto>>().isEmpty(), "quem publicou não é notificado")

        assertEquals(1, client.get("/notifications/unread-count") { auth(ana) }.body<UnreadCountDto>().unread)
        assertEquals(HttpStatusCode.NoContent, client.post("/notifications/${n.id}/read") { auth(ana) }.status)
        assertEquals(0, client.get("/notifications/unread-count") { auth(ana) }.body<UnreadCountDto>().unread)
        assertEquals(HttpStatusCode.NotFound, client.post("/notifications/${n.id}/read") { auth(bia) }.status)
    }

    @Test
    fun `websocket delivers publication and discontinuation in real time`() = env.test { client ->
        env.createUser("admin", Role.ADMIN)
        env.createUser("ana", Role.READER)
        val p = env.createProduct("SO Terminal X", "manual")
        val admin = client.login("admin")
        val ana = client.login("ana")
        client.put("/subscriptions") { auth(ana); json(SubscriptionsDto(listOf(env.categoryId("manual").toString()))) }

        val ws = createClient {
            install(ContentNegotiation) { json(AppJson) }
            install(WebSockets)
        }
        ws.webSocket("/events", request = { bearerAuth(ana.accessToken) }) {
            suspend fun next(): ServerEvent = withTimeout(10_000) {
                AppJson.decodeFromString(ServerEvent.serializer(), (incoming.receive() as Frame.Text).readText())
            }
            val initial = next()
            assertNull(initial.notification)
            assertEquals(0, initial.unread)

            val v = client.post("/versions") { auth(admin); json(CreateVersionRequest(p.toString(), "2.0", listOf(FileDescriptor("a.zip", "b".repeat(64), 1)), releaseType = br.jss.filezire.shared.ReleaseType.PRODUCTION)) }
                .body<CreateVersionResponse>().versionId
            markUploaded("b".repeat(64))
            client.post("/versions/$v/publish") { auth(admin) }

            val published = next()
            assertEquals(NotificationKind.PUBLISHED, published.notification!!.kind)
            assertEquals("2.0", published.notification!!.versionNumber)
            assertEquals(1, published.unread)

            client.post("/versions/$v/discontinue") { auth(admin); json(DiscontinueRequest("Falha grave de inicialização")) }
            val discontinued = next()
            assertEquals(NotificationKind.DISCONTINUED, discontinued.notification!!.kind)
            assertEquals("Falha grave de inicialização", discontinued.notification!!.reason)
            assertEquals(2, discontinued.unread)
        }
    }

    @Test
    fun `websocket requires authentication`() = env.test { _ ->
        val ws = createClient { install(WebSockets) }
        val res = runCatching { ws.webSocket("/events") { } }
        assertTrue(res.isFailure)
    }

    @Test
    fun `default subscriptions apply to new users`() = env.test { client ->
        env.createUser("admin", Role.ADMIN)
        val admin = client.login("admin")
        val so = env.categoryId("sistema-operacional").toString()
        assertEquals(HttpStatusCode.OK, client.put("/admin/default-subscriptions") { auth(admin); json(SubscriptionsDto(listOf(so))) }.status)

        val created = client.post("/admin/users") { auth(admin); json(CreateUserRequest("novo", "Novo", Role.READER, "temporaria-123")) }.body<UserDto>()
        val novo = client.login("novo", "temporaria-123")
        assertEquals(created.id, novo.user.id)
        // troca de senha pendente: só rotas liberadas; checamos pelo serviço
        assertEquals(listOf(so), env.services.notifications.subscriptions(java.util.UUID.fromString(created.id)))
    }
}
