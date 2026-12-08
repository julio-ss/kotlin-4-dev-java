package br.jss.filezire.server

import br.jss.filezire.server.audit.AuditLogger
import br.jss.filezire.server.auth.AuthService
import br.jss.filezire.server.auth.JwtService
import br.jss.filezire.server.auth.PasswordHasher
import br.jss.filezire.server.auth.RefreshTokenStore
import br.jss.filezire.server.auth.UserService
import br.jss.filezire.server.catalog.CatalogService
import br.jss.filezire.server.db.Db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Clock

/** Composição manual das dependências do servidor. */
class Services(
    val config: Config,
    val db: Db,
    val clock: Clock = Clock.systemUTC(),
    bcryptCost: Int = 12,
) {
    val hasher = PasswordHasher(bcryptCost)
    val audit = AuditLogger(clock)
    val jwt = JwtService(config.jwtSecret, clock)
    val refreshTokens = RefreshTokenStore(db, clock)
    val auth = AuthService(db, hasher, jwt, refreshTokens, audit, clock)
    val users = UserService(db, hasher, refreshTokens, audit, clock)
    val catalog = CatalogService(db)
}

/** Executa código bloqueante (JDBC, disco) fora das threads de I/O do servidor. */
suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }
