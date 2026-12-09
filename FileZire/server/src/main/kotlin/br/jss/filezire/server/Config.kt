package br.jss.filezire.server

import java.nio.file.Path
import java.nio.file.Paths

data class TlsConfig(val keystorePath: Path, val keystorePassword: String, val alias: String)

/** Configuração do servidor, lida de variáveis de ambiente `FILEZIRE_*`. */
data class Config(
    val port: Int,
    val dbUrl: String,
    val dbUser: String,
    val dbPassword: String,
    val storageDir: Path,
    val jwtSecret: String,
    val adminLogin: String,
    val adminPassword: String?,
    val partSize: Long,
    val minFreeBytes: Long,
    val tls: TlsConfig?,
    /** Envios em andamento. Padrão: `<storageDir>/tmp`. Útil quando storageDir é uma pasta sincronizada (OneDrive). */
    val tempDir: Path? = null,
    /** Interface de rede: "0.0.0.0" (todas) ou "127.0.0.1" (só este PC, ex.: atrás de túnel). */
    val host: String = "0.0.0.0",
) {
    companion object {
        const val DEFAULT_PART_SIZE = 8L * 1024 * 1024
        const val DEFAULT_MIN_FREE_BYTES = 5L * 1024 * 1024 * 1024
        const val MIN_JWT_SECRET_BYTES = 32

        fun fromEnv(env: Map<String, String> = System.getenv()): Config {
            fun opt(name: String) = env["FILEZIRE_$name"]?.trim()?.takeIf { it.isNotEmpty() }
            fun req(name: String) = opt(name) ?: throw ConfigException("Variável FILEZIRE_$name não definida")
            fun long(name: String, default: Long) =
                opt(name)?.let { it.toLongOrNull() ?: throw ConfigException("FILEZIRE_$name deve ser um número: '$it'") } ?: default

            val secret = req("JWT_SECRET")
            if (secret.toByteArray().size < MIN_JWT_SECRET_BYTES) {
                throw ConfigException("FILEZIRE_JWT_SECRET deve ter pelo menos $MIN_JWT_SECRET_BYTES bytes")
            }
            val partSize = long("PART_SIZE", DEFAULT_PART_SIZE)
            if (partSize < 1024 * 1024 || partSize > 64L * 1024 * 1024) {
                throw ConfigException("FILEZIRE_PART_SIZE deve estar entre 1 MiB e 64 MiB")
            }
            val tls = opt("TLS_KEYSTORE")?.let {
                TlsConfig(Paths.get(it), req("TLS_KEYSTORE_PASSWORD"), opt("TLS_ALIAS") ?: "filezire")
            }
            return Config(
                port = long("PORT", if (tls != null) 8443 else 8080).toInt(),
                dbUrl = req("DB_URL"),
                dbUser = req("DB_USER"),
                dbPassword = opt("DB_PASSWORD") ?: "",
                storageDir = Paths.get(opt("STORAGE_DIR") ?: "data"),
                jwtSecret = secret,
                adminLogin = opt("ADMIN_LOGIN") ?: "admin",
                adminPassword = opt("ADMIN_PASSWORD"),
                partSize = partSize,
                minFreeBytes = long("MIN_FREE_BYTES", DEFAULT_MIN_FREE_BYTES),
                tls = tls,
                tempDir = opt("TEMP_DIR")?.let { Paths.get(it) },
                host = opt("HOST") ?: "0.0.0.0",
            )
        }
    }
}

class ConfigException(message: String) : RuntimeException(message)
