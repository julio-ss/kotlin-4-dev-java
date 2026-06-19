import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import ui.RkiServerScreen


fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "RKI Desktop Server"
    ) {
        RkiServerScreen()
    }
}