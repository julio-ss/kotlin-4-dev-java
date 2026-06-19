import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*

fun main() = application {

    Window(onCloseRequest = ::exitApplication, title = "Serial Tester") {

        val serialManager = remember { SerialManager() }

        var ports by remember { mutableStateOf(serialManager.listPorts()) }
        var selectedPort by remember { mutableStateOf("") }
        var baudRate by remember { mutableStateOf("115200") }
        var logText by remember { mutableStateOf("") }
        var inputText by remember { mutableStateOf("") }
        var isHexMode by remember { mutableStateOf(true) }

        val scope = rememberCoroutineScope()

        fun appendLog(text: String) {
            val time = SimpleDateFormat("HH:mm:ss").format(Date())
            logText += "[$time] $text\n"
        }

        LaunchedEffect(serialManager.isOpen()) {
            if (serialManager.isOpen()) {
                scope.launch(Dispatchers.IO) {
                    while (serialManager.isOpen()) {
                        val data = serialManager.readAvailable()
                        if (data != null) {
                            val hex = data.joinToString(" ") {
                                "%02X".format(it)
                            }
                            appendLog("RX: $hex")
                        }
                        delay(50)
                    }
                }
            }
        }

        MaterialTheme {

            Column(
                modifier = Modifier.padding(16.dp)
            ) {

                Row {

                    Button(onClick = {
                        ports = serialManager.listPorts()
                    }) {
                        Text("Atualizar Portas")
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    DropdownMenuBox(
                        ports,
                        selectedPort
                    ) {
                        selectedPort = it
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row {
                    OutlinedTextField(
                        value = baudRate,
                        onValueChange = { baudRate = it },
                        label = { Text("BaudRate") }
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Button(onClick = {
                        if (!serialManager.isOpen()) {
                            val ok = serialManager.openPort(
                                selectedPort,
                                baudRate.toInt(),
                                8,
                                1,
                                0
                            )
                            appendLog("Open Port: $ok")
                        } else {
                            serialManager.closePort()
                            appendLog("Port Closed")
                        }
                    }) {
                        Text(if (!serialManager.isOpen()) "Abrir" else "Fechar")
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        label = { Text("Enviar") },
                        modifier = Modifier.weight(1f)
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Button(onClick = {
                        if (serialManager.isOpen()) {
                            if (isHexMode) {
                                serialManager.sendHex(inputText)
                                appendLog("TX HEX: $inputText")
                            } else {
                                serialManager.sendAscii(inputText)
                                appendLog("TX ASCII: $inputText")
                            }
                        }
                    }) {
                        Text("Enviar")
                    }
                }

                Row {
                    Checkbox(
                        checked = isHexMode,
                        onCheckedChange = { isHexMode = it }
                    )
                    Text("Modo HEX")
                }

                Spacer(modifier = Modifier.height(12.dp))

                Button(onClick = {
                    logText = ""
                }) {
                    Text("Limpar Log")
                }

                Spacer(modifier = Modifier.height(12.dp))

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(logText)
                }
            }
        }
    }
}

@Composable
fun DropdownMenuBox(
    items: List<String>,
    selected: String,
    onSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        Button(onClick = { expanded = true }) {
            Text(if (selected.isEmpty()) "Selecionar Porta" else selected)
        }

        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach {
                DropdownMenuItem(onClick = {
                    onSelected(it)
                    expanded = false
                }) {
                    Text(it)
                }
            }
        }
    }
}