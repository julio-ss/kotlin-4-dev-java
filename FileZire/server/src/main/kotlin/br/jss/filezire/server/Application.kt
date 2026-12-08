package br.jss.filezire.server

import br.jss.filezire.server.db.Db
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty

// Ponto de entrada. HTTPS/TLS e limites de corpo para upload entram na Etapa H.
fun main() {
    val config = Config.fromEnv()
    val db = Db.pooled(config.dbUrl, config.dbUser, config.dbPassword).also { it.migrate() }
    val services = Services(config, db)
    services.auth.bootstrapAdmin(config.adminLogin, config.adminPassword)
    embeddedServer(Netty, port = config.port) { fileZireModule(services) }.start(wait = true)
}
