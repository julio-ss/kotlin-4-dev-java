package log

import androidx.compose.runtime.mutableStateListOf

object LogStore {

    val logs = mutableStateListOf<String>()

    fun add(message: String) {
        logs.add("[${System.currentTimeMillis()}] $message")
    }
}
