package br.jss.filezire.host

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.jss.filezire.client.platform.NativeFileDialog
import br.jss.filezire.client.platform.WindowsIntegration
import br.jss.filezire.client.ui.Chip
import br.jss.filezire.client.ui.CopyButton
import br.jss.filezire.client.ui.PasswordField
import br.jss.filezire.client.ui.generateTemporaryPassword
import br.jss.filezire.client.ui.ErrorBanner
import br.jss.filezire.client.ui.MonoText
import br.jss.filezire.client.ui.Palette
import br.jss.filezire.client.ui.Section
import br.jss.filezire.client.ui.formatBytes
import br.jss.filezire.client.userMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun HostScreen(c: HostController) {
    // relógio da tela: atualiza "online há…" e "último acesso"
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(c)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            StatusCard(c, now)
            c.initialAdminPassword?.let { InitialPasswordBanner(it) { c.initialAdminPassword = null } }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    AddressesCard(c)
                    StorageCard(c)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    ActivityCard(c, now)
                    SettingsCard(c)
                }
            }
            LogCard()
        }
    }
}

@Composable
private fun TopBar(c: HostController) {
    Row(
        Modifier.fillMaxWidth().background(Palette.Ink).padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painter = remember(c.server) { HostIconPainter(c.server) }, contentDescription = null, tint = Color.Unspecified, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(12.dp))
        Text("FileZire Servidor", color = Color.White, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
        Spacer(Modifier.weight(1f))
        Text("Fechar a janela mantém o servidor ligado (ícone na bandeja)", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun StatusCard(c: HostController, now: Long) {
    val s = c.server
    val (color, title, detail) = when (s) {
        is ServerState.Online -> Triple(Palette.Teal, "Online", "há ${since(s.since, now)} · porta ${c.settings.port}")
        ServerState.Starting -> Triple(Palette.Amber, "Ligando…", "abrindo o banco de dados e o servidor")
        ServerState.Stopping -> Triple(Palette.Amber, "Desligando…", "encerrando as conexões")
        ServerState.Stopped -> Triple(Palette.Slate, "Desligado", "ninguém consegue acessar o FileZire agora")
        is ServerState.Failed -> Triple(Palette.Brick, "Não ligou", s.message)
    }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp, shadowElevation = 1.dp) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(18.dp).background(color, CircleShape))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, color = color)
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = if (s is ServerState.Failed) Palette.Brick else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when (s) {
                is ServerState.Online -> OutlinedButton(onClick = { c.stop() }) { Text("Desligar servidor") }
                ServerState.Stopped, is ServerState.Failed -> Button(onClick = { c.start() }) { Text(if (s is ServerState.Failed) "Tentar de novo" else "Ligar servidor") }
                else -> {}
            }
        }
    }
}

@Composable
private fun InitialPasswordBanner(password: String, onDismiss: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Palette.AmberSoft, RoundedCornerShape(8.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Administrador criado", color = Palette.Amber, style = MaterialTheme.typography.labelLarge)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Login ", style = MaterialTheme.typography.bodyMedium)
            MonoText("admin", size = 14)
            Text("  ·  senha inicial ", style = MaterialTheme.typography.bodyMedium)
            SelectionContainer { MonoText(password, size = 14) }
            CopyButton(password, "Copiar senha")
        }
        Text("Anote agora: ela não será mostrada de novo. No primeiro acesso pelo FileZire será pedida uma senha definitiva.", style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = onDismiss) { Text("Já anotei") }
    }
}

@Composable
private fun AddressesCard(c: HostController) {
    Section("Endereços para o FileZire") {
        AddressRow("Neste PC", c.localUrl, ok = c.server is ServerState.Online)
        if (c.settings.lanAccess) c.lanAddresses.forEach { ip -> AddressRow("Rede local", "http://$ip:${c.settings.port}", ok = c.server is ServerState.Online) }
        HorizontalDivider()
        Text("Internet (qualquer rede)", style = MaterialTheme.typography.labelLarge)
        when (val p = c.publicAccess) {
            PublicAccess.Off -> Hint("Desativado nas configurações. Só quem está neste PC${if (c.settings.lanAccess) " ou na rede local" else ""} acessa.")
            PublicAccess.Checking -> Hint("Verificando o Tailscale…")
            PublicAccess.NotInstalled -> {
                Hint("Para outras redes acessarem, instale o Tailscale neste PC (gratuito). Os usuários não precisam instalar nada.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { openBrowser("https://tailscale.com/download/windows") }) { Text("Baixar Tailscale") }
                    TextButton(onClick = { c.retryPublic() }) { Text("Já instalei") }
                }
            }
            is PublicAccess.NeedsLogin -> {
                Hint("Entre no Tailscale com sua conta (Microsoft ou Google) para publicar o endereço." + (p.error?.let { "\n$it" } ?: ""))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { c.tailscaleLogin() }) { Text("Entrar no Tailscale") }
                    TextButton(onClick = { c.retryPublic() }) { Text("Verificar de novo") }
                }
            }
            is PublicAccess.NeedsApproval -> {
                Hint("Falta liberar o Funnel na sua conta Tailscale (uma vez só): abra o link, aprove e volte aqui.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { openBrowser(p.url) }) { Text("Liberar Funnel") }
                    TextButton(onClick = { c.retryPublic() }) { Text("Já liberei") }
                }
            }
            is PublicAccess.Publishing -> AddressRow("Publicando…", p.url, ok = null)
            is PublicAccess.Live -> {
                AddressRow("Internet", p.url, ok = p.reachable)
                Hint(
                    when {
                        c.server !is ServerState.Online -> "Endereço reservado, mas o servidor está desligado."
                        p.reachable == false -> "O endereço não respondeu na última verificação."
                        else -> "Passe este endereço aos usuários: no FileZire, em \"Endereço do servidor\"."
                    }
                )
                RenameAddressButton(c, p.url)
            }
            is PublicAccess.Error -> {
                ErrorBanner(p.message)
                TextButton(onClick = { c.retryPublic() }) { Text("Tentar de novo") }
            }
        }
    }
}

@Composable
private fun RenameAddressButton(c: HostController, url: String) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Trocar nome do endereço…") }
    if (open) RenameAddressDialog(c, url) { open = false }
}

@Composable
private fun RenameAddressDialog(c: HostController, url: String, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val host = url.removePrefix("https://")
    val suffix = host.substringAfter('.', "")
    val current = host.substringBefore('.')
    var name by remember { mutableStateOf(if (current == "filezire") current else "filezire") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Nome do endereço") },
        text = {
            Column(Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Troca o nome deste PC no Tailscale, que é a primeira parte do endereço da internet.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    name, { name = it.lowercase().filter { ch -> ch in 'a'..'z' || ch.isDigit() || ch == '-' }.take(63) },
                    label = { Text("Nome") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                )
                MonoText("https://$name.$suffix", size = 13)
                Text(
                    "Quem já usa o endereço atual vai precisar informar o novo no FileZire (tela de entrada, \"Endereço do servidor\").",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Amber,
                )
                ErrorBanner(error)
                if (busy) Text("Aplicando… pode levar até meio minuto.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && isValidHostname(name) && name != current, onClick = {
                scope.launch {
                    busy = true; error = null
                    error = c.renamePublicAddress(name)
                    busy = false
                    if (error == null) onClose()
                }
            }) { Text("Trocar") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Cancelar") } },
    )
}

@Composable
private fun AddressRow(label: String, url: String, ok: Boolean?) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(90.dp))
        SelectionContainer(Modifier.weight(1f)) { MonoText(url, size = 13) }
        when (ok) {
            true -> Chip("respondendo", Palette.Teal, Palette.TealSoft)
            false -> Chip("sem resposta", Palette.Brick, Palette.BrickSoft)
            null -> Chip("verificando", Palette.Slate, Color(0xFFE3E8EE))
        }
        IconButton(onClick = { copyToClipboard(url) }) { Icon(Icons.Outlined.ContentCopy, "Copiar $label") }
    }
}

@Composable
private fun ActivityCard(c: HostController, now: Long) {
    val st = c.stats
    Section("Agora") {
        if (c.server !is ServerState.Online || st == null) { Hint("Servidor desligado."); return@Section }
        Text("Conectados (${st.connected.size})", style = MaterialTheme.typography.labelLarge)
        if (st.connected.isEmpty()) Hint("Ninguém com o FileZire aberto no momento.")
        st.connected.forEach { u ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(Palette.Teal, CircleShape))
                Spacer(Modifier.width(8.dp))
                Text(u.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(u.login + if (u.connections > 1) " · ${u.connections} PCs" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider()
        Metric("Envios em andamento", "${st.uploadsNow}")
        Metric("Downloads em andamento", "${st.downloadsNow}")
        Metric("Envios pausados (retomáveis)", "${st.pendingUploads}")
        Metric("Requisições no último minuto", "${st.requestsLastMinute}")
        Metric("Último acesso", st.lastRequestAt?.let { ago(it, now) } ?: "—")
    }
}

@Composable
private fun StorageCard(c: HostController) {
    val st = c.stats
    val dir = c.settings.storage(c.dirs).toString()
    val scope = rememberCoroutineScope()
    Section("Arquivos") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SelectionContainer(Modifier.weight(1f)) { MonoText(dir, size = 12) }
            IconButton(onClick = { WindowsIntegration.openFolder(File(dir)) }) { Icon(Icons.Outlined.FolderOpen, "Abrir pasta") }
        }
        if (st != null) {
            Metric("Publicados", "${st.blobCount} arquivo(s) · ${formatBytes(st.blobBytes)}")
            Metric("Espaço livre no disco", if (st.freeBytes >= 0) formatBytes(st.freeBytes) else "—")
            Metric("Usuários ativos", "${st.users}")
        }
        OutlinedButton(onClick = {
            scope.launch {
                NativeFileDialog.openFolder("Pasta dos arquivos do FileZire")?.let { d -> c.applyAndRestart { it.copy(storageDir = d) } }
            }
        }) { Text("Trocar pasta…") }
        Hint("Pode ser uma pasta do OneDrive/SharePoint. Trocar a pasta não move os arquivos já publicados: copie o conteúdo antes.")
    }
}

@Composable
private fun SettingsCard(c: HostController) {
    var portText by remember(c.settings.port) { mutableStateOf(c.settings.port.toString()) }
    var resetting by remember { mutableStateOf(false) }
    Section("Configurações") {
        Toggle("Ligar o servidor ao abrir", c.settings.startServerOnLaunch) { v -> c.update { it.copy(startServerOnLaunch = v) } }
        Toggle(
            "Iniciar com o Windows", c.settings.startWithWindows, enabled = StartWithWindows.available,
            note = if (StartWithWindows.available) null else "disponível na versão instalada (MSI)",
        ) { v -> c.update { it.copy(startWithWindows = v) } }
        Toggle("Não deixar o PC suspender enquanto online", c.settings.keepAwake) { v -> c.update { it.copy(keepAwake = v) } }
        Toggle("Publicar na internet (Tailscale Funnel)", c.settings.publicAccess) { v -> c.update { it.copy(publicAccess = v) } }
        Toggle("Aceitar acesso da rede local", c.settings.lanAccess, note = "religa o servidor") { v -> c.applyAndRestart { it.copy(lanAccess = v) } }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(portText, { portText = it.filter(Char::isDigit).take(5) }, label = { Text("Porta") }, singleLine = true, modifier = Modifier.width(120.dp))
            val p = portText.toIntOrNull()
            TextButton(enabled = p != null && p in 1024..65535 && p != c.settings.port, onClick = { c.applyAndRestart { it.copy(port = p!!) } }) { Text("Aplicar") }
        }
        HorizontalDivider()
        OutlinedButton(enabled = c.server is ServerState.Online, onClick = { resetting = true }) { Text("Redefinir senha de um usuário…") }
    }
    if (resetting) ResetPasswordDialog(c) { resetting = false }
}

@Composable
private fun ResetPasswordDialog(c: HostController, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var login by remember { mutableStateOf("admin") }
    var pw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Redefinir senha") },
        text = {
            Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Para quando alguém (inclusive o admin) ficar sem acesso. Desbloqueia a conta, encerra as sessões abertas e fica registrado na auditoria.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(login, { login = it }, label = { Text("Login") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                PasswordField(pw, { pw = it }, "Nova senha (mín. 10 caracteres)", Modifier.fillMaxWidth(), copyable = true)
                if (!done) TextButton(onClick = { pw = generateTemporaryPassword() }) { Text("Gerar senha") }
                ErrorBanner(error)
                if (done) Text("Senha de $login redefinida.", color = Palette.Teal)
            }
        },
        confirmButton = {
            TextButton(enabled = login.isNotBlank() && pw.length >= 10 && !done, onClick = {
                scope.launch {
                    error = null
                    try { c.resetPassword(login, pw); done = true } catch (e: Exception) { error = e.userMessage() }
                }
            }) { Text("Redefinir") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(if (done) "Fechar" else "Cancelar") } },
    )
}

@Composable
private fun LogCard() {
    val lines by LogBuffer.lines.collectAsState()
    var open by remember { mutableStateOf(false) }
    Section("Registro", trailing = { TextButton(onClick = { open = !open }) { Text(if (open) "Ocultar" else "Mostrar") } }) {
        if (!open) { Hint("${lines.size} linha(s) recentes"); return@Section }
        SelectionContainer {
            Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).background(Color(0xFF0F1722), RoundedCornerShape(6.dp)).verticalScroll(rememberScrollState(Int.MAX_VALUE)).padding(10.dp)) {
                lines.takeLast(200).forEach { MonoText(it, color = if (" WARN" in it || " ERROR" in it) Color(0xFFF2B66D) else Color(0xFFCFD8E3), size = 11) }
            }
        }
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, enabled: Boolean = true, note: String? = null, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

private val clock = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

private fun since(t: Instant, now: Long): String {
    val d = Duration.ofMillis((now - t.toEpochMilli()).coerceAtLeast(0))
    return when {
        d.toMinutes() < 1 -> "menos de 1 min"
        d.toHours() < 1 -> "${d.toMinutes()} min"
        d.toDays() < 1 -> "${d.toHours()} h ${d.toMinutesPart()} min"
        else -> "${d.toDays()} d ${d.toHoursPart()} h"
    }
}

private fun ago(t: Instant, now: Long): String {
    val s = (now - t.toEpochMilli()) / 1000
    return if (s < 60) "agora há pouco (${clock.format(t)})" else clock.format(t)
}
