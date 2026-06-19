package model

data class DeviceInfo(
    val status: String,
    val serialNumber: String,
    val model: String = "Unknown",
    val androidVersion: String = "Unknown"
)
