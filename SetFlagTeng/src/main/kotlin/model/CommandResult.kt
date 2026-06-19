package model

data class CommandResult(
    val success: Boolean,
    val output: String,
    val error: String,
    val exitCode: Int,
    val executionTime: Long
)
