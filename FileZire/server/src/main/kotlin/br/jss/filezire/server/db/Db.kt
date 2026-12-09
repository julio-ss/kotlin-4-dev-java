package br.jss.filezire.server.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.DatabaseConfig
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.transactions.transaction
import java.sql.Connection
import javax.sql.DataSource

/** Acesso ao banco: pool + migrações Flyway + instância Exposed explícita (sem estado global). */
class Db(val dataSource: DataSource) {
    // Sem repetição automática: cada operação de negócio roda uma vez e falha de forma explícita.
    val database: Database = Database.connect(dataSource, databaseConfig = DatabaseConfig { defaultMaxAttempts = 1 })

    /** Fecha o pool de conexões (desligar o servidor sem encerrar o processo). */
    fun close() { (dataSource as? AutoCloseable)?.close() }

    fun migrate() {
        Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .load()
            .migrate()
    }

    fun <T> tx(isolation: Int = Connection.TRANSACTION_READ_COMMITTED, block: Transaction.() -> T): T =
        transaction(isolation, readOnly = false, db = database, statement = block)

    companion object {
        fun pooled(url: String, user: String, password: String, maxPool: Int = 20): Db {
            val config = HikariConfig().apply {
                jdbcUrl = url
                username = user
                this.password = password
                maximumPoolSize = maxPool
                isAutoCommit = false
                transactionIsolation = "TRANSACTION_READ_COMMITTED"
                poolName = "filezire"
            }
            return Db(HikariDataSource(config))
        }
    }
}
