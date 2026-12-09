package br.jss.filezire.client

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import br.jss.filezire.client.settings.AppDirs
import br.jss.filezire.client.ui.AppIconPainter
import br.jss.filezire.client.ui.ChangePasswordScreen
import br.jss.filezire.client.ui.FileZireTheme
import br.jss.filezire.client.ui.LoginScreen
import br.jss.filezire.client.ui.MainShell
import br.jss.filezire.client.ui.SetupScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val lock = acquireSingleInstance()
    if (lock == null) {
        javax.swing.JOptionPane.showMessageDialog(null, "O FileZire já está aberto. Procure o ícone na bandeja do Windows.", "FileZire", javax.swing.JOptionPane.INFORMATION_MESSAGE)
        exitProcess(0)
    }
    val startMinimized = "--minimized" in args
    val app = AppController(CoroutineScope(SupervisorJob() + Dispatchers.Main))

    application {
        var visible by remember { mutableStateOf(!startMinimized) }
        val trayState = rememberTrayState()
        val windowState = rememberWindowState(size = DpSize(1280.dp, 820.dp))

        fun open(route: Route? = null) {
            route?.let { if (app.screen == AppScreen.Main) app.navigate(it) }
            visible = true
            windowState.isMinimized = false
        }

        LaunchedEffect(Unit) {
            app.toasts.collect { t -> trayState.sendNotification(Notification(t.title, t.message, Notification.Type.Info)) }
        }

        Tray(
            icon = remember(app.unread > 0) { AppIconPainter(badge = app.unread > 0) },
            state = trayState,
            tooltip = if (app.unread > 0) "FileZire — ${app.unread} novidade(s)" else "FileZire",
            // Clique no ícone (ou num aviso, no Windows) abre direto nas Novidades.
            onAction = { open(if (app.unread > 0) Route.Notifications else null) },
            menu = {
                Item("Abrir FileZire", onClick = { open() })
                Item("Novidades (${app.unread})", onClick = { open(Route.Notifications) })
                Item("Transferências", onClick = { open(Route.Transfers) })
                Separator()
                Item("Sair", onClick = {
                    app.transfers?.stop()
                    lock.release()
                    exitApplication()
                })
            },
        )

        Window(
            onCloseRequest = { visible = false }, // fechar = esconder na bandeja; transferências continuam
            visible = visible,
            state = windowState,
            title = "FileZire",
            icon = remember { AppIconPainter() },
        ) {
            LaunchedEffect(window) { br.jss.filezire.client.platform.NativeFileDialog.owner = window }
            FileZireTheme {
                when (app.screen) {
                    AppScreen.Setup -> SetupScreen(app)
                    AppScreen.Login -> LoginScreen(app)
                    AppScreen.ChangePassword -> ChangePasswordScreen(app)
                    AppScreen.Main -> MainShell(app)
                }
            }
        }
    }
}

/** Garante uma única instância por usuário (lock em %APPDATA%\FileZire). */
private fun acquireSingleInstance(): FileLock? = runCatching {
    Files.createDirectories(AppDirs.root)
    val ch = FileChannel.open(AppDirs.root.resolve("instance.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
    ch.tryLock()
}.getOrNull()
