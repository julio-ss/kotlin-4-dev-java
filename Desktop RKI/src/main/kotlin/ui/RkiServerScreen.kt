package ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import log.LogStore
import server.RkiHttpServer

@Composable
fun RkiServerScreen() {

    val endpoint = RkiHttpServer.endpoint
    val clipboard = LocalClipboardManager.current
    var running by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {

        Text("Servidor RKI Desktop", style = MaterialTheme.typography.h5)

        Spacer(Modifier.height(12.dp))

        Text("Endpoint para o app Android:")
        Text(
            endpoint,
            style = MaterialTheme.typography.body1,
            color = MaterialTheme.colors.primary
        )

        Spacer(Modifier.height(8.dp))

        Button(onClick = {
            clipboard.setText(AnnotatedString(endpoint))
        }) {
            Text("Copiar endpoint")
        }

        Spacer(Modifier.height(16.dp))

        Button(
            enabled = !running,
            onClick = {
                RkiHttpServer.start()
                running = true
            }
        ) {
            Text(if (running) "Servidor em execução" else "Iniciar servidor")
        }

        Spacer(Modifier.height(20.dp))

        Text("Logs de conexão Android ⇄ Desktop")

        Divider()

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(top = 8.dp)
        ) {
            items(LogStore.logs) { log ->
                Text(log, style = MaterialTheme.typography.body2)
            }
        }
    }
}
