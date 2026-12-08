package br.jss.filezire.server

import br.jss.filezire.server.db.Db
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import java.util.concurrent.atomic.AtomicInteger

/**
 * PostgreSQL real embutido (sem Docker). Um único servidor por JVM;
 * cada chamada a [fresh] cria um banco novo e aplica as migrações.
 */
object TestDb {
    private val postgres: EmbeddedPostgres by lazy {
        EmbeddedPostgres.builder().start().also { pg ->
            Runtime.getRuntime().addShutdownHook(Thread { pg.close() })
        }
    }
    private val counter = AtomicInteger()

    fun fresh(): Db {
        val name = "filezire_test_${counter.incrementAndGet()}"
        postgres.postgresDatabase.connection.use { it.createStatement().execute("CREATE DATABASE $name") }
        val ds = HikariDataSource(HikariConfig().apply {
            jdbcUrl = postgres.getJdbcUrl("postgres", name)
            maximumPoolSize = 10
            isAutoCommit = false
            transactionIsolation = "TRANSACTION_READ_COMMITTED"
        })
        return Db(ds).also { it.migrate() }
    }
}
