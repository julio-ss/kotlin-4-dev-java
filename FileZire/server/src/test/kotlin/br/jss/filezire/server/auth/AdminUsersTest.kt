package br.jss.filezire.server.auth

import br.jss.filezire.server.TestEnv
import br.jss.filezire.server.auth
import br.jss.filezire.server.json
import br.jss.filezire.server.login
import br.jss.filezire.shared.ApiError
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.dto.CreateUserRequest
import br.jss.filezire.shared.dto.LoginRequest
import br.jss.filezire.shared.dto.RefreshRequest
import br.jss.filezire.shared.dto.UpdateUserRequest
import br.jss.filezire.shared.dto.UserDto
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.http.HttpStatusCode
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdminUsersTest {

    private val env = TestEnv()

    @Test
    fun `only admins can manage users`() = env.test { client ->
        env.createUser("admin", Role.ADMIN)
        env.createUser("pub", Role.PUBLISHER)
        env.createUser("leitor", Role.READER)

        for (login in listOf("pub", "leitor")) {
            val tokens = client.login(login)
            val res = client.get("/admin/users") { auth(tokens) }
            assertEquals(HttpStatusCode.Forbidden, res.status, login)
            assertEquals(ErrorCode.FORBIDDEN, res.body<ApiError>().code)
        }
        val admin = client.login("admin")
        assertEquals(3, client.get("/admin/users") { auth(admin) }.body<List<UserDto>>().size)
    }

    @Test
    fun `admin creates user who must change password on first login`() = env.test { client ->
        env.createUser("admin", Role.ADMIN)
        val admin = client.login("admin")

        val res = client.post("/admin/users") {
            auth(admin); json(CreateUserRequest("joao.silva", "João Silva", Role.PUBLISHER, "temporaria-123"))
        }
        assertEquals(HttpStatusCode.Created, res.status)
        assertTrue(res.body<UserDto>().mustChangePassword)

        val joao = client.login("joao.silva", "temporaria-123")
        assertTrue(joao.user.mustChangePassword)
        assertEquals(Role.PUBLISHER, joao.user.role)

        val dup = client.post("/admin/users") {
            auth(admin); json(CreateUserRequest("JOAO.SILVA", "Outro", Role.READER, "temporaria-123"))
        }
        assertEquals(HttpStatusCode.Conflict, dup.status)

        val badLogin = client.post("/admin/users") {
            auth(admin); json(CreateUserRequest("a b", "X", Role.READER, "temporaria-123"))
        }
        assertEquals(HttpStatusCode.BadRequest, badLogin.status)
    }

    @Test
    fun `admin cannot reset own password and lock himself out`() = env.test { client ->
        val adminId = env.createUser("admin", Role.ADMIN)
        val admin = client.login("admin")
        val res = client.put("/admin/users/$adminId") { auth(admin); json(UpdateUserRequest(resetPassword = "temporaria-123")) }
        assertEquals(HttpStatusCode.BadRequest, res.status)
        assertEquals(ErrorCode.VALIDATION, res.body<ApiError>().code)
        assertEquals(HttpStatusCode.OK, client.get("/admin/users") { auth(admin) }.status, "admin continua com acesso")
    }

    @Test
    fun `disabling a user blocks access token and refresh immediately`() = env.test { client ->
        env.createUser("admin", Role.ADMIN)
        val anaId = env.createUser("ana", Role.READER)
        val admin = client.login("admin")
        val ana = client.login("ana")
        assertEquals(HttpStatusCode.OK, client.get("/auth/me") { auth(ana) }.status)

        val res = client.put("/admin/users/$anaId") { auth(admin); json(UpdateUserRequest(active = false)) }
        assertEquals(HttpStatusCode.OK, res.status)

        assertEquals(HttpStatusCode.Unauthorized, client.get("/auth/me") { auth(ana) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/auth/refresh") { json(RefreshRequest(ana.refreshToken)) }.status)
    }

    @Test
    fun `role change takes effect on the next request`() = env.test { client ->
        env.createUser("admin", Role.ADMIN)
        val pubId = env.createUser("pub", Role.PUBLISHER)
        val admin = client.login("admin")
        client.put("/admin/users/$pubId") { auth(admin); json(UpdateUserRequest(role = Role.ADMIN)) }
        val pub = client.login("pub")
        assertEquals(HttpStatusCode.OK, client.get("/admin/users") { auth(pub) }.status)
    }

    @Test
    fun `password reset forces change and unlocks`() = env.test { client ->
        env.createUser("admin", Role.ADMIN)
        val anaId = env.createUser("ana", Role.READER)
        val admin = client.login("admin")
        repeat(5) { client.post("/auth/login") { json(LoginRequest("ana", "errada")) } }

        client.put("/admin/users/$anaId") { auth(admin); json(UpdateUserRequest(resetPassword = "redefinida-123")) }
        assertTrue(client.login("ana", "redefinida-123").user.mustChangePassword)
    }

    @Test
    fun `last active admin cannot be removed`() = env.test { client ->
        val adminId = env.createUser("admin", Role.ADMIN)
        val admin = client.login("admin")

        val demote = client.put("/admin/users/$adminId") { auth(admin); json(UpdateUserRequest(role = Role.READER)) }
        assertEquals(HttpStatusCode.Conflict, demote.status)
        val disable = client.put("/admin/users/$adminId") { auth(admin); json(UpdateUserRequest(active = false)) }
        assertEquals(HttpStatusCode.Conflict, disable.status)

        env.createUser("admin2", Role.ADMIN)
        assertEquals(HttpStatusCode.OK, client.put("/admin/users/$adminId") { auth(admin); json(UpdateUserRequest(role = Role.READER)) }.status)
    }

    @Test
    fun `unknown user id gives 404`() = env.test { client ->
        env.createUser("admin", Role.ADMIN)
        val admin = client.login("admin")
        assertEquals(HttpStatusCode.NotFound, client.put("/admin/users/${UUID.randomUUID()}") { auth(admin); json(UpdateUserRequest(active = false)) }.status)
        assertEquals(HttpStatusCode.NotFound, client.put("/admin/users/nao-e-uuid") { auth(admin); json(UpdateUserRequest(active = false)) }.status)
    }
}
