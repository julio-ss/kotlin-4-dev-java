package viewmodel

import adb.AdbManager
import data.FlagRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import model.DeviceInfo
import model.DeviceResult
import model.ExecutionSummary
import model.FlagItem
import model.LogEntry
import model.LogType
import model.Screen

class MainViewModel {
    private val adbManager = AdbManager()
    private val flagRepository = FlagRepository()
    private val scope = CoroutineScope(Dispatchers.Default + Job())

    val logs: StateFlow<List<LogEntry>> = adbManager.logs

    private val _flags = MutableStateFlow<List<FlagItem>>(flagRepository.loadFlags())
    val flags: StateFlow<List<FlagItem>> = _flags

    private val _currentScreen = MutableStateFlow(Screen.MAIN)
    val currentScreen: StateFlow<Screen> = _currentScreen

    private val _connectedDevices = MutableStateFlow<List<DeviceInfo>>(emptyList())
    val connectedDevices: StateFlow<List<DeviceInfo>> = _connectedDevices

    private val _isExecuting = MutableStateFlow(false)
    val isExecuting: StateFlow<Boolean> = _isExecuting

    private val _progress = MutableStateFlow(0)
    val progress: StateFlow<Int> = _progress

    private val _executionSummary = MutableStateFlow<ExecutionSummary?>(null)
    val executionSummary: StateFlow<ExecutionSummary?> = _executionSummary

    private val _selectedCount = MutableStateFlow(0)
    val selectedCount: StateFlow<Int> = _selectedCount

    init {
        scope.launch { startDevicePolling() }
    }

    // ─── Navigation ──────────────────────────────────────────────────────────

    fun navigateToEditor() { _currentScreen.value = Screen.FLAG_EDITOR }
    fun navigateToMain()   { _currentScreen.value = Screen.MAIN }

    // ─── Device management ───────────────────────────────────────────────────

    fun refreshDevices() {
        scope.launch {
            try {
                val devices = adbManager.getConnectedDevices()
                _connectedDevices.value = devices
                adbManager.addLog(
                    if (devices.isNotEmpty()) "${devices.size} device(s): ${devices.joinToString { it.serialNumber }}"
                    else "No devices found",
                    if (devices.isNotEmpty()) LogType.INFO else LogType.WARNING
                )
            } catch (e: Exception) {
                adbManager.addLog("Refresh failed: ${e.message}", LogType.ERROR)
            }
        }
    }

    private suspend fun startDevicePolling() {
        while (true) {
            try {
                _connectedDevices.value = adbManager.getConnectedDevices()
            } catch (_: Exception) {
                _connectedDevices.value = emptyList()
            }
            delay(2000)
        }
    }

    // ─── Flag management ─────────────────────────────────────────────────────

    fun toggleFlag(flagId: String) {
        _flags.value = _flags.value.map { if (it.id == flagId) it.copy(isSelected = !it.isSelected) else it }
        updateSelectedCount()
    }

    fun selectAll() {
        _flags.value = _flags.value.map { it.copy(isSelected = true) }
        updateSelectedCount()
    }

    fun clearAll() {
        _flags.value = _flags.value.map { it.copy(isSelected = false) }
        updateSelectedCount()
    }

    fun addFlag(name: String, description: String, command: String) {
        _flags.value = _flags.value + FlagItem(
            id = flagRepository.generateId(),
            name = name,
            description = description,
            command = command
        )
        updateSelectedCount()
        persistFlags()
    }

    fun updateFlag(id: String, name: String, description: String, command: String) {
        _flags.value = _flags.value.map { flag ->
            if (flag.id == id) flag.copy(name = name, description = description, command = command) else flag
        }
        persistFlags()
    }

    fun deleteFlag(id: String) {
        _flags.value = _flags.value.filter { it.id != id }
        updateSelectedCount()
        persistFlags()
    }

    private fun updateSelectedCount() {
        _selectedCount.value = _flags.value.count { it.isSelected }
    }

    private fun persistFlags() {
        flagRepository.saveFlags(_flags.value)
    }

    // ─── Execution ───────────────────────────────────────────────────────────

    fun clearLogs() { adbManager.clearLogs() }

    fun executeSelectedFlags() {
        val devices = _connectedDevices.value
        val selectedFlags = _flags.value.filter { it.isSelected }

        if (_isExecuting.value) return

        if (devices.isEmpty()) {
            adbManager.addLog("No device connected", LogType.WARNING)
            return
        }
        if (selectedFlags.isEmpty()) {
            adbManager.addLog("No flags selected for execution", LogType.WARNING)
            return
        }

        scope.launch {
            _isExecuting.value = true
            _executionSummary.value = null
            _progress.value = 0
            adbManager.clearLogs()

            val globalStart = System.currentTimeMillis()
            val totalSteps = devices.size * selectedFlags.size
            var stepsDone = 0
            var globalSuccess = 0
            var globalFailure = 0
            val deviceResults = mutableListOf<DeviceResult>()

            adbManager.addLog("▶ ${selectedFlags.size} flag(s) → ${devices.size} device(s)", LogType.INFO)
            adbManager.addLog("", LogType.INFO)

            for (device in devices) {
                val deviceStart = System.currentTimeMillis()
                var devSuccess = 0
                var devFailure = 0

                adbManager.addLog("┌──────────────────────────────────────────", LogType.INFO)
                adbManager.addLog("│ Device: ${device.serialNumber}  [${device.model}]", LogType.INFO)
                adbManager.addLog("└──────────────────────────────────────────", LogType.INFO)

                for (flag in selectedFlags) {
                    val result = adbManager.executeAdbCommand(device.serialNumber, flag.name, flag.command)
                    if (result.success) devSuccess++ else devFailure++
                    stepsDone++
                    _progress.value = (stepsDone * 100) / totalSteps
                    delay(80)
                }

                val deviceSec = (System.currentTimeMillis() - deviceStart) / 1000
                globalSuccess += devSuccess
                globalFailure += devFailure

                deviceResults.add(DeviceResult(
                    serialNumber = device.serialNumber,
                    model = device.model,
                    successCount = devSuccess,
                    failureCount = devFailure,
                    timeSeconds = deviceSec
                ))

                // Per-device result line
                val statusColor = if (devFailure == 0) LogType.SUCCESS else if (devSuccess == 0) LogType.ERROR else LogType.WARNING
                adbManager.addLog(
                    "  ${device.serialNumber} — ✓ $devSuccess  ✗ $devFailure  ⏱ ${deviceSec}s",
                    statusColor
                )
                adbManager.addLog("", LogType.INFO)
            }

            val totalSec = (System.currentTimeMillis() - globalStart) / 1000

            // Final summary block
            adbManager.addLog("╔══════════════════════════════════════════╗", LogType.INFO)
            adbManager.addLog("║  FINAL SUMMARY                           ║", LogType.INFO)
            adbManager.addLog("╠══════════════════════════════════════════╣", LogType.INFO)
            for (r in deviceResults) {
                val line = "║  ${r.serialNumber.take(16).padEnd(16)}  ✓${r.successCount.toString().padStart(3)}  ✗${r.failureCount.toString().padStart(3)}  ${r.timeSeconds}s"
                adbManager.addLog(line.padEnd(43) + "║", if (r.failureCount == 0) LogType.SUCCESS else LogType.WARNING)
            }
            adbManager.addLog("╠══════════════════════════════════════════╣", LogType.INFO)
            adbManager.addLog("║  Total  ✓ $globalSuccess  ✗ $globalFailure  ⏱ ${totalSec}s".padEnd(43) + "║", LogType.INFO)
            adbManager.addLog("╚══════════════════════════════════════════╝", LogType.INFO)

            _executionSummary.value = ExecutionSummary(
                totalCommands = globalSuccess + globalFailure,
                successCount = globalSuccess,
                failureCount = globalFailure,
                totalTimeSeconds = totalSec,
                deviceResults = deviceResults
            )

            _isExecuting.value = false
        }
    }

    fun dispose() {
        scope.launch { adbManager.clearLogs() }
    }
}
