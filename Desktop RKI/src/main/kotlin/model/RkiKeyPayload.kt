package model

class RkiKeyPayload {
    var sessionId: String? = null
    var keys: List<RkiKeyItem>? = null

    class RkiKeyItem {
        var keyType: String? = null // TMK, TPK, TAK
        var keyIndex: Int = 0 // slot no PED
        var wrappedKey: String? = null // HEX
        var kcv: String? = null
    }
}
