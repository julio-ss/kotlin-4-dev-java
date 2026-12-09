package br.jss.filezire.client

import br.jss.filezire.client.ui.releaseTypeName

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import br.jss.filezire.client.api.ApiClient
import br.jss.filezire.client.api.ApiFailure
import br.jss.filezire.client.api.FileTokenStore
import br.jss.filezire.client.platform.EventsClient
import br.jss.filezire.client.platform.WindowsIntegration
import br.jss.filezire.client.settings.AppDirs
import br.jss.filezire.client.settings.Settings
import br.jss.filezire.client.settings.SettingsStore
import br.jss.filezire.client.settings.httpEngine
import br.jss.filezire.client.transfer.DownloadEngine
import br.jss.filezire.client.transfer.TransferManager
import br.jss.filezire.client.transfer.TransferStatus
import br.jss.filezire.client.transfer.TransferStore
import br.jss.filezire.client.transfer.UploadEngine
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.dto.NotificationDto
import br.jss.filezire.shared.dto.NotificationKind
import br.jss.filezire.shared.dto.UserDto
import io.ktor.client.request.get
import io.ktor.http.isSuccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

/** Telas de nível superior. */
sealed interface AppScreen {
    data object Setup : AppScreen
    data object Login : AppScreen
    data object ChangePassword : AppScreen
    data object Main : AppScreen
}

/** Rotas dentro da tela principal. */
sealed interface Route {
    data object Home : Route
    data class Category(val categoryId: String) : Route
    data class AddFile(val categoryId: String) : Route
    data class Product(val productId: String) : Route
    data class Version(val versionId: String) : Route
    data class NewVersion(val productId: String, val draftVersionId: String? = null) : Route
    data object Transfers : Route
    data object Notifications : Route
    data object Preferences : Route
    data object Admin : Route
    data class Search(val query: String) : Route
}

/** Aviso a mostrar na bandeja do Windows. */
data class DesktopToast(val title: String, val message: String, val versionId: String)

/** Estado global do app e ciclo de vida da sessão. Toda a UI lê daqui. */
class AppController(
    val scope: CoroutineScope,
    /** Pasta de dados local (%APPDATA%\FileZire). Testes usam uma pasta temporária. */
    private val dataDir: java.nio.file.Path = AppDirs.root,
) {
    private val settingsStore = SettingsStore(dataDir.resolve("settings.json"))

    /** Escolha de arquivos (diálogo nativo). Substituível em testes. */
    /** Caixa "Abrir" padrão do Windows; os testes trocam por uma lista fixa. */
    var filePicker: suspend (title: String, multiple: Boolean) -> List<String> = { title, multiple -> br.jss.filezire.client.platform.NativeFileDialog.openFiles(title, multiple) }
    var settings by mutableStateOf(settingsStore.load())
        private set

    var screen by mutableStateOf<AppScreen>(if (settings.serverUrl.isBlank()) AppScreen.Setup else AppScreen.Login)
        private set
    var route by mutableStateOf<Route>(Route.Home)
    private val history = ArrayDeque<Route>()

    var api: ApiClient? = null
        private set
    var transfers: TransferManager? = null
        private set
    var events: EventsClient? = null
        private set

    var user by mutableStateOf<UserDto?>(null)
        private set
    var unread by mutableStateOf(0L)
        private set
    var connectedLive by mutableStateOf(false)
        private set

    /** Mensagens rápidas (snackbar). */
    val messages = mutableStateListOf<String>()

    private val _toasts = MutableSharedFlow<DesktopToast>(extraBufferCapacity = 16)
    val toasts: SharedFlow<DesktopToast> = _toasts

    /** Incrementado a cada notificação recebida: telas abertas podem recarregar. */
    var catalogChanged by mutableStateOf(0)
        private set

    private var sessionJobs = mutableListOf<Job>()

    val isAdmin get() = user?.role == Role.ADMIN
    val canPublish get() = user?.role == Role.ADMIN || user?.role == Role.PUBLISHER

    init {
        if (settings.serverUrl.isNotBlank()) createApi()
    }

    fun notify(message: String) {
        messages += message
    }

    fun navigate(to: Route) {
        if (to == route) return
        history.addLast(route)
        if (history.size > 50) history.removeFirst()
        route = to
    }

    fun back() {
        route = history.removeLastOrNull() ?: Route.Home
    }

    fun updateSettings(transform: (Settings) -> Settings) {
        settings = transform(settings)
        settingsStore.save(settings)
    }

    // ---------- servidor ----------

    /** Testa o servidor (/health) e salva as configurações. */
    suspend fun connect(url: String, caPath: String?): String? {
        val clean = url.trim().trimEnd('/')
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return "Informe o endereço completo, ex.: https://filezire.empresa.local"
        val candidate = settings.copy(serverUrl = clean, caCertificatePath = caPath?.takeIf { it.isNotBlank() })
        val ok = runCatching {
            ApiClient(clean, FileTokenStore(dataDir), httpEngine(candidate)).use { it.http.get("$clean/health").status.isSuccess() }
        }
        ok.exceptionOrNull()?.let { return "Não foi possível conectar: ${it.message ?: it::class.simpleName}" }
        if (ok.getOrNull() != true) return "O endereço respondeu, mas não parece ser um servidor FileZire"
        updateSettings { candidate }
        createApi()
        screen = AppScreen.Login
        return null
    }

    fun changeServer() {
        logoutLocal()
        screen = AppScreen.Setup
    }

    private fun createApi() {
        api?.close()
        api = ApiClient(settings.serverUrl, FileTokenStore(dataDir), httpEngine(settings)).also {
            it.onSessionExpired = { scope.launch { onSessionExpired() } }
        }
    }

    // ---------- sessão ----------

    /** Na abertura do app: retoma a sessão salva, se houver. */
    suspend fun tryResume() {
        val api = api ?: return
        try {
            if (api.resume()) onLoggedIn()
        } catch (e: ApiFailure) {
            notify("Servidor indisponível: ${e.message}. Tentando novamente quando você fizer login.")
        }
    }

    suspend fun login(login: String, password: String) {
        val api = api ?: throw IllegalStateException("Servidor não configurado")
        api.login(login, password)
        updateSettings { it.copy(lastLogin = login) }
        onLoggedIn()
    }

    /** Troca voluntária (Preferências): mantém a sessão e a tela atual. */
    suspend fun changeOwnPassword(current: String, new: String) {
        api!!.changePassword(current, new)
        user = api!!.currentUser
    }

    suspend fun changePassword(current: String, new: String) {
        api!!.changePassword(current, new)
        onLoggedIn()
    }

    private fun onLoggedIn() {
        val api = api!!
        user = api.currentUser
        if (user?.mustChangePassword == true) {
            screen = AppScreen.ChangePassword
            return
        }
        screen = AppScreen.Main
        route = Route.Home
        history.clear()
        startSession(api)
    }

    private fun startSession(api: ApiClient) {
        sessionJobs.forEach { it.cancel() }
        sessionJobs.clear()
        val manager = transfers ?: TransferManager(
            TransferStore(dataDir.resolve("transfers.json")), UploadEngine(api), DownloadEngine(api), scope,
        ).also { transfers = it }
        manager.start()
        sessionJobs += scope.launch {
            manager.finished.collect { item ->
                if (item.status == TransferStatus.DONE) notify("Concluído: ${item.fileName}")
                else notify("Falhou: ${item.fileName} — ${item.message}")
            }
        }

        val ev = EventsClient(api, scope).also { events = it }
        ev.start()
        sessionJobs += scope.launch { ev.connected.collect { connectedLive = it } }
        sessionJobs += scope.launch {
            ev.events.collect { e ->
                e.unread?.let { unread = it }
                e.notification?.let { n ->
                    catalogChanged++
                    _toasts.emit(n.toToast())
                }
            }
        }
        if (WindowsIntegration.executable != null) WindowsIntegration.setStartWithWindows(settings.startWithWindows)
    }

    fun logout() {
        val api = api
        logoutLocal()
        scope.launch { api?.logout() }
    }

    private fun logoutLocal() {
        sessionJobs.forEach { it.cancel() }
        sessionJobs.clear()
        events?.stop()
        events = null
        transfers?.stop()
        user = null
        unread = 0
        screen = AppScreen.Login
    }

    private fun onSessionExpired() {
        if (screen != AppScreen.Main) return
        logoutLocal()
        notify("Sua sessão expirou. Faça login novamente.")
    }

    fun refreshUnread() {
        scope.launch { runCatching { unread = api!!.unreadCount() } }
    }
}

fun NotificationDto.toToast() = when (kind) {
    NotificationKind.PUBLISHED -> DesktopToast("Nova versão: $productName $versionNumber (${releaseTypeName(releaseType)})", "$categoryName · publicada por $actor", versionId)
    NotificationKind.DISCONTINUED -> DesktopToast("Versão retirada: $productName $versionNumber", "Motivo: ${reason ?: "—"}", versionId)
}

/** Mensagem amigável para uma falha. */
fun Throwable.userMessage(): String = when (this) {
    is ApiFailure -> when (code) {
        ErrorCode.FORBIDDEN -> "Você não tem permissão para esta ação"
        else -> message
    }
    else -> message ?: this::class.simpleName ?: "Erro inesperado"
}
