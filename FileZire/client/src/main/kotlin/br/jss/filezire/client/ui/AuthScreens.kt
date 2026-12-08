package br.jss.filezire.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import br.jss.filezire.client.AppController
import br.jss.filezire.client.userMessage
import kotlinx.coroutines.launch
import java.awt.FileDialog
import java.awt.Frame

// ---------- carregamento assíncrono ----------

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Err(val message: String) : Load<Nothing>
}

class Loaded<T>(val state: Load<T>, val reload: () -> Unit) {
    val value: T? get() = (state as? Load.Ok<T>)?.value
}

/** Carrega dados e recarrega quando [keys] mudam ou ao chamar reload(). */
@Composable
fun <T> rememberLoad(vararg keys: Any?, block: suspend () -> T): Loaded<T> {
    var counter by remember { mutableStateOf(0) }
    val state by produceState<Load<T>>(Load.Loading, *keys, counter) {
        value = try {
            Load.Ok(block())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Load.Err(e.userMessage())
        }
    }
    return Loaded(state) { counter++ }
}

@Composable
fun <T> LoadView(loaded: Loaded<T>, content: @Composable (T) -> Unit) {
    when (val s = loaded.state) {
        Load.Loading -> Busy()
        is Load.Err -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ErrorBanner(s.message)
            TextButton(onClick = loaded.reload) { Text("Tentar novamente") }
        }
        is Load.Ok -> content(s.value)
    }
}

// ---------- telas ----------

@Composable
private fun AuthFrame(subtitle: String, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Palette.Ink), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(14.dp), modifier = Modifier.width(420.dp)) {
            Column(Modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.Image(AppIconPainter(), null, Modifier.size(40.dp))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("FileZire", style = MaterialTheme.typography.titleLarge)
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                content()
            }
        }
    }
}

@Composable
fun SetupScreen(app: AppController) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(app.settings.serverUrl.ifBlank { "https://" }) }
    var ca by remember { mutableStateOf(app.settings.caCertificatePath.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun submit() {
        busy = true; error = null
        scope.launch { error = app.connect(url, ca); busy = false }
    }
    AuthFrame("Configurar servidor") {
        Text("Informe o endereço do repositório fornecido pelo administrador.", style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(url, { url = it }, label = { Text("Endereço do servidor") }, singleLine = true, modifier = Modifier.fillMaxWidth().onEnter(::submit))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(ca, { ca = it }, label = { Text("Certificado da CA interna (opcional)") }, singleLine = true, modifier = Modifier.weight(1f))
            TextButton(onClick = { chooseFile("Certificado da CA", "*.cer;*.crt;*.pem")?.let { ca = it } }) { Text("Escolher") }
        }
        ErrorBanner(error)
        Button(onClick = ::submit, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Conectando…" else "Conectar") }
    }
}

@Composable
fun LoginScreen(app: AppController) {
    val scope = rememberCoroutineScope()
    var login by remember { mutableStateOf(app.settings.lastLogin) }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        app.tryResume()
        busy = false
    }
    fun submit() {
        if (login.isBlank() || password.isBlank()) return
        busy = true; error = null
        scope.launch {
            try {
                app.login(login.trim(), password)
            } catch (e: Exception) {
                error = e.userMessage()
                password = ""
            }
            busy = false
        }
    }
    AuthFrame(app.settings.serverUrl) {
        OutlinedTextField(login, { login = it }, label = { Text("Login") }, singleLine = true, modifier = Modifier.fillMaxWidth().onEnter(::submit))
        OutlinedTextField(
            password, { password = it }, label = { Text("Senha") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().onEnter(::submit),
        )
        ErrorBanner(error)
        Button(onClick = ::submit, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Entrando…" else "Entrar") }
        TextButton(onClick = app::changeServer) { Text("Trocar servidor") }
    }
}

@Composable
fun ChangePasswordScreen(app: AppController) {
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun submit() {
        error = when {
            new.length < 10 -> "A nova senha deve ter pelo menos 10 caracteres"
            new != confirm -> "A confirmação não confere com a nova senha"
            else -> null
        }
        if (error != null) return
        busy = true
        scope.launch {
            try { app.changePassword(current, new) } catch (e: Exception) { error = e.userMessage() }
            busy = false
        }
    }
    AuthFrame("Troca de senha obrigatória") {
        Text("Olá, ${app.user?.displayName}. Defina uma senha pessoal para continuar.", style = MaterialTheme.typography.bodyMedium)
        val pw = PasswordVisualTransformation()
        OutlinedTextField(current, { current = it }, label = { Text("Senha atual (temporária)") }, singleLine = true, visualTransformation = pw, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(new, { new = it }, label = { Text("Nova senha (mín. 10 caracteres)") }, singleLine = true, visualTransformation = pw, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(confirm, { confirm = it }, label = { Text("Confirmar nova senha") }, singleLine = true, visualTransformation = pw, modifier = Modifier.fillMaxWidth().onEnter(::submit))
        ErrorBanner(error)
        Button(onClick = ::submit, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Salvar e continuar") }
        TextButton(onClick = app::logout) { Text("Sair") }
    }
}

fun Modifier.onEnter(action: () -> Unit) = onPreviewKeyEvent {
    if (it.key == Key.Enter && it.type == androidx.compose.ui.input.key.KeyEventType.KeyUp) { action(); true } else false
}

/** Diálogo nativo do Windows para escolher arquivo(s). */
fun chooseFile(title: String, filter: String? = null, multiple: Boolean = false): String? =
    chooseFiles(title, filter, multiple).firstOrNull()

fun chooseFiles(title: String, filter: String? = null, multiple: Boolean = true): List<String> {
    val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD).apply {
        isMultipleMode = multiple
        filter?.let { file = it }
        isVisible = true
    }
    return dialog.files.map { it.absolutePath }
}

fun chooseDirectory(title: String): String? {
    val chooser = javax.swing.JFileChooser().apply {
        dialogTitle = title
        fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
    }
    return if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) chooser.selectedFile.absolutePath else null
}
