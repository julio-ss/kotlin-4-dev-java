package br.jss.filezire.server

import br.jss.filezire.server.admin.AuditService
import br.jss.filezire.server.admin.CleanupService
import br.jss.filezire.server.admin.SearchService
import br.jss.filezire.server.audit.AuditLogger
import br.jss.filezire.server.auth.AuthService
import br.jss.filezire.server.auth.JwtService
import br.jss.filezire.server.auth.PasswordHasher
import br.jss.filezire.server.auth.RefreshTokenStore
import br.jss.filezire.server.auth.UserService
import br.jss.filezire.server.catalog.CatalogService
import br.jss.filezire.server.db.Db
import br.jss.filezire.server.notification.EventHub
import br.jss.filezire.server.notification.NotificationService
import br.jss.filezire.server.storage.BlobStorage
import br.jss.filezire.server.storage.FileSystemBlobStorage
import br.jss.filezire.server.upload.UploadService
import br.jss.filezire.server.version.VersionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.time.Clock
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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
    val storage: BlobStorage = FileSystemBlobStorage(config.storageDir, config.tempDir)
    val versions = VersionService(db, storage, audit, clock, config.partSize, config.minFreeBytes)
    val uploads = UploadService(db, storage, audit, clock)
    val hub = EventHub()
    val notifications = NotificationService(db, hub, clock).also(versions::addListener)
    val search = SearchService(db)
    val auditQuery = AuditService(db)
    val cleanup = CleanupService(db, storage, clock)

    /** Tarefas periódicas. Chamado só pelo servidor real, não pelos testes. Fechar = parar as tarefas. */
    fun startBackgroundJobs(): AutoCloseable {
        val log = LoggerFactory.getLogger("br.jss.filezire.server.jobs")
        val scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "filezire-cleanup").apply { isDaemon = true } }
        scheduler.scheduleWithFixedDelay({
            try {
                cleanup.run()
            } catch (e: Exception) {
                log.error("Falha na limpeza periódica", e)
            }
        }, 1, 6 * 60, TimeUnit.MINUTES)
        return AutoCloseable { scheduler.shutdownNow() }
    }
}

/** Executa código bloqueante (JDBC, disco) fora das threads de I/O do servidor. */
suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }
