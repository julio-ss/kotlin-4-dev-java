package br.jss.filezire.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import br.jss.filezire.client.AppController
import br.jss.filezire.client.Route
import br.jss.filezire.client.platform.WindowsIntegration
import br.jss.filezire.client.transfer.TransferItem
import br.jss.filezire.client.transfer.TransferKind
import br.jss.filezire.client.transfer.TransferStatus
import br.jss.filezire.client.userMessage
import br.jss.filezire.shared.dto.NotificationDto
import br.jss.filezire.shared.dto.NotificationKind
import kotlinx.coroutines.launch
import java.io.File

// ---------- transferências ----------

@Composable
fun TransfersScreen(app: AppController) {
    val manager = app.transfers ?: return
    val items by manager.items.collectAsState()
    val speeds by manager.speeds.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Transferências", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            if (items.any { it.status == TransferStatus.DONE }) OutlinedButton(onClick = manager::clearFinished) { Text("Limpar concluídas") }
        }
        Text(
            "Envios e downloads continuam se a conexão cair e são retomados ao reabrir o FileZire.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        )
        for (kind in listOf(TransferKind.UPLOAD, TransferKind.DOWNLOAD)) {
            val list = items.filter { it.kind == kind }.sortedBy { it.status == TransferStatus.DONE }
            Section(if (kind == TransferKind.UPLOAD) "Envios (${list.size})" else "Downloads (${list.size})") {
                if (list.isEmpty()) Text("Nada por aqui.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                list.forEachIndexed { i, t ->
                    if (i > 0) HorizontalDivider()
                    TransferRow(app, t, speeds[t.id] ?: 0)
                }
            }
        }
    }
}

@Composable
private fun TransferRow(app: AppController, t: TransferItem, speed: Long) {
    val manager = app.transfers ?: return
    Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.fileName, style = MaterialTheme.typography.bodyMedium)
                Text(t.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when (t.status) {
                TransferStatus.RUNNING, TransferStatus.QUEUED -> TextButton(onClick = { manager.pause(t.id) }) { Text("Pausar") }
                TransferStatus.PAUSED, TransferStatus.FAILED -> TextButton(onClick = { manager.resume(t.id) }) { Text(if (t.status == TransferStatus.FAILED) "Tentar de novo" else "Retomar") }
                TransferStatus.DONE -> if (t.kind == TransferKind.DOWNLOAD) TextButton(onClick = { WindowsIntegration.openFolder(File(t.localPath)) }) { Text("Mostrar na pasta") }
            }
            if (t.status != TransferStatus.RUNNING) TextButton(onClick = { manager.remove(t.id) }) { Text(if (t.status == TransferStatus.DONE) "Remover" else "Cancelar") }
            if (t.versionId != null) TextButton(onClick = { app.navigate(Route.Version(t.versionId)) }) { Text("Versão") }
        }
        if (t.status != TransferStatus.DONE) LinearProgressIndicator(
            progress = { if (t.size == 0L) 0f else (t.transferred.toFloat() / t.size).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = if (t.status == TransferStatus.FAILED) Palette.Brick else Palette.Teal,
        )
        val status = when (t.status) {
            TransferStatus.QUEUED -> "Na fila"
            TransferStatus.RUNNING -> buildString {
                append("${formatBytes(t.transferred)} de ${formatBytes(t.size)}")
                if (speed > 0) append(" · ${formatBytes(speed)}/s · resta ${formatEta(t.size - t.transferred, speed)}")
                t.message?.let { append(" · $it") }
            }
            TransferStatus.PAUSED -> "Pausado em ${formatBytes(t.transferred)} de ${formatBytes(t.size)}"
            TransferStatus.DONE -> "Concluído · ${formatBytes(t.size)}" + if (t.kind == TransferKind.DOWNLOAD) " · integridade verificada" else ""
            TransferStatus.FAILED -> "Falhou: ${t.message}"
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = if (t.status == TransferStatus.FAILED) Palette.Brick else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------- novidades ----------

@Composable
fun NotificationsScreen(app: AppController) {
    val api = app.api ?: return
    val scope = rememberCoroutineScope()
    var unreadOnly by remember { mutableStateOf(false) }
    val list = rememberLoad(unreadOnly, app.catalogChanged, app.unread) { api.notifications(unreadOnly) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Novidades", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            CheckRow("Só não lidas", unreadOnly, { unreadOnly = it })
            Spacer(Modifier.width(12.dp))
            OutlinedButton(onClick = { scope.launch { runCatching { api.markAllRead() }; app.refreshUnread(); list.reload() } }) { Text("Marcar todas como lidas") }
        }
        Section("Avisos das categorias que você acompanha", trailing = { TextButton(onClick = { app.navigate(Route.Preferences) }) { Text("Escolher categorias") } }) {
            LoadView(list) { items ->
                if (items.isEmpty()) Text("Nenhum aviso.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                items.forEachIndexed { i, n ->
                    if (i > 0) HorizontalDivider()
                    NotificationRow(n) {
                        if (!n.read) scope.launch { runCatching { api.markRead(n.id) }; app.refreshUnread() }
                        app.navigate(Route.Version(n.versionId))
                    }
                }
            }
        }
    }
}

@Composable
fun NotificationRow(n: NotificationDto, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(if (n.read) Color.Transparent else Palette.Amber, CircleShape))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = if (n.read) FontWeight.Normal else FontWeight.SemiBold)) {
                        append(if (n.kind == NotificationKind.PUBLISHED) "Nova versão " else "Descontinuada ")
                        append("${n.productName} ${n.versionNumber}")
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "${n.categoryName} · ${n.actor} · ${formatDate(n.createdAt)}" + (n.reason?.let { " · Motivo: $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ReleaseTypeChip(n.releaseType)
        if (n.kind == NotificationKind.DISCONTINUED) { Spacer(Modifier.width(6.dp)); Chip("⛔", Palette.Brick, Palette.BrickSoft) }
    }
}

// ---------- preferências ----------

@Composable
fun PreferencesScreen(app: AppController) {
    val api = app.api ?: return
    val scope = rememberCoroutineScope()
    val data = rememberLoad(Unit) { api.categories() to api.subscriptions().toSet() }
    var selected by remember { mutableStateOf<Set<String>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Preferências", style = MaterialTheme.typography.headlineSmall)
        Section("Notificações") {
            Text("Escolha os tipos de arquivo sobre os quais você quer ser avisado quando houver nova versão ou descontinuação.", style = MaterialTheme.typography.bodySmall)
            LoadView(data) { (categories, subs) ->
                val current = selected ?: subs
                categories.forEach { c ->
                    CheckRow(c.name, c.id in current, { on -> selected = if (on) current + c.id else current - c.id })
                }
                ErrorBanner(error)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = {
                        error = null; message = null
                        scope.launch {
                            try { api.setSubscriptions(current.toList()); message = "Preferências salvas" } catch (e: Exception) { error = e.userMessage() }
                        }
                    }) { Text("Salvar") }
                    message?.let { Text(it, color = Palette.Teal) }
                }
            }
        }
        Section("Downloads") {
            Labeled("Pasta de destino", app.settings.downloadDir)
            OutlinedButton(onClick = {
                scope.launch { br.jss.filezire.client.platform.NativeFileDialog.openFolder("Pasta de downloads")?.let { d -> app.updateSettings { it.copy(downloadDir = d) } } }
            }) { Text("Alterar pasta") }
        }
        Section("Sistema") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Iniciar com o Windows (minimizado na bandeja)")
                    if (WindowsIntegration.executable == null) Text("Disponível apenas na versão instalada.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(app.settings.startWithWindows, { on ->
                    app.updateSettings { it.copy(startWithWindows = on) }
                    WindowsIntegration.setStartWithWindows(on)
                })
            }
            Labeled("Servidor", app.settings.serverUrl)
            Labeled("Usuário", app.user?.let { "${it.displayName} (${it.login}) · ${roleName(it.role)}" })
            var changing by remember { mutableStateOf(false) }
            OutlinedButton(onClick = { changing = true }) { Text("Alterar minha senha") }
            if (changing) ChangeOwnPasswordDialog(app) { changing = false }
            TextButton(onClick = app::changeServer) { Text("Trocar servidor") }
        }
    }
}

@Composable
private fun ChangeOwnPasswordDialog(app: AppController, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val pw = androidx.compose.ui.text.input.PasswordVisualTransformation()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Alterar minha senha") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(current, { current = it }, label = { Text("Senha atual") }, singleLine = true, visualTransformation = pw)
                androidx.compose.material3.OutlinedTextField(new, { new = it }, label = { Text("Nova senha (mín. 10 caracteres)") }, singleLine = true, visualTransformation = pw)
                androidx.compose.material3.OutlinedTextField(confirm, { confirm = it }, label = { Text("Confirmar nova senha") }, singleLine = true, visualTransformation = pw)
                ErrorBanner(error)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && current.isNotEmpty() && new.isNotEmpty(), onClick = {
                error = when {
                    new.length < 10 -> "A nova senha deve ter pelo menos 10 caracteres"
                    new != confirm -> "A confirmação não confere com a nova senha"
                    else -> null
                }
                if (error == null) {
                    busy = true
                    scope.launch {
                        try { app.changeOwnPassword(current, new); app.notify("Senha alterada"); onClose() } catch (e: Exception) { error = e.userMessage() }
                        busy = false
                    }
                }
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } },
    )
}

fun roleName(r: br.jss.filezire.shared.Role) = when (r) {
    br.jss.filezire.shared.Role.ADMIN -> "Administrador"
    br.jss.filezire.shared.Role.PUBLISHER -> "Publicador"
    br.jss.filezire.shared.Role.READER -> "Leitor"
}

// ---------- busca ----------

@Composable
fun SearchScreen(app: AppController, query: String) {
    val api = app.api ?: return
    val results = rememberLoad(query) { api.search(query) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Busca: \"$query\"", style = MaterialTheme.typography.headlineSmall)
        LoadView(results) { list ->
            Section("${list.size} resultado(s)") {
                if (list.isEmpty()) Text("Nada encontrado. A busca considera nome do produto, nome da versão e o texto do release notes (sem diferenciar acentos).", color = MaterialTheme.colorScheme.onSurfaceVariant)
                list.forEachIndexed { i, r ->
                    if (i > 0) HorizontalDivider()
                    Column(Modifier.fillMaxWidth().clickable { app.navigate(Route.Version(r.versionId)) }.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(r.productName, style = MaterialTheme.typography.titleSmall)
                            MonoText(r.versionNumber, size = 13)
                            ReleaseTypeChip(r.releaseType)
                            StatusChip(r.status)
                            Text("${r.categoryName} · ${formatDate(r.publishedAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (r.snippet.isNotBlank()) Text(highlight(r.snippet), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

/** O servidor marca os termos encontrados com « ». */
private fun highlight(snippet: String) = buildAnnotatedString {
    var rest = snippet.replace(Regex("""(^|\s)[-*] """), "$1• ")
    while (true) {
        val start = rest.indexOf('«')
        val end = rest.indexOf('»', start + 1)
        if (start < 0 || end < 0) { append(rest); break }
        append(rest.substring(0, start))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold, background = Palette.AmberSoft)) { append(rest.substring(start + 1, end)) }
        rest = rest.substring(end + 1)
    }
}
