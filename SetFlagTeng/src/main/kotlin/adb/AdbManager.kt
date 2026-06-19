package adb

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import model.CommandResult
import model.DeviceInfo
import model.LogEntry
import model.LogType
import java.io.File
import java.util.concurrent.TimeUnit

class AdbManager {
    private val _logs = MutableStateFlow<List<LogEntry>>(
        listOf(LogEntry(message = "SetFlagTeng initialized - Ready for execution", type = LogType.INFO))
    )
    val logs: StateFlow<List<LogEntry>> = _logs

    private val adbPath: String = resolveAdbPath()

    private fun resolveAdbPath(): String {
        // 1. Packaged distribution: files from appResources/windows/ land here
        val resourcesDir = System.getProperty("compose.application.resources.dir")
        if (resourcesDir != null) {
            val distAdb = File(resourcesDir, "adb/adb.exe")
            if (distAdb.exists()) return distAdb.absolutePath
        }
        // 2. Development: adb folder at project root
        val localAdb = File("adb/adb/adb.exe")
        if (localAdb.exists()) return localAdb.absolutePath
        // 3. System PATH fallback
        return "adb"
    }

    fun addLog(message: String, type: LogType = LogType.INFO) {
        _logs.value = _logs.value + LogEntry(message = message, type = type)
    }

    fun addLogAsync(message: String, type: LogType = LogType.INFO) = addLog(message, type)

    fun clearLogs() {
        _logs.value = listOf(LogEntry(message = "Console cleared - Ready for new execution", type = LogType.INFO))
    }

    // ─── Device discovery ────────────────────────────────────────────────────

    fun getConnectedDevices(): List<DeviceInfo> {
        return try {
            val result = runProcess(listOf(adbPath, "devices"))
            parseDevices(result.stdout)
        } catch (e: Exception) {
            addLog("Error listing devices: ${e.message}", LogType.ERROR)
            emptyList()
        }
    }

    private fun getDeviceInfo(serialNumber: String): DeviceInfo {
        val model = try {
            runProcess(listOf(adbPath, "-s", serialNumber, "shell", "getprop", "ro.product.model")).stdout.trim()
        } catch (_: Exception) { "" }

        val version = try {
            runProcess(listOf(adbPath, "-s", serialNumber, "shell", "getprop", "ro.build.version.release")).stdout.trim()
        } catch (_: Exception) { "" }

        return DeviceInfo(
            status = "Connected",
            serialNumber = serialNumber,
            model = model.ifEmpty { "Unknown" },
            androidVersion = version.ifEmpty { "Unknown" }
        )
    }

    // ─── Command execution ────────────────────────────────────────────────────

    fun executeAdbCommand(serialNumber: String, flagName: String, command: String): CommandResult {
        val startTime = System.currentTimeMillis()

        addLog("[>] Executing: $flagName", LogType.INFO)
        addLog("[CMD] $command", LogType.INFO)

        val args = buildArgs(command, serialNumber)
        val proc = runProcess(args)
        val elapsed = System.currentTimeMillis() - startTime

        val stdout = proc.stdout.trim()
        val stderr = proc.stderr.trim()
        val exitCode = proc.exitCode

        val isDeviceError = stderr.containsAny(
            "error: device not found",
            "error: device offline",
            "no devices/emulators found",
            "device unauthorized",
            "connection refused"
        )
        val success = exitCode == 0 && !isDeviceError

        // Print stdout
        if (stdout.isNotEmpty()) {
            addLog("[OUTPUT]", LogType.INFO)
            stdout.lines().filter { it.isNotEmpty() }.forEach { addLog("  > $it", LogType.INFO) }
        }

        // Print stderr always — it carries the real ADB error
        if (stderr.isNotEmpty()) {
            val level = if (!success) LogType.ERROR else LogType.WARNING
            addLog("[STDERR]", level)
            stderr.lines().filter { it.isNotEmpty() }.forEach { addLog("  ! $it", level) }
        }

        if (stdout.isEmpty() && stderr.isEmpty() && success) {
            addLog("  > (no output)", LogType.INFO)
        }

        // Final status line
        if (success) {
            addLog("[✓] SUCCESS in ${elapsed}ms", LogType.SUCCESS)
        } else {
            val reason = when {
                exitCode == -1 -> "Timed out"
                isDeviceError  -> stderr.lines().firstOrNull { it.isNotEmpty() } ?: "Device error"
                stderr.isNotEmpty() -> stderr.lines().firstOrNull { it.isNotEmpty() } ?: "Error"
                else -> "Exit code $exitCode"
            }
            addLog("[✗] FAILED in ${elapsed}ms — $reason", LogType.ERROR)
        }

        addLog("", LogType.INFO)

        return CommandResult(
            success = success,
            output = stdout,
            error = stderr,
            exitCode = exitCode,
            executionTime = elapsed
        )
    }

    // ─── Internals ────────────────────────────────────────────────────────────

    private data class ProcessResult(val stdout: String, val stderr: String, val exitCode: Int)

    private fun runProcess(args: List<String>, timeoutSec: Long = 15): ProcessResult {
        val process = ProcessBuilder(args)
            .redirectErrorStream(false)
            .start()

        var stdout = ""
        var stderr = ""

        val outThread = Thread { stdout = process.inputStream.bufferedReader().readText() }.also { it.start() }
        val errThread = Thread { stderr = process.errorStream.bufferedReader().readText() }.also { it.start() }

        val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            outThread.join(1000)
            errThread.join(1000)
            return ProcessResult("", "Command timed out after ${timeoutSec}s", -1)
        }

        outThread.join(2000)
        errThread.join(2000)

        return ProcessResult(stdout, stderr, process.exitValue())
    }

    // Replace leading "adb" with the resolved binary + inject "-s serialNumber"
    // so commands always target the correct device even with multiple connected.
    private fun buildArgs(command: String, serialNumber: String): List<String> {
        val trimmed = command.trim()
        val tokens = trimmed.split("\\s+".toRegex()).filter { it.isNotEmpty() }
        return if (tokens.firstOrNull()?.equals("adb", ignoreCase = true) == true) {
            listOf(adbPath, "-s", serialNumber) + tokens.drop(1)
        } else {
            tokens
        }
    }

    private fun parseDevices(output: String): List<DeviceInfo> {
        return output.lines()
            .drop(1)
            .filter { it.isNotBlank() && !it.contains("List of attached devices") }
            .mapNotNull { line ->
                val parts = line.trim().split("\\s+".toRegex())
                if (parts.size >= 2 && parts[1] == "device") getDeviceInfo(parts[0]) else null
            }
    }

    private fun String.containsAny(vararg substrings: String, ignoreCase: Boolean = true): Boolean =
        substrings.any { this.contains(it, ignoreCase = ignoreCase) }
}
