package br.jss.filezire.client.platform

import br.jss.filezire.client.api.ApiClient
import br.jss.filezire.client.api.ApiFailure
import br.jss.filezire.client.api.ClientJson
import br.jss.filezire.shared.dto.ServerEvent
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.bearerAuth
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.io.File

/**
 * Canal de eventos em tempo real (WebSocket /events) com reconexão automática.
 * Ao (re)conectar, o servidor envia o total de não lidas: quem estava offline vê as pendências.
 */
class EventsClient(private val api: ApiClient, private val scope: CoroutineScope) {
    private val _events = MutableSharedFlow<ServerEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<ServerEvent> = _events
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            var wait = 2_000L
            while (true) {
                try {
                    val token = api.freshAccessToken()
                    api.http.webSocket(api.eventsUrl(), request = { bearerAuth(token) }) {
                        _connected.value = true
                        wait = 2_000L
                        for (frame in incoming) {
                            if (frame is Frame.Text) {
                                runCatching { ClientJson.decodeFromString(ServerEvent.serializer(), frame.readText()) }
                                    .onSuccess { _events.emit(it) }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ApiFailure) {
                    if (!e.isRetryable) return@launch // sessão expirou: o app volta para o login
                } catch (_: Exception) {
                }
                _connected.value = false
                delay(wait)
                wait = (wait * 2).coerceAtMost(60_000)
            }
        }
    }

    fun stop() {
        job?.cancel()
        _connected.value = false
    }
}

/** Integração com o Windows: iniciar com o sistema e abrir pastas. */
object WindowsIntegration {
    private const val RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val VALUE = "FileZire"
    val isWindows = System.getProperty("os.name").startsWith("Windows")

    /** Caminho do executável instalado (definido pelo launcher do jpackage). Null ao rodar pelo Gradle. */
    val executable: String? get() = System.getProperty("jpackage.app-path")

    fun setStartWithWindows(enabled: Boolean): Boolean {
        val exe = executable
        if (!isWindows || exe == null) return false
        return runCatching {
            if (enabled) Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, VALUE, "\"$exe\" --minimized")
            else if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN_KEY, VALUE)) {
                Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, VALUE)
            }
            true
        }.getOrDefault(false)
    }

    fun openFolder(path: File) {
        runCatching {
            if (isWindows && path.isFile) Runtime.getRuntime().exec(arrayOf("explorer.exe", "/select,", path.absolutePath))
            else Desktop.getDesktop().open(if (path.isDirectory) path else path.parentFile)
        }
    }
}
