package br.jss.filezire.server

import br.jss.filezire.server.db.Db
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import java.util.concurrent.atomic.AtomicInteger

/**
 * PostgreSQL real embutido (sem Docker). Um único servidor por JVM;
 * cada chamada a [fresh] cria um banco novo e aplica as migrações.
 * Os testes rodam em sequência: o pool do banco anterior é fechado ao criar o próximo.
 */
object TestDb {
    private val postgres: EmbeddedPostgres by lazy {
        EmbeddedPostgres.builder()
            .setServerConfig("max_connections", "300")
            .start()
            .also { pg -> Runtime.getRuntime().addShutdownHook(Thread { pg.close() }) }
    }
    private val counter = AtomicInteger()
    private var previous: HikariDataSource? = null

    @Synchronized
    fun fresh(): Db {
        previous?.close()
        val name = "filezire_test_${counter.incrementAndGet()}"
        postgres.postgresDatabase.connection.use { it.createStatement().execute("CREATE DATABASE $name") }
        val ds = HikariDataSource(HikariConfig().apply {
            jdbcUrl = postgres.getJdbcUrl("postgres", name)
            maximumPoolSize = 6
            minimumIdle = 0
            isAutoCommit = false
            transactionIsolation = "TRANSACTION_READ_COMMITTED"
        })
        previous = ds
        return Db(ds).also { it.migrate() }
    }
}
