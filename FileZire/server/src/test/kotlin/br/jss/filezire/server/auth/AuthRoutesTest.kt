package br.jss.filezire.server.auth

import br.jss.filezire.server.TestEnv
import br.jss.filezire.server.auth
import br.jss.filezire.server.json
import br.jss.filezire.server.login
import br.jss.filezire.shared.ApiError
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.dto.ChangePasswordRequest
import br.jss.filezire.shared.dto.LoginRequest
import br.jss.filezire.shared.dto.RefreshRequest
import br.jss.filezire.shared.dto.TokenPair
import br.jss.filezire.shared.dto.UserDto
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AuthRoutesTest {

    private val env = TestEnv()

    @Test
    fun `login returns tokens and me works`() = env.test { client ->
        env.createUser("ana", Role.PUBLISHER)
        val tokens = client.login("ANA") // login não diferencia maiúsculas
        assertEquals(Role.PUBLISHER, tokens.user.role)
        assertEquals(900, tokens.expiresInSeconds)

        val me = client.get("/auth/me") { auth(tokens) }
        assertEquals(HttpStatusCode.OK, me.status)
        assertEquals("ana", me.body<UserDto>().login)
    }

    @Test
    fun `wrong password and unknown user give the same error`() = env.test { client ->
        env.createUser("ana", Role.READER)
        val wrong = client.post("/auth/login") { json(LoginRequest("ana", "errada")) }
        val unknown = client.post("/auth/login") { json(LoginRequest("zeca", "errada")) }
        assertEquals(HttpStatusCode.Unauthorized, wrong.status)
        assertEquals(wrong.body<ApiError>(), unknown.body<ApiError>())
        assertEquals(ErrorCode.INVALID_CREDENTIALS, wrong.body<ApiError>().code)
    }

    @Test
    fun `five wrong attempts lock the account for 15 minutes`() = env.test { client ->
        env.createUser("ana", Role.READER)
        repeat(4) {
            assertEquals(HttpStatusCode.Unauthorized, client.post("/auth/login") { json(LoginRequest("ana", "errada")) }.status)
        }
        val fifth = client.post("/auth/login") { json(LoginRequest("ana", "errada")) }
        assertEquals(HttpStatusCode.Locked, fifth.status)
        assertEquals(ErrorCode.ACCOUNT_LOCKED, fifth.body<ApiError>().code)

        // Bloqueada mesmo com a senha certa
        val correct = client.post("/auth/login") { json(LoginRequest("ana", TestEnv.DEFAULT_PASSWORD)) }
        assertEquals(HttpStatusCode.Locked, correct.status)

        env.clock.advance(Duration.ofMinutes(15).plusSeconds(1))
        client.login("ana")
    }

    @Test
    fun `successful login resets failed attempts`() = env.test { client ->
        env.createUser("ana", Role.READER)
        repeat(4) { client.post("/auth/login") { json(LoginRequest("ana", "errada")) } }
        client.login("ana")
        repeat(4) {
            assertEquals(HttpStatusCode.Unauthorized, client.post("/auth/login") { json(LoginRequest("ana", "errada")) }.status)
        }
    }

    @Test
    fun `disabled user cannot log in`() = env.test { client ->
        env.createUser("ana", Role.READER, active = false)
        val res = client.post("/auth/login") { json(LoginRequest("ana", TestEnv.DEFAULT_PASSWORD)) }
        assertEquals(HttpStatusCode.Forbidden, res.status)
        assertEquals(ErrorCode.ACCOUNT_DISABLED, res.body<ApiError>().code)
    }

    @Test
    fun `refresh rotates tokens and logout revokes`() = env.test { client ->
        env.createUser("ana", Role.READER)
        val tokens = client.login("ana")

        val refreshed = client.post("/auth/refresh") { json(RefreshRequest(tokens.refreshToken)) }
        assertEquals(HttpStatusCode.OK, refreshed.status)
        val newTokens = refreshed.body<TokenPair>()

        assertEquals(HttpStatusCode.NoContent, client.post("/auth/logout") { json(RefreshRequest(newTokens.refreshToken)) }.status)
        val afterLogout = client.post("/auth/refresh") { json(RefreshRequest(newTokens.refreshToken)) }
        assertEquals(HttpStatusCode.Unauthorized, afterLogout.status)
    }

    @Test
    fun `missing or expired access token gives json 401`() = env.test { client ->
        env.createUser("ana", Role.READER)
        val tokens = client.login("ana")

        val none = client.get("/auth/me")
        assertEquals(HttpStatusCode.Unauthorized, none.status)
        assertEquals(ErrorCode.UNAUTHORIZED, none.body<ApiError>().code)

        env.clock.advance(Duration.ofMinutes(16))
        assertEquals(HttpStatusCode.Unauthorized, client.get("/auth/me") { auth(tokens) }.status)
    }

    @Test
    fun `pending password change blocks other routes until changed`() = env.test { client ->
        env.createUser("admin", Role.ADMIN, mustChange = true)
        val tokens = client.login("admin")
        assertTrue(tokens.user.mustChangePassword)

        val blocked = client.get("/admin/users") { auth(tokens) }
        assertEquals(HttpStatusCode.Forbidden, blocked.status)
        assertEquals(ErrorCode.PASSWORD_CHANGE_REQUIRED, blocked.body<ApiError>().code)

        val short = client.post("/auth/change-password") { auth(tokens); json(ChangePasswordRequest(TestEnv.DEFAULT_PASSWORD, "curta")) }
        assertEquals(HttpStatusCode.BadRequest, short.status)

        val badCurrent = client.post("/auth/change-password") { auth(tokens); json(ChangePasswordRequest("errada", "nova-senha-forte")) }
        assertEquals(ErrorCode.INVALID_CREDENTIALS, badCurrent.body<ApiError>().code)

        val changed = client.post("/auth/change-password") {
            auth(tokens); json(ChangePasswordRequest(TestEnv.DEFAULT_PASSWORD, "nova-senha-forte"))
        }
        assertEquals(HttpStatusCode.OK, changed.status)
        val newTokens = changed.body<TokenPair>()
        assertFalse(newTokens.user.mustChangePassword)

        assertEquals(HttpStatusCode.OK, client.get("/admin/users") { auth(newTokens) }.status)
        // Sessões antigas encerradas
        assertEquals(HttpStatusCode.Unauthorized, client.post("/auth/refresh") { json(RefreshRequest(tokens.refreshToken)) }.status)
        client.login("admin", "nova-senha-forte")
    }

    @Test
    fun `bootstrap creates initial admin only once`() {
        val auth = env.services.auth
        assertFailsWith<IllegalArgumentException> { auth.bootstrapAdmin("admin", null) }
        auth.bootstrapAdmin("admin", "senha-inicial-forte")
        auth.bootstrapAdmin("admin", null) // já existe admin: não faz nada
        env.test { client ->
            val tokens = client.login("admin", "senha-inicial-forte")
            assertTrue(tokens.user.mustChangePassword)
            assertEquals(Role.ADMIN, tokens.user.role)
        }
    }
}
