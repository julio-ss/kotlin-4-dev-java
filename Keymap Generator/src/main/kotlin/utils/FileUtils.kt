package utils

import model.KeyMap
import java.io.File

object FileUtils {
    fun saveKeyMapsToFile(filePath: String, keyMaps: List<KeyMap>) {
        val content = keyMaps.joinToString("\n") { it.toFormattedString() }
        File(filePath).writeText(content)
    }
}