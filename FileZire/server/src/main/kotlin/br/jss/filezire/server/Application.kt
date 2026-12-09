package br.jss.filezire.server

import br.jss.filezire.server.db.Db
import io.ktor.server.application.Application
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.sslConnector
import io.ktor.server.netty.Netty
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.security.KeyStore
import kotlin.system.exitProcess

private val log = LoggerFactory.getLogger("br.jss.filezire.server")

fun main() {
    val config = try {
        Config.fromEnv()
    } catch (e: ConfigException) {
        log.error("Configuração inválida: {}", e.message)
        exitProcess(2)
    }
    val db = Db.pooled(config.dbUrl, config.dbUser, config.dbPassword).also { it.migrate() }
    val services = Services(config, db)
    services.auth.bootstrapAdmin(config.adminLogin, config.adminPassword)
    startServer(config, services) { fileZireModule(services) }
}

fun startServer(config: Config, services: Services, module: Application.() -> Unit) {
    val server = createServer(config, module)
    services.startBackgroundJobs()
    Runtime.getRuntime().addShutdownHook(Thread { server.stop(1000, 5000) })
    server.start(wait = true)
}

/** Monta o servidor sem iniciar (o FileZire Servidor liga e desliga pela interface). */
fun createServer(config: Config, module: Application.() -> Unit) = embeddedServer(Netty, applicationEnvironment { this.log = LoggerFactory.getLogger("ktor") }, configure = {
        val tls = config.tls
        if (tls != null) {
            val keyStore = KeyStore.getInstance("PKCS12").apply {
                Files.newInputStream(tls.keystorePath).use { load(it, tls.keystorePassword.toCharArray()) }
            }
            sslConnector(keyStore, tls.alias, { tls.keystorePassword.toCharArray() }, { tls.keystorePassword.toCharArray() }) {
                port = config.port
                host = config.host
            }
        } else {
            log.warn("HTTPS desativado (FILEZIRE_TLS_KEYSTORE não definido): use apenas em desenvolvimento ou atrás de um proxy HTTPS")
            connector { port = config.port; host = config.host }
        }
        // Transferências grandes: sem limite de tempo para ler o corpo e prazo folgado para escrever.
        requestReadTimeoutSeconds = 0
        responseWriteTimeoutSeconds = 300
    }, module = module)
