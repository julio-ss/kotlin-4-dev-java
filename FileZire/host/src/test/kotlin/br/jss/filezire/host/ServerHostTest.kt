package br.jss.filezire.host

import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerHostTest {
    private val http = HttpClient.newHttpClient()

    private fun login(port: Int, login: String, password: String): Pair<Int, String> {
        val req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/auth/login"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("""{"login":"$login","password":"$password"}""")).build()
        val res = http.send(req, HttpResponse.BodyHandlers.ofString())
        return res.statusCode() to res.body()
    }

    @Test
    fun `starts, serves, reports, resets password, stops and restarts on the same data`() = runBlocking {
        val dirs = HostDirs(Files.createTempDirectory("fz-host"))
        val port = ServerSocket(0).use { it.localPort }
        val settings = HostSettings(port = port)
        val host = ServerHost(dirs)

        host.start(settings)
        assertTrue(host.state.value is ServerState.Online, host.state.value.toString())
        assertTrue(Net.healthy("http://127.0.0.1:$port"))
        val initial = assertNotNull(host.initialAdminPassword.value, "banco novo cria o admin")
        val (code, body) = login(port, "admin", initial)
        assertEquals(200, code)
        assertTrue("\"mustChangePassword\":true" in body)

        val stats = assertNotNull(host.stats(settings))
        assertEquals(1, stats.users)
        assertTrue(stats.connected.isEmpty())
        assertNotNull(stats.lastRequestAt, "o login conta como acesso")
        assertTrue(stats.freeBytes > 0)

        host.resetPassword("admin", "Nova-Senha-123")
        val (code2, body2) = login(port, "admin", "Nova-Senha-123")
        assertEquals(200, code2)
        assertTrue("\"mustChangePassword\":false" in body2, "redefinição pelo servidor não exige troca")

        host.stop()
        assertEquals(ServerState.Stopped, host.state.value)
        assertFalse(Net.healthy("http://127.0.0.1:$port"))

        // religa: mesmo banco, nenhum admin novo
        val again = ServerHost(dirs)
        again.start(settings)
        assertTrue(again.state.value is ServerState.Online)
        assertNull(again.initialAdminPassword.value)
        assertEquals(200, login(port, "admin", "Nova-Senha-123").first)
        again.stop()
    }

    @Test
    fun `busy port is explained instead of a stack trace`() = runBlocking {
        ServerSocket(0).use { taken ->
            val host = ServerHost(HostDirs(Files.createTempDirectory("fz-host-busy")))
            host.start(HostSettings(port = taken.localPort))
            val state = host.state.value
            assertTrue(state is ServerState.Failed && "já está em uso" in state.message, state.toString())
            host.stop()
        }
    }
}
