package crypto

import org.json.JSONObject
import java.util.Base64
import javax.crypto.KeyGenerator

object CryptoService {

    fun generateKeys(terminalId: String): JSONObject {

        return JSONObject().apply {
            put("terminalId", terminalId)
            put("dek", generateKey())
            put("mak", generateKey())
            put("pik", generateKey())
        }
    }

    private fun generateKey(): String {
        val keyGen = KeyGenerator.getInstance("AES")
        keyGen.init(256)
        return Base64.getEncoder().encodeToString(keyGen.generateKey().encoded)
    }
}
