package br.jss.filezire.client.settings

import br.jss.filezire.client.api.ClientJson
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO
import kotlinx.serialization.Serializable
import java.io.FileInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

@Serializable
data class Settings(
    val serverUrl: String = "",
    /** Certificado (.cer/.pem) da CA interna da empresa, se o servidor usar certificado próprio. */
    val caCertificatePath: String? = null,
    val downloadDir: String = Paths.get(System.getProperty("user.home"), "Downloads", "FileZire").toString(),
    val startWithWindows: Boolean = true,
    val lastLogin: String = "",
)

/** Pasta de dados do cliente: %APPDATA%\FileZire no Windows. */
object AppDirs {
    val root: Path = (System.getenv("APPDATA")?.let { Paths.get(it) } ?: Paths.get(System.getProperty("user.home"), ".config"))
        .resolve("FileZire")
}

class SettingsStore(private val file: Path = AppDirs.root.resolve("settings.json")) {
    fun load(): Settings = runCatching { ClientJson.decodeFromString(Settings.serializer(), Files.readString(file)) }.getOrElse { Settings() }

    fun save(settings: Settings) {
        Files.createDirectories(file.parent)
        val tmp = file.resolveSibling(file.fileName.toString() + ".tmp")
        Files.writeString(tmp, ClientJson.encodeToString(Settings.serializer(), settings))
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}

/** Engine HTTP; com CA interna, confia nela além das CAs padrão do Java. */
fun httpEngine(settings: Settings): HttpClientEngine = CIO.create {
    requestTimeout = 0 // sem limite global: uploads/downloads grandes; timeouts por socket no ApiClient
    settings.caCertificatePath?.takeIf { it.isNotBlank() }?.let { path ->
        https { trustManager = trustManagerWith(Paths.get(path)) }
    }
}

fun trustManagerWith(caFile: Path): X509TrustManager {
    val defaultTm = defaultTrustManager(null)
    val cert = FileInputStream(caFile.toFile()).use { CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate }
    val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null); setCertificateEntry("filezire-ca", cert) }
    val customTm = defaultTrustManager(ks)
    return object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = defaultTm.checkClientTrusted(chain, authType)
        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
            try {
                customTm.checkServerTrusted(chain, authType)
            } catch (_: Exception) {
                defaultTm.checkServerTrusted(chain, authType)
            }
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = defaultTm.acceptedIssuers + customTm.acceptedIssuers
    }
}

private fun defaultTrustManager(ks: KeyStore?): X509TrustManager =
    TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }
        .trustManagers.filterIsInstance<X509TrustManager>().first()
