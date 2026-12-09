package br.jss.filezire.host

import br.jss.filezire.server.Config
import br.jss.filezire.server.Services
import br.jss.filezire.server.auth.AuthService
import br.jss.filezire.server.catalog.CatalogService
import br.jss.filezire.server.createServer
import br.jss.filezire.server.db.Blobs
import br.jss.filezire.server.db.Db
import br.jss.filezire.server.db.UploadSessions
import br.jss.filezire.server.db.Users
import br.jss.filezire.server.fileZireModule
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.UploadStatus
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.http.HttpMethod
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.sum
import org.jetbrains.exposed.sql.count
import org.jetbrains.exposed.sql.update
import org.slf4j.LoggerFactory
import java.net.BindException
import java.nio.file.Files
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

sealed interface ServerState {
    data object Stopped : ServerState
    data object Starting : ServerState
    data class Online(val since: Instant) : ServerState
    data object Stopping : ServerState
    data class Failed(val message: String) : ServerState
}

data class ConnectedUser(val name: String, val login: String, val connections: Int)

data class HostStats(
    val connected: List<ConnectedUser>,
    val uploadsNow: Int,
    val downloadsNow: Int,
    val pendingUploads: Int,
    val requestsLastMinute: Int,
    val lastRequestAt: Instant?,
    val users: Int,
    val blobCount: Long,
    val blobBytes: Long,
    val freeBytes: Long,
)

/** Movimento ao vivo: envios/downloads em curso e último acesso (sem contar /health nem o canal de eventos). */
class ActivityTracker {
    val uploads = AtomicInteger()
    val downloads = AtomicInteger()
    val last = AtomicReference<Instant?>(null)
    private val recent = ConcurrentLinkedDeque<Instant>()

    fun requestsLastMinute(): Int {
        val limit = Instant.now().minusSeconds(60)
        while (recent.peekFirst()?.isBefore(limit) == true) recent.pollFirst()
        return recent.size
    }

    fun install(app: Application) {
        app.intercept(ApplicationCallPipeline.Monitoring) {
            val path = call.request.path()
            if (path == "/health" || path.startsWith("/events")) { proceed(); return@intercept }
            val counter = when {
                call.request.httpMethod == HttpMethod.Put && path.startsWith("/uploads/") && "/parts/" in path -> uploads
                call.request.httpMethod == HttpMethod.Get && path.startsWith("/files/") -> downloads
                else -> null
            }
            counter?.incrementAndGet()
            try {
                proceed()
            } finally {
                counter?.decrementAndGet()
                val now = Instant.now()
                last.set(now)
                recent.addLast(now)
                if (recent.size > 5000) recent.pollFirst()
            }
        }
    }
}

/**
 * Liga e desliga o servidor do FileZire dentro deste processo: PostgreSQL embutido em [HostDirs.pg],
 * servidor HTTP na porta configurada. Uma instância por app; [start]/[stop] são serializados.
 */
class ServerHost(private val dirs: HostDirs) {
    private val log = LoggerFactory.getLogger("br.jss.filezire.host")
    private val lock = Mutex()
    private val _state = MutableStateFlow<ServerState>(ServerState.Stopped)
    val state: StateFlow<ServerState> = _state

    /** Senha do admin criada agora (banco novo): mostrada uma vez na tela. */
    val initialAdminPassword = MutableStateFlow<String?>(null)
    val activity = ActivityTracker()

    private var pg: EmbeddedPostgres? = null
    private var db: Db? = null
    private var services: Services? = null
    private var server: EmbeddedServer<*, *>? = null
    private var jobs: AutoCloseable? = null

    val isOnline get() = _state.value is ServerState.Online

    suspend fun start(settings: HostSettings) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (_state.value is ServerState.Online) return@withLock
            _state.value = ServerState.Starting
            try {
                Files.createDirectories(dirs.pg)
                Files.createDirectories(dirs.uploadTmp)
                val storage = Files.createDirectories(settings.storage(dirs))
                pg = EmbeddedPostgres.builder().setDataDirectory(dirs.pg).setCleanDataDirectory(false).start()
                val config = Config(
                    port = settings.port,
                    dbUrl = pg!!.getJdbcUrl("postgres", "postgres"),
                    dbUser = "postgres",
                    dbPassword = "",
                    storageDir = storage,
                    jwtSecret = dirs.jwtSecret(),
                    adminLogin = "admin",
                    adminPassword = null,
                    partSize = Config.DEFAULT_PART_SIZE,
                    minFreeBytes = 1024L * 1024 * 1024,
                    tls = null,
                    tempDir = dirs.uploadTmp,
                    host = if (settings.lanAccess) "0.0.0.0" else "127.0.0.1",
                )
                db = Db.pooled(config.dbUrl, config.dbUser, config.dbPassword).also { it.migrate() }
                services = Services(config, db!!)
                val hasAdmin = db!!.tx { Users.selectAll().where { Users.role eq Role.ADMIN }.limit(1).any() }
                if (!hasAdmin) {
                    val pw = generatePassword()
                    services!!.auth.bootstrapAdmin("admin", pw)
                    initialAdminPassword.value = pw
                }
                val s = services!!
                server = createServer(config) {
                    activity.install(this)
                    fileZireModule(s)
                }.also { it.start(wait = false) }
                jobs = s.startBackgroundJobs()
                log.info("FileZire Servidor online na porta {} (arquivos em {})", config.port, storage)
                _state.value = ServerState.Online(Instant.now())
            } catch (e: Throwable) {
                log.error("Falha ao ligar o servidor", e)
                shutdown()
                _state.value = ServerState.Failed(explain(e, settings))
            }
        }
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (_state.value !is ServerState.Online) return@withLock
            _state.value = ServerState.Stopping
            shutdown()
            log.info("FileZire Servidor desligado")
            _state.value = ServerState.Stopped
        }
    }

    private fun shutdown() {
        runCatching { server?.stop(1000, 5000) }
        runCatching { jobs?.close() }
        runCatching { db?.close() }
        runCatching { pg?.close() }
        server = null; jobs = null; services = null; db = null; pg = null
    }

    suspend fun stats(settings: HostSettings): HostStats? = withContext(Dispatchers.IO) {
        val s = services ?: return@withContext null
        val d = db ?: return@withContext null
        runCatching {
            val online = s.hub.connectedUsers()
            d.tx {
                val users = Users.selectAll().where { Users.id inList online.keys }.associate { it[Users.id].value to (it[Users.displayName] to it[Users.login]) }
                val sum = Blobs.size.sum()
                val blobRow = Blobs.select(Blobs.sha256.count(), sum).single()
                HostStats(
                    connected = online.mapNotNull { (id, n) -> users[id]?.let { (name, login) -> ConnectedUser(name, login, n) } }.sortedBy { it.name },
                    uploadsNow = activity.uploads.get(),
                    downloadsNow = activity.downloads.get(),
                    pendingUploads = UploadSessions.selectAll().where { UploadSessions.status eq UploadStatus.OPEN }.count().toInt(),
                    requestsLastMinute = activity.requestsLastMinute(),
                    lastRequestAt = activity.last.get(),
                    users = Users.selectAll().where { Users.active eq true }.count().toInt(),
                    blobCount = blobRow[Blobs.sha256.count()],
                    blobBytes = blobRow[sum] ?: 0L,
                    freeBytes = runCatching { Files.getFileStore(settings.storage(dirs)).usableSpace }.getOrDefault(-1L),
                )
            }
        }.onFailure { log.warn("Falha ao ler estatísticas", it) }.getOrNull()
    }

    /**
     * Acesso de emergência (quem está no PC do servidor já tem os dados): define a senha de um usuário,
     * desbloqueia e encerra as sessões abertas dele. Não pede troca no próximo acesso.
     */
    suspend fun resetPassword(login: String, newPassword: String) = withContext(Dispatchers.IO) {
        val s = services ?: error("Ligue o servidor primeiro")
        AuthService.validateNewPassword(newPassword)
        s.db.tx {
            val row = Users.selectAll().where { Users.login eq login.trim() }.singleOrNull() ?: error("Login \"$login\" não encontrado")
            val id = row[Users.id].value
            Users.update({ Users.id eq id }) {
                it[passwordHash] = s.hasher.hash(newPassword)
                it[mustChangePassword] = false
                it[failedAttempts] = 0
                it[lockedUntil] = null
                it[active] = true
            }
            s.refreshTokens.revokeAllInTx(id)
            s.audit.log(null, "PASSWORD_RESET_ON_HOST", "user", id)
        }
        Unit
    }

    private fun explain(e: Throwable, settings: HostSettings): String {
        val chain = generateSequence(e) { it.cause }.toList()
        return when {
            chain.any { it is BindException } -> "A porta ${settings.port} já está em uso por outro programa (outro servidor do FileZire aberto?). Feche-o ou troque a porta."
            chain.any { "lock file" in (it.message ?: "") || "postmaster.pid" in (it.message ?: "") } ->
                "O banco de dados já está em uso por outro processo. Feche outros servidores do FileZire e tente de novo."
            else -> e.message ?: e.toString()
        }
    }

    private fun generatePassword(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        val r = SecureRandom()
        return (1..14).map { alphabet[r.nextInt(alphabet.length)] }.joinToString("")
    }
}
