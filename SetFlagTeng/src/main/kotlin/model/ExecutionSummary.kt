package model

data class DeviceResult(
    val serialNumber: String,
    val model: String,
    val successCount: Int,
    val failureCount: Int,
    val timeSeconds: Long
)

data class ExecutionSummary(
    val totalCommands: Int,
    val successCount: Int,
    val failureCount: Int,
    val totalTimeSeconds: Long,
    val deviceResults: List<DeviceResult> = emptyList()
) {
    val successPercentage: Int
        get() = if (totalCommands > 0) (successCount * 100) / totalCommands else 0
}
