package br.jss.filezire.host

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Situação do Tailscale neste PC, do ponto de vista do FileZire Servidor. */
data class TailscaleStatus(
    val installed: Boolean,
    /** "Running", "NeedsLogin", "Stopped"…; null se o serviço não respondeu. */
    val backend: String? = null,
    /** Nome do PC na rede Tailscale, ex.: "pc-julio.tail1234.ts.net". */
    val dnsName: String? = null,
    /** Destino atual do Funnel na porta 443 (ex.: "http://127.0.0.1:18080"), se publicado. */
    val funnelTarget: String? = null,
    val error: String? = null,
) {
    val loggedIn get() = backend == "Running"
    val publicUrl get() = dnsName?.let { "https://$it" }
    fun publishes(port: Int) = funnelTarget?.trimEnd('/') in setOf("http://127.0.0.1:$port", "http://localhost:$port")
}

sealed interface FunnelResult {
    data object Ok : FunnelResult
    /** O Funnel ainda não foi liberado na conta: abrir [url] e aprovar. */
    data class NeedsApproval(val url: String) : FunnelResult
    data class Failed(val message: String) : FunnelResult
}

interface Tailscale {
    fun status(): TailscaleStatus
    fun enableFunnel(port: Int): FunnelResult
    fun disableFunnel()
    /** Inicia o login; devolve a URL de autenticação a abrir no navegador, se houver. */
    fun login(): String?
}

/** Usa o tailscale.exe instalado (CLI oficial). */
class TailscaleCli(private val exe: Path? = find()) : Tailscale {

    override fun status(): TailscaleStatus {
        val exe = exe ?: return TailscaleStatus(installed = false)
        val (code, out) = run(exe, listOf("status", "--json"), 15)
        if (code != 0 && !out.trimStart().startsWith("{")) {
            return TailscaleStatus(installed = true, error = out.lines().firstOrNull { it.isNotBlank() } ?: "Tailscale não respondeu")
        }
        val status = parseStatus(out)
        if (!status.loggedIn) return status
        val (_, funnel) = run(exe, listOf("funnel", "status", "--json"), 15)
        return status.copy(funnelTarget = parseFunnelTarget(funnel, status.dnsName))
    }

    override fun enableFunnel(port: Int): FunnelResult {
        val exe = exe ?: return FunnelResult.Failed("Tailscale não instalado")
        // Se o Funnel não estiver liberado na conta, o comando mostra um link e fica esperando: lemos o link e paramos.
        val (code, out) = run(exe, listOf("funnel", "--bg", "http://127.0.0.1:$port"), 25)
        approvalUrl(out)?.let { return FunnelResult.NeedsApproval(it) }
        return if (code == 0) FunnelResult.Ok else FunnelResult.Failed(out.trim().ifEmpty { "tailscale funnel terminou com código $code" })
    }

    override fun disableFunnel() {
        val exe = exe ?: return
        run(exe, listOf("funnel", "--https=443", "off"), 15)
    }

    override fun login(): String? {
        val exe = exe ?: return null
        val (_, out) = run(exe, listOf("login"), 20)
        return approvalUrl(out)
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val URL = Regex("""https://login\.tailscale\.com/\S+""")

        fun find(): Path? {
            val candidates = buildList {
                System.getenv("ProgramFiles")?.let { add(Paths.get(it, "Tailscale", "tailscale.exe")) }
                System.getenv("ProgramFiles(x86)")?.let { add(Paths.get(it, "Tailscale", "tailscale.exe")) }
                System.getenv("PATH")?.split(java.io.File.pathSeparator)?.forEach { add(Paths.get(it, "tailscale.exe")) }
            }
            return candidates.firstOrNull { runCatching { Files.isRegularFile(it) }.getOrDefault(false) }
        }

        fun approvalUrl(output: String): String? = URL.find(output)?.value

        fun parseStatus(text: String): TailscaleStatus = runCatching {
            val root = json.parseToJsonElement(text).jsonObject
            val self = root["Self"] as? JsonObject
            TailscaleStatus(
                installed = true,
                backend = root["BackendState"]?.jsonPrimitive?.contentOrNull,
                dnsName = self?.get("DNSName")?.jsonPrimitive?.contentOrNull?.trimEnd('.')?.takeIf { it.isNotBlank() },
            )
        }.getOrElse { TailscaleStatus(installed = true, error = "Resposta inesperada do Tailscale") }

        /** Destino publicado na 443 com Funnel ligado, ou null. */
        fun parseFunnelTarget(text: String, dnsName: String?): String? = runCatching {
            if (dnsName == null) return null
            val root = json.parseToJsonElement(text).jsonObject
            val key = "$dnsName:443"
            val allowed = (root["AllowFunnel"] as? JsonObject)?.get(key)?.jsonPrimitive?.booleanOrNull == true
            if (!allowed) return null
            val handlers = ((root["Web"] as? JsonObject)?.get(key) as? JsonObject)?.get("Handlers") as? JsonObject
            (handlers?.get("/") as? JsonObject)?.get("Proxy")?.jsonPrimitive?.contentOrNull
        }.getOrNull()

        /** Executa o CLI com prazo; devolve (código de saída, saída combinada). */
        private fun run(exe: Path, args: List<String>, timeoutSeconds: Long): Pair<Int, String> {
            val p = ProcessBuilder(listOf(exe.toString()) + args).redirectErrorStream(true).start()
            val out = StringBuffer()
            val reader = thread(isDaemon = true) { runCatching { p.inputStream.bufferedReader().forEachLine { out.appendLine(it) } } }
            val finished = p.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) p.destroyForcibly()
            reader.join(2000)
            return (if (finished) p.exitValue() else -1) to out.toString()
        }
    }
}
