package crypto

object TerminalRegistry {

    private val allowed = setOf(
        "P3-123456",
        "A920-987654"
    )

    fun isAuthorized(terminalId: String) = allowed.contains(terminalId)
}
