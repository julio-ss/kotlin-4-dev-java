package br.jss.filezire.host

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Estado do acesso pela internet, pronto para a tela. */
sealed interface PublicAccess {
    data object Off : PublicAccess
    data object Checking : PublicAccess
    data object NotInstalled : PublicAccess
    data class NeedsLogin(val error: String? = null) : PublicAccess
    /** Funnel ainda não liberado na conta Tailscale: abrir [url] e aprovar uma vez. */
    data class NeedsApproval(val url: String) : PublicAccess
    data class Publishing(val url: String) : PublicAccess
    /** Publicado; [reachable] = o endereço respondeu à última verificação (null = verificando). */
    data class Live(val url: String, val reachable: Boolean?) : PublicAccess
    data class Error(val message: String) : PublicAccess
}

data class HostToast(val title: String, val message: String)

/** Junta servidor, Tailscale e configurações para a tela e a bandeja. Mexer no estado só pela thread da UI. */
class HostController(
    val dirs: HostDirs,
    private val scope: CoroutineScope,
    private val tailscale: Tailscale = TailscaleCli(),
    val host: ServerHost = ServerHost(dirs),
    private val healthCheck: (String) -> Boolean = Net::healthy,
) {
    var settings by mutableStateOf(HostSettings.load(dirs))
        private set
    var server by mutableStateOf<ServerState>(ServerState.Stopped)
        private set
    var stats by mutableStateOf<HostStats?>(null)
        private set
    var publicAccess by mutableStateOf<PublicAccess>(PublicAccess.Off)
        private set
    var initialAdminPassword by mutableStateOf<String?>(null)
    var lanAddresses by mutableStateOf<List<String>>(emptyList())
        private set

    private val _toasts = MutableSharedFlow<HostToast>(extraBufferCapacity = 8)
    val toasts: SharedFlow<HostToast> = _toasts
    private var loops: Job? = null
    private var lastReachable: Boolean? = null

    val localUrl get() = "http://localhost:${settings.port}"
    val publicUrl get() = (publicAccess as? PublicAccess.Live)?.url ?: (publicAccess as? PublicAccess.Publishing)?.url

    fun init() {
        scope.launch { host.state.collect { s -> server = s; onServerState(s) } }
        scope.launch { host.initialAdminPassword.collect { if (it != null) initialAdminPassword = it } }
        lanAddresses = Net.lanAddresses()
        if (settings.startServerOnLaunch) start()
        loops = scope.launch {
            var tick = 0
            while (isActive) {
                if (host.isOnline) stats = host.stats(settings)
                if (tick % 10 == 0) refreshPublic() // a cada ~30 s
                tick++
                delay(3000)
            }
        }
    }

    fun start() = scope.launch { host.start(settings) }

    fun stop() = scope.launch { host.stop() }

    fun update(change: (HostSettings) -> HostSettings) {
        val old = settings
        val new = change(old)
        if (new == old) return
        settings = new
        HostSettings.save(dirs, new)
        if (new.startWithWindows != old.startWithWindows) StartWithWindows.set(new.startWithWindows)
        if (new.keepAwake != old.keepAwake) KeepAwake.set(new.keepAwake && host.isOnline)
        if (new.publicAccess != old.publicAccess) scope.launch {
            if (!new.publicAccess) withContext(Dispatchers.IO) { tailscale.disableFunnel() }
            refreshPublic()
        }
    }

    /** Porta, pasta e rede local só mudam com o servidor desligado; religa se estava ligado. */
    fun applyAndRestart(change: (HostSettings) -> HostSettings) = scope.launch {
        val wasOnline = host.isOnline
        if (wasOnline) host.stop()
        update(change)
        if (wasOnline) host.start(settings)
    }

    fun tailscaleLogin() = scope.launch {
        val url = withContext(Dispatchers.IO) { tailscale.login() }
        if (url != null) openBrowser(url)
        delay(1500)
        refreshPublic()
    }

    fun retryPublic() = scope.launch { refreshPublic() }

    /**
     * Troca o nome do endereço da internet (ex.: "filezire" → https://filezire.<tailnet>.ts.net).
     * O Funnel do nome antigo é desligado e religado no novo. Devolve a mensagem de erro, ou null.
     * Os usuários precisam informar o novo endereço no FileZire.
     */
    suspend fun renamePublicAddress(name: String): String? {
        publicAccess = PublicAccess.Checking
        val error = withContext(Dispatchers.IO) {
            tailscale.disableFunnel()
            tailscale.rename(name)
        }
        lastReachable = null
        refreshPublic()
        return error
    }

    suspend fun resetPassword(login: String, password: String) = host.resetPassword(login, password)

    private fun onServerState(s: ServerState) {
        KeepAwake.set(settings.keepAwake && s is ServerState.Online)
        when (s) {
            is ServerState.Online -> {
                lanAddresses = Net.lanAddresses()
                scope.launch { refreshPublic() }
                _toasts.tryEmit(HostToast("FileZire Servidor online", publicUrl ?: localUrl))
            }
            is ServerState.Failed -> _toasts.tryEmit(HostToast("FileZire Servidor não ligou", s.message))
            ServerState.Stopped -> { stats = null; scope.launch { refreshPublic() } }
            else -> {}
        }
    }

    /** Lê o Tailscale, liga o Funnel se preciso e confere se o endereço responde. */
    private suspend fun refreshPublic() {
        if (!settings.publicAccess) { publicAccess = PublicAccess.Off; return }
        if (publicAccess == PublicAccess.Off || publicAccess is PublicAccess.Error) publicAccess = PublicAccess.Checking
        val port = settings.port
        val ts = withContext(Dispatchers.IO) { tailscale.status() }
        publicAccess = when {
            !ts.installed -> PublicAccess.NotInstalled
            ts.error != null -> PublicAccess.NeedsLogin(ts.error)
            !ts.loggedIn || ts.publicUrl == null -> PublicAccess.NeedsLogin()
            !host.isOnline -> PublicAccess.Live(ts.publicUrl!!, reachable = false)
            ts.publishes(port) -> PublicAccess.Live(ts.publicUrl!!, reachable = (publicAccess as? PublicAccess.Live)?.reachable)
            else -> {
                publicAccess = PublicAccess.Publishing(ts.publicUrl!!)
                when (val r = withContext(Dispatchers.IO) { tailscale.enableFunnel(port) }) {
                    FunnelResult.Ok -> PublicAccess.Live(ts.publicUrl!!, reachable = null)
                    is FunnelResult.NeedsApproval -> PublicAccess.NeedsApproval(r.url)
                    is FunnelResult.Failed -> PublicAccess.Error(r.message)
                }
            }
        }
        val live = publicAccess as? PublicAccess.Live ?: return
        if (!host.isOnline) return
        val ok = withContext(Dispatchers.IO) { healthCheck(live.url) }
        publicAccess = live.copy(reachable = ok)
        if (lastReachable == true && !ok) _toasts.tryEmit(HostToast("Endereço da internet sem resposta", live.url))
        lastReachable = ok
    }

    fun shutdown() {
        loops?.cancel()
        KeepAwake.set(false)
    }
}

fun openBrowser(url: String) {
    runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }
}

fun copyToClipboard(text: String) {
    runCatching {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null)
    }
}
