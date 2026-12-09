package br.jss.filezire.host

import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import com.sun.jna.Platform
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinReg
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/** Impede a suspensão do Windows enquanto ligado (SetThreadExecutionState vale por thread: usamos uma fixa). */
object KeepAwake {
    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "filezire-keep-awake").apply { isDaemon = true } }
    @Volatile var active = false
        private set

    fun set(on: Boolean) {
        if (!Platform.isWindows() || on == active) return
        active = on
        thread.execute {
            val flags = if (on) WinBase.ES_CONTINUOUS or WinBase.ES_SYSTEM_REQUIRED else WinBase.ES_CONTINUOUS
            Kernel32.INSTANCE.SetThreadExecutionState(flags)
        }
    }
}

/** "Iniciar com o Windows" (HKCU\…\Run), só quando instalado pelo MSI. */
object StartWithWindows {
    private const val RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val VALUE = "FileZire Servidor"
    val executable: String? get() = System.getProperty("jpackage.app-path")
    val available get() = Platform.isWindows() && executable != null

    fun set(enabled: Boolean): Boolean {
        val exe = executable ?: return false
        return runCatching {
            if (enabled) Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, VALUE, "\"$exe\" --minimized")
            else if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN_KEY, VALUE)) Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, VALUE)
            true
        }.getOrDefault(false)
    }
}

/** Últimas linhas do registro do servidor, para a tela (sem as consultas de saúde, que são só ruído). */
object LogBuffer : AppenderBase<ILoggingEvent>() {
    private const val MAX = 300
    private val time = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines

    override fun append(e: ILoggingEvent) {
        val msg = e.formattedMessage ?: return
        if ("/health" in msg) return
        val level = if (e.level.levelInt >= ch.qos.logback.classic.Level.WARN_INT) " ${e.level}" else ""
        val line = "${LocalTime.now().format(time)}$level  $msg" + (e.throwableProxy?.let { "  — ${it.className}: ${it.message}" } ?: "")
        _lines.value = (_lines.value + line).takeLast(MAX)
    }

    fun install() {
        val ctx = LoggerFactory.getILoggerFactory() as? LoggerContext ?: return
        if (isStarted) return
        context = ctx
        name = "filezire-host-buffer"
        start()
        ctx.getLogger(Logger.ROOT_LOGGER_NAME).addAppender(this)
    }
}

object Net {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NEVER).build()

    /** Endereços IPv4 deste PC na rede local (sem loopback, virtuais e Tailscale). */
    fun lanAddresses(): List<String> = runCatching {
        NetworkInterface.networkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.displayName.contains("Tailscale", true) && !it.displayName.contains("Hyper-V", true) && !it.displayName.contains("VirtualBox", true) && !it.displayName.contains("WSL", true) }
            .flatMap { it.inetAddresses().toList() }
            .filterIsInstance<Inet4Address>()
            .map { it.hostAddress }
            .filterNot { it.startsWith("169.254.") || it.startsWith("100.") }
    }.getOrDefault(emptyList())

    /** O endereço responde como um servidor do FileZire? */
    fun healthy(baseUrl: String): Boolean = runCatching {
        val req = HttpRequest.newBuilder(URI.create(baseUrl.trimEnd('/') + "/health")).timeout(Duration.ofSeconds(10)).GET().build()
        val res = http.send(req, HttpResponse.BodyHandlers.ofString())
        res.statusCode() == 200 && "ok" in res.body()
    }.getOrDefault(false)
}
