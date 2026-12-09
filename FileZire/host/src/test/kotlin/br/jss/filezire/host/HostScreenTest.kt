package br.jss.filezire.host

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.graphics.toAwtImage
import br.jss.filezire.client.ui.FileZireTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test

/** Telas do painel com Tailscale simulado; capturas em build/host-ui para conferência visual. */
@OptIn(ExperimentalTestApi::class)
class HostScreenTest {

    private class FakeTailscale(var installed: Boolean, var approved: Boolean) : Tailscale {
        var target: String? = null
        override fun status() = if (!installed) TailscaleStatus(false)
            else TailscaleStatus(true, "Running", "pc-julio.tail1234.ts.net", target)
        override fun enableFunnel(port: Int): FunnelResult =
            if (!approved) FunnelResult.NeedsApproval("https://login.tailscale.com/f/funnel?node=abc")
            else { target = "http://127.0.0.1:$port"; FunnelResult.Ok }
        override fun disableFunnel() { target = null }
        override fun login(): String? = null
        override fun rename(name: String): String? = null
    }

    private fun shoot(name: String, tailscale: FakeTailscale, online: Boolean) {
        val dirs = HostDirs(Files.createTempDirectory("fz-host-ui"))
        val port = ServerSocket(0).use { it.localPort }
        HostSettings.save(dirs, HostSettings(port = port, startServerOnLaunch = online, keepAwake = false))
        val c = HostController(dirs, CoroutineScope(SupervisorJob() + Dispatchers.Main), tailscale, healthCheck = { true })
        runDesktopComposeUiTest(1100, 980) {
            setContent { FileZireTheme { HostScreen(c) } }
            runOnUiThread { c.init() }
            if (online) waitUntil(timeoutMillis = 60_000) { onAllNodesWithText("Online").fetchSemanticsNodes().isNotEmpty() }
            waitUntil(timeoutMillis = 20_000) {
                onAllNodesWithText("Verificando o Tailscale…").fetchSemanticsNodes().isEmpty() &&
                    onAllNodesWithText("verificando").fetchSemanticsNodes().isEmpty()
            }
            if (online) waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Publicados").fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            val out = File("build/host-ui").apply { mkdirs() }
            ImageIO.write(onAllNodes(isRoot()).fetchSemanticsNodes().let { onAllNodes(isRoot())[it.size - 1] }.captureToImage().toAwtImage(), "png", File(out, "$name.png"))
        }
        runBlocking { c.host.stop() }
        c.shutdown()
    }

    @Test
    fun online_with_public_address() = shoot("online-internet", FakeTailscale(installed = true, approved = true), online = true)

    @Test
    fun online_needs_funnel_approval() = shoot("online-liberar-funnel", FakeTailscale(installed = true, approved = false), online = true)

    @Test
    fun stopped_without_tailscale() = shoot("desligado-sem-tailscale", FakeTailscale(installed = false, approved = false), online = false)
}
