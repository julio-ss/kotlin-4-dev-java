package br.jss.filezire.server.auth

import br.jss.filezire.server.TestEnv
import br.jss.filezire.shared.Role
import com.auth0.jwt.exceptions.TokenExpiredException
import java.time.Duration
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class TokenTest {

    @Test
    fun `password hasher verifies only the right password`() {
        val hasher = PasswordHasher(4)
        val hash = hasher.hash("senha-forte-123")
        assertTrue(hasher.verify("senha-forte-123", hash))
        assertFalse(hasher.verify("outra", hash))
        assertFalse(hasher.verify("x", "hash-invalido"))
    }

    @Test
    fun `access token carries subject and role and expires after 15 minutes`() {
        val env = TestEnv()
        val jwt = env.services.jwt
        val userId = UUID.randomUUID()
        val token = jwt.issueAccessToken(userId, Role.PUBLISHER)

        val decoded = jwt.verifier.verify(token)
        assertEquals(userId.toString(), decoded.subject)
        assertEquals("PUBLISHER", decoded.getClaim(JwtService.CLAIM_ROLE).asString())

        env.clock.advance(Duration.ofMinutes(16))
        assertFailsWith<TokenExpiredException> { jwt.verifier.verify(token) }
    }

    @Test
    fun `refresh token rotates and old token cannot be reused`() {
        val env = TestEnv()
        val store = env.services.refreshTokens
        val userId = env.createUser("ana", Role.READER)

        val first = store.issue(userId)
        val rotated = assertIs<RefreshTokenStore.RotateResult.Ok>(store.rotate(first))
        assertEquals(userId, rotated.userId)
        assertNotEquals(first, rotated.newToken)

        // Reuso do token antigo = roubo: revoga tudo, inclusive o novo.
        assertIs<RefreshTokenStore.RotateResult.ReuseDetected>(store.rotate(first))
        assertIs<RefreshTokenStore.RotateResult.ReuseDetected>(store.rotate(rotated.newToken))
    }

    @Test
    fun `refresh token expires after 7 days`() {
        val env = TestEnv()
        val store = env.services.refreshTokens
        val token = store.issue(env.createUser("bia", Role.READER))
        env.clock.advance(Duration.ofDays(7))
        assertEquals(RefreshTokenStore.RotateResult.Invalid, store.rotate(token))
    }

    @Test
    fun `unknown refresh token is invalid`() {
        val env = TestEnv()
        assertEquals(RefreshTokenStore.RotateResult.Invalid, env.services.refreshTokens.rotate("nao-existe"))
    }
}
