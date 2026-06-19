package model

data class FlagItem(
    val id: String,
    val name: String,
    val description: String,
    val command: String,
    var isSelected: Boolean = false
)
