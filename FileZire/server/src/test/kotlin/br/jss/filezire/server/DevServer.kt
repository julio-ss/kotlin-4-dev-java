package br.jss.filezire.server

import br.jss.filezire.server.db.Db
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import java.nio.file.Files
import java.nio.file.Paths

/**
 * Servidor de desenvolvimento: PostgreSQL embutido com dados persistentes em `server/build/dev/`.
 * Uso: `.\gradlew.bat :server:runDev` → http://localhost:8080, login `admin` / `admin-dev-123` (troca obrigatória).
 * NÃO usar em produção.
 */
fun main() {
    // FILEZIRE_DEV_DIR: pasta do banco embutido (padrão build/dev). FILEZIRE_STORAGE_DIR/TEMP_DIR/PORT podem ser sobrescritos.
    val base = Paths.get(System.getenv("FILEZIRE_DEV_DIR") ?: "build/dev").toAbsolutePath()
    val pgDir = Files.createDirectories(base.resolve("pg"))
    // Porta livre escolhida a cada partida (FILEZIRE_DEV_PG_PORT fixa uma). Porta fixa compartilhada fazia um
    // segundo servidor de dev "subir" conectado ao banco do primeiro, que já ocupava a porta.
    val pg = EmbeddedPostgres.builder()
        .setDataDirectory(pgDir)
        .setCleanDataDirectory(false)
        .apply { System.getenv("FILEZIRE_DEV_PG_PORT")?.toIntOrNull()?.let { setPort(it) } }
        .start()
    Runtime.getRuntime().addShutdownHook(Thread { pg.close() })

    val config = Config.fromEnv(
        mapOf(
            "FILEZIRE_DB_URL" to pg.getJdbcUrl("postgres", "postgres"),
            "FILEZIRE_DB_USER" to "postgres",
            "FILEZIRE_STORAGE_DIR" to base.resolve("storage").toString(),
            "FILEZIRE_JWT_SECRET" to "dev-only-secret-do-not-use-in-production!!",
            "FILEZIRE_ADMIN_PASSWORD" to "admin-dev-123",
            "FILEZIRE_MIN_FREE_BYTES" to (1024L * 1024 * 1024).toString(),
        ) + System.getenv().filterKeys { it in setOf("FILEZIRE_PORT", "FILEZIRE_STORAGE_DIR", "FILEZIRE_TEMP_DIR") }
    )
    val db = Db.pooled(config.dbUrl, config.dbUser, config.dbPassword).also { it.migrate() }
    val services = Services(config, db)
    services.auth.bootstrapAdmin(config.adminLogin, config.adminPassword)
    println("FileZire DEV em http://localhost:${config.port}  (admin / admin-dev-123)  arquivos em ${config.storageDir.toAbsolutePath()}")
    startServer(config, services) { fileZireModule(services) }
}
