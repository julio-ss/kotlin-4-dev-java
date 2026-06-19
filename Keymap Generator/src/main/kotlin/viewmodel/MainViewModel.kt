package viewmodel

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import model.Acquirer
import model.KeyMap
import utils.FileUtils

class MainViewModel {
    val acquirers = mutableStateListOf<Acquirer>()
    val selectedAcquirers = mutableStateListOf<Acquirer>()
    val searchQuery = mutableStateOf("")

    init {
        // Mock inicial (pode ser carregado de arquivo depois)
        acquirers.addAll(
            listOf(
                Acquirer("PagSeguro", listOf(
                    KeyMap("14", 0, 1, "27"),
                    KeyMap("14", 1, 1, "27")
                )),
                Acquirer("Cielo", listOf(
                    KeyMap("12", 0, 3, "45"),
                    KeyMap("12", 1, 3, "45")
                ))
            )
        )
    }

    fun toggleSelection(acquirer: Acquirer) {
        if (selectedAcquirers.contains(acquirer)) {
            selectedAcquirers.remove(acquirer)
        } else {
            selectedAcquirers.add(acquirer)
        }
    }

    fun generateFile(path: String) {
        val allKeyMaps = selectedAcquirers.flatMap { it.keyMaps }
        FileUtils.saveKeyMapsToFile(path, allKeyMaps)
    }
}

