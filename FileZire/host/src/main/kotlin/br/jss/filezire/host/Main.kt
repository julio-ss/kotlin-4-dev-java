package br.jss.filezire.host

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import br.jss.filezire.client.platform.NativeFileDialog
import br.jss.filezire.client.ui.FileZireTheme
import br.jss.filezire.client.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val dirs = HostDirs.default
    val lock = acquireSingleInstance(dirs)
    if (lock == null) {
        javax.swing.JOptionPane.showMessageDialog(null, "O FileZire Servidor já está aberto. Procure o ícone na bandeja do Windows.", "FileZire Servidor", javax.swing.JOptionPane.INFORMATION_MESSAGE)
        exitProcess(0)
    }
    LogBuffer.install()
    val startMinimized = "--minimized" in args
    val controller = HostController(dirs, CoroutineScope(SupervisorJob() + Dispatchers.Main))

    application {
        var visible by remember { mutableStateOf(!startMinimized) }
        val trayState = rememberTrayState()
        val windowState = rememberWindowState(size = DpSize(1100.dp, 860.dp))
        LaunchedEffect(Unit) {
            controller.init()
            controller.toasts.collect { t -> trayState.sendNotification(Notification(t.title, t.message, Notification.Type.Info)) }
        }

        fun quit() {
            controller.shutdown()
            runBlocking { controller.host.stop() }
            lock.release()
            exitApplication()
        }

        val online = controller.server is ServerState.Online
        Tray(
            icon = remember(controller.server) { HostIconPainter(controller.server) },
            state = trayState,
            tooltip = "FileZire Servidor — " + when (val s = controller.server) {
                is ServerState.Online -> "online" + (controller.stats?.connected?.size?.takeIf { it > 0 }?.let { " · $it conectado(s)" } ?: "")
                ServerState.Starting -> "ligando…"
                ServerState.Stopping -> "desligando…"
                ServerState.Stopped -> "desligado"
                is ServerState.Failed -> "erro: ${s.message.take(60)}"
            },
            onAction = { visible = true; windowState.isMinimized = false },
            menu = {
                Item("Abrir painel", onClick = { visible = true; windowState.isMinimized = false })
                if (online) Item("Desligar servidor", onClick = { controller.stop() }) else Item("Ligar servidor", onClick = { controller.start() })
                controller.publicUrl?.let { url -> Item("Copiar endereço da internet", onClick = { copyToClipboard(url) }) }
                Separator()
                Item("Sair (desliga o servidor)", onClick = ::quit)
            },
        )

        Window(
            onCloseRequest = { visible = false }, // fechar = esconder; o servidor continua
            visible = visible,
            state = windowState,
            title = "FileZire Servidor",
            icon = remember(controller.server) { HostIconPainter(controller.server) },
        ) {
            LaunchedEffect(window) { NativeFileDialog.owner = window }
            FileZireTheme { HostScreen(controller) }
        }
    }
}

private fun acquireSingleInstance(dirs: HostDirs): FileLock? = runCatching {
    Files.createDirectories(dirs.root)
    FileChannel.open(dirs.lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE).tryLock()
}.getOrNull()

/** Ícone do FileZire com uma "luz" de estado: verde online, cinza desligado, âmbar ligando, vermelho erro. */
class HostIconPainter(private val state: ServerState) : Painter() {
    override val intrinsicSize = Size(64f, 64f)
    override fun DrawScope.onDraw() {
        val w = size.width
        drawRoundRect(Palette.Ink, cornerRadius = CornerRadius(w * 0.22f))
        drawRoundRect(Palette.Teal, Offset(w * 0.18f, w * 0.34f), Size(w * 0.64f, w * 0.44f), CornerRadius(w * 0.06f))
        drawRoundRect(Palette.Teal, Offset(w * 0.18f, w * 0.26f), Size(w * 0.28f, w * 0.12f), CornerRadius(w * 0.04f))
        drawRect(Color.White, Offset(w * 0.30f, w * 0.46f), Size(w * 0.40f, w * 0.05f))
        drawRect(Color.White.copy(alpha = 0.7f), Offset(w * 0.30f, w * 0.56f), Size(w * 0.30f, w * 0.05f))
        val light = when (state) {
            is ServerState.Online -> Color(0xFF2ECC71)
            ServerState.Stopped -> Color(0xFF8A96A8)
            is ServerState.Failed -> Color(0xFFE5533D)
            else -> Palette.Amber
        }
        drawCircle(Palette.Ink, radius = w * 0.21f, center = Offset(w * 0.78f, w * 0.78f))
        drawCircle(light, radius = w * 0.15f, center = Offset(w * 0.78f, w * 0.78f))
    }
}
