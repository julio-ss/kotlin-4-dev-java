package br.jss.filezire.client.api

import com.sun.jna.platform.win32.Crypt32Util
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/** Guarda o refresh token entre execuções (um por servidor). */
interface TokenStore {
    fun save(serverUrl: String, refreshToken: String)
    fun load(serverUrl: String): String?
    fun clear(serverUrl: String)
}

class InMemoryTokenStore : TokenStore {
    private val map = mutableMapOf<String, String>()
    override fun save(serverUrl: String, refreshToken: String) { map[serverUrl] = refreshToken }
    override fun load(serverUrl: String): String? = map[serverUrl]
    override fun clear(serverUrl: String) { map.remove(serverUrl) }
}

/**
 * No Windows o token é cifrado com DPAPI (vinculado ao usuário do Windows): outro usuário
 * ou outra máquina não consegue decifrá-lo. Fora do Windows (só desenvolvimento) fica em texto.
 */
class FileTokenStore(private val dir: Path) : TokenStore {
    private val windows = System.getProperty("os.name").startsWith("Windows")

    override fun save(serverUrl: String, refreshToken: String) {
        Files.createDirectories(dir)
        val bytes = refreshToken.toByteArray()
        Files.write(file(serverUrl), if (windows) Crypt32Util.cryptProtectData(bytes) else bytes)
    }

    override fun load(serverUrl: String): String? {
        val f = file(serverUrl)
        if (!Files.exists(f)) return null
        return runCatching {
            val bytes = Files.readAllBytes(f)
            String(if (windows) Crypt32Util.cryptUnprotectData(bytes) else bytes)
        }.getOrNull()
    }

    override fun clear(serverUrl: String) {
        Files.deleteIfExists(file(serverUrl))
    }

    private fun file(serverUrl: String): Path {
        val id = MessageDigest.getInstance("SHA-256").digest(serverUrl.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
        return dir.resolve("session-$id.bin")
    }
}
