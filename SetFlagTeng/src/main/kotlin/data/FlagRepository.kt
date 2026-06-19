package data

import model.FlagItem
import java.io.File

class FlagRepository(private val file: File = File("flags_database.json")) {

    fun loadFlags(): List<FlagItem> {
        if (!file.exists()) {
            val defaults = defaultFlags()
            saveFlags(defaults)
            return defaults
        }
        return try {
            val flags = parseFlags(file.readText())
            if (flags.isEmpty()) defaultFlags() else flags
        } catch (e: Exception) {
            defaultFlags()
        }
    }

    fun saveFlags(flags: List<FlagItem>) {
        file.writeText(toJson(flags))
    }

    fun generateId(): String = "flag_${System.currentTimeMillis()}"

    private fun defaultFlags(): List<FlagItem> = listOf(
        FlagItem("flag_1", "Current Flag", "Write Current Flag", "adb shell ft info_w 471 1 1"),
        FlagItem("flag_2", "Bluetooth Flag", "Enable Bluetooth Factory Flag", "adb shell ft info_w 60 1 1"),
        FlagItem("flag_3", "FT Flag", "Enable FT Factory Flag", "adb shell ft info_w 61 1 1"),
        FlagItem("flag_4", "PCBAMMI Flag", "Enable PCBAMMI Factory Flag", "adb shell ft info_w 53 1 1"),
        FlagItem("flag_5", "MMI1 Flag", "Enable MMI1 Factory Flag", "adb shell ft info_w 55 1 1"),
        FlagItem("flag_6", "Aging Test", "Enable Aging Test", "adb shell ft info_w 56 1 1"),
        FlagItem("flag_7", "MMI2 Flag", "Enable MMI2 Factory Flag", "adb shell ft info_w 54 1 1"),
        FlagItem("flag_8", "Coupling Flag", "Enable Coupling Flag", "adb shell ft info_w 62 1 1")
    )

    private fun toJson(flags: List<FlagItem>): String {
        val items = flags.joinToString(",\n") { flag ->
            """  {
    "id": "${escape(flag.id)}",
    "name": "${escape(flag.name)}",
    "description": "${escape(flag.description)}",
    "command": "${escape(flag.command)}"
  }"""
        }
        return "[\n$items\n]\n"
    }

    private fun parseFlags(json: String): List<FlagItem> {
        val result = mutableListOf<FlagItem>()
        val objectRegex = Regex("\\{[^{}]*}")
        objectRegex.findAll(json).forEach { match ->
            val obj = match.value
            val id = extractField(obj, "id")
            val name = extractField(obj, "name")
            val description = extractField(obj, "description") ?: ""
            val command = extractField(obj, "command")
            if (id != null && name != null && command != null) {
                result.add(FlagItem(id, name, description, command))
            }
        }
        return result
    }

    private fun extractField(obj: String, field: String): String? {
        val regex = Regex("\"$field\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val match = regex.find(obj) ?: return null
        return unescape(match.groupValues[1])
    }

    private fun escape(s: String): String = s
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")

    private fun unescape(s: String): String = s
        .replace("\\n", "\n")
        .replace("\\\"", "\"")
        .replace("\\\\", "\\")
}
