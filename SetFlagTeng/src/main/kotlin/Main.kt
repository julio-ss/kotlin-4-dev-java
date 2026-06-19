import androidx.compose.material.MaterialTheme
import androidx.compose.material.darkColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import model.Screen
import ui.screens.FlagEditorScreen
import ui.screens.MainScreen
import viewmodel.MainViewModel

@Composable
fun App(viewModel: MainViewModel) {
    val darkColors = darkColors(
        primary = Color(0xFF4CAF50),
        primaryVariant = Color(0xFF388E3C),
        secondary = Color(0xFF03DAC6),
        background = Color(0xFF0D1B2A),
        surface = Color(0xFF1A2332),
        error = Color(0xFFEF5350)
    )

    MaterialTheme(colors = darkColors) {
        val screen = viewModel.currentScreen.collectAsState().value
        when (screen) {
            Screen.MAIN -> MainScreen(viewModel)
            Screen.FLAG_EDITOR -> FlagEditorScreen(viewModel)
        }
    }
}

fun main() = application {
    val viewModel = MainViewModel()
    val version = System.getProperty("app.version", "1.0.1")

    Window(
        onCloseRequest = {
            viewModel.dispose()
            exitApplication()
        },
        title = "Set Flag Teng v$version",
        icon = painterResource("icon.png"),
        resizable = true
    ) {
        App(viewModel)
    }
}
