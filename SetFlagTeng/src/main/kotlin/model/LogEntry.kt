package model

import java.time.LocalTime
import java.time.format.DateTimeFormatter

enum class LogType {
    INFO, SUCCESS, WARNING, ERROR
}

data class LogEntry(
    val timestamp: LocalTime = LocalTime.now(),
    val message: String,
    val type: LogType = LogType.INFO
) {
    private companion object {
        val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    }

    fun format(): String {
        val typeStr = type.name
        return "[${timestamp.format(timeFormatter)}] $typeStr $message"
    }
}
