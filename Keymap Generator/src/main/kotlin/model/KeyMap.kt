package model

data class KeyMap(
    val logicalIndex: String, // 2 dígitos
    val keyType: Int,         // 0 = PIN, 1 = DADOS
    val cryptoType: Int,      // 0..3
    val physicalIndex: String // 2 dígitos
) {
    fun toFormattedString(): String {
        return "$logicalIndex$keyType$cryptoType$physicalIndex"
    }
}
