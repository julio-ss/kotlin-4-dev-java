package br.jss.filezire.server.auth

import br.jss.filezire.shared.Role
import com.auth0.jwt.JWT
import com.auth0.jwt.JWTVerifier
import com.auth0.jwt.algorithms.Algorithm
import java.time.Clock
import java.time.Duration
import java.util.Date
import java.util.UUID

/** Emite e valida o token de acesso (JWT HS256, curta duração). */
class JwtService(secret: String, private val clock: Clock) {
    private val algorithm = Algorithm.HMAC256(secret)

    val verifier: JWTVerifier = (JWT.require(algorithm)
        .withIssuer(ISSUER)
        .withAudience(AUDIENCE) as JWTVerifier.BaseVerification)
        .build(clock)

    fun issueAccessToken(userId: UUID, role: Role): String {
        val now = clock.instant()
        return JWT.create()
            .withIssuer(ISSUER)
            .withAudience(AUDIENCE)
            .withSubject(userId.toString())
            .withClaim(CLAIM_ROLE, role.name)
            .withIssuedAt(Date.from(now))
            .withExpiresAt(Date.from(now.plus(ACCESS_TTL)))
            .sign(algorithm)
    }

    companion object {
        const val ISSUER = "filezire"
        const val AUDIENCE = "filezire-client"
        const val CLAIM_ROLE = "role"
        val ACCESS_TTL: Duration = Duration.ofMinutes(15)
    }
}
