package br.jss.filezire.host

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.util.Base64

/**
 * Pastas do FileZire Servidor. Banco e envios em andamento ficam em %LOCALAPPDATA% (nunca numa pasta
 * sincronizada: o OneDrive corromperia o banco); os arquivos publicados vão para [HostSettings.storageDir].
 */
class HostDirs(val root: Path) {
    val pg: Path get() = root.resolve("pg")
    val uploadTmp: Path get() = root.resolve("upload-tmp")
    val settingsFile: Path get() = root.resolve("settings.json")
    val lockFile: Path get() = root.resolve("instance.lock")
    val defaultStorage: Path get() = root.resolve("arquivos")

    /** Segredo dos tokens: criado uma vez e mantido (trocar desconecta todo mundo). */
    fun jwtSecret(): String {
        val f = root.resolve("jwt.secret")
        if (Files.exists(f)) return Files.readString(f).trim()
        Files.createDirectories(root)
        val secret = Base64.getEncoder().encodeToString(ByteArray(48).also { SecureRandom().nextBytes(it) })
        Files.writeString(f, secret)
        return secret
    }

    companion object {
        val default: HostDirs
            get() = HostDirs(Paths.get(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "FileZire Servidor"))
    }
}

@Serializable
data class HostSettings(
    val port: Int = 18080,
    /** Pasta dos arquivos publicados; null = padrão em %LOCALAPPDATA%. Pode ser uma pasta do OneDrive/SharePoint. */
    val storageDir: String? = null,
    val startServerOnLaunch: Boolean = true,
    val startWithWindows: Boolean = false,
    /** Impede a suspensão do Windows enquanto o servidor está online (a tela ainda pode desligar). */
    val keepAwake: Boolean = true,
    /** Aceita conexões de outros PCs da rede local (senão, só deste PC e do túnel). */
    val lanAccess: Boolean = false,
    /** Publica o servidor na internet pelo Tailscale Funnel. */
    val publicAccess: Boolean = true,
) {
    fun storage(dirs: HostDirs): Path = storageDir?.let { Paths.get(it) } ?: dirs.defaultStorage

    companion object {
        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

        fun load(dirs: HostDirs): HostSettings =
            runCatching { json.decodeFromString(serializer(), Files.readString(dirs.settingsFile)) }.getOrDefault(HostSettings())

        fun save(dirs: HostDirs, s: HostSettings) {
            Files.createDirectories(dirs.root)
            val tmp = dirs.root.resolve("settings.json.tmp")
            Files.writeString(tmp, json.encodeToString(serializer(), s))
            Files.move(tmp, dirs.settingsFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }
}
