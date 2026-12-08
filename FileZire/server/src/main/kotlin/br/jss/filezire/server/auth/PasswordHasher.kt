package br.jss.filezire.server.auth

import org.mindrot.jbcrypt.BCrypt

/** bcrypt. Custo 12 em produção; testes usam custo menor para rodar rápido. */
class PasswordHasher(private val cost: Int = 12) {
    // Hash fixo usado quando o usuário não existe, para o tempo de resposta não revelar logins válidos.
    private val dummyHash: String by lazy { BCrypt.hashpw("dummy-password", BCrypt.gensalt(cost)) }

    fun hash(password: String): String = BCrypt.hashpw(password, BCrypt.gensalt(cost))

    fun verify(password: String, hash: String): Boolean =
        runCatching { BCrypt.checkpw(password, hash) }.getOrDefault(false)

    fun burnTime(password: String) {
        verify(password, dummyHash)
    }
}
