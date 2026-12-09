package br.jss.filezire.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import br.jss.filezire.client.AppController
import br.jss.filezire.client.Route
import br.jss.filezire.client.userMessage
import br.jss.filezire.shared.VersionStatus
import br.jss.filezire.shared.dto.ReleaseNotesDto
import br.jss.filezire.shared.dto.VersionDetailDto
import br.jss.filezire.shared.dto.VersionFileDto
import kotlinx.coroutines.launch
import java.nio.file.Paths

@Composable
fun HomeScreen(app: AppController) {
    val api = app.api ?: return
    val recent = rememberLoad(app.catalogChanged) { api.notifications() }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Olá, ${app.user?.displayName}", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Escolha um produto no catálogo à esquerda, ou use a busca para encontrar versões pelo release notes.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Section("Novidades recentes", trailing = { TextButton(onClick = { app.navigate(Route.Notifications) }) { Text("Ver todas") } }) {
            LoadView(recent) { list ->
                if (list.isEmpty()) Text("Nenhuma novidade. Escolha em Preferências as categorias que quer acompanhar.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                list.take(8).forEach { n -> NotificationRow(n) { app.navigate(Route.Version(n.versionId)) } }
            }
        }
    }
}

@Composable
fun ProductScreen(app: AppController, productId: String) {
    val api = app.api ?: return
    val data = rememberLoad(productId, app.catalogChanged) { api.product(productId) to api.versions(productId) }
    LoadView(data) { (product, versions) ->
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(product.name, style = MaterialTheme.typography.headlineSmall)
                    if (product.description.isNotBlank()) Text(product.description, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (app.canPublish) Button(onClick = { app.navigate(Route.NewVersion(productId)) }) {
                    Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(6.dp)); Text("Nova versão")
                }
            }
            Section("Versões (${versions.size})") {
                if (versions.isEmpty()) Text("Nenhuma versão publicada ainda.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                versions.forEachIndexed { i, v ->
                    if (i > 0) HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth().clickable { app.navigate(Route.Version(v.id)) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        // Nome inteiro, sem quebrar nem cortar: ocupa o espaço que sobrar na linha.
                        MonoText(v.number, Modifier.weight(1f), size = 15)
                        ReleaseTypeChip(v.releaseType)
                        StatusChip(v.status, v.duplicateWithReservation)
                        Text(
                            if (v.status == VersionStatus.DRAFT) "rascunho de ${v.createdBy}" else "${formatDate(v.publishedAt)} · ${v.publishedBy}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun VersionDetailScreen(app: AppController, versionId: String) {
    val api = app.api ?: return
    val scope = rememberCoroutineScope()
    val data = rememberLoad(versionId, app.catalogChanged) { api.version(versionId) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun act(block: suspend () -> Unit) {
        error = null
        scope.launch { try { block(); data.reload() } catch (e: Exception) { error = e.userMessage() } }
    }

    LoadView(data) { v ->
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            TextButton(onClick = { app.navigate(Route.Product(v.productId)) }) { Text("← ${v.categoryName} / ${v.productName}") }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(v.productName, style = MaterialTheme.typography.headlineSmall)
                    MonoText(v.number, size = 20)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ReleaseTypeChip(v.releaseType)
                        StatusChip(v.status, v.reservationNote != null)
                    }
                }
                VersionActions(app, v, onDialog = { dialog = it }, act = ::act)
            }
            ErrorBanner(error)

            if (v.status == VersionStatus.DISCONTINUED) Banner(
                "Versão descontinuada em ${formatDate(v.discontinuedAt)} por ${v.discontinuedBy}",
                "Motivo: ${v.discontinuedReason}", Palette.Brick, Palette.BrickSoft,
            )
            if (v.reservationNote != null) Banner(
                "Duplicidade com ressalva — marcada por ${v.reservationBy} em ${formatDate(v.reservationAt)}",
                v.reservationNote!!, Palette.Amber, Palette.AmberSoft,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                Labeled("Publicada em", if (v.publishedAt != null) "${formatDate(v.publishedAt)} por ${v.publishedBy}" else null)
                Labeled("Criada por", v.createdBy)
            }

            Section("Arquivos (${v.files.size})", trailing = {
                if (v.files.isNotEmpty()) OutlinedButton(onClick = { v.files.forEach { f -> enqueueDownload(app, v, f) } }) { Text("Baixar todos") }
            }) {
                v.files.forEachIndexed { i, f ->
                    if (i > 0) HorizontalDivider()
                    FileRow(f) { enqueueDownload(app, v, f) }
                }
                if (v.pendingUploads.isNotEmpty()) {
                    Text("Envio pendente: ${v.pendingUploads.joinToString { it.fileName }}", color = Palette.Amber, style = MaterialTheme.typography.bodySmall)
                }
            }

            Section(
                "Release notes" + if (v.releaseNotesRevision > 0) " · corrigido ${v.releaseNotesRevision}x" else "",
                trailing = {
                    if (app.isAdmin && v.status != VersionStatus.DRAFT) TextButton(onClick = { dialog = "edit-notes" }) { Text("Corrigir texto") }
                },
            ) { ReleaseNotesView(v.releaseNotes) }

            if (v.releaseNotesRevision > 0) RevisionsSection(app, v.id)
        }

        when (dialog) {
            "discontinue" -> ReasonDialog(
                "Descontinuar ${v.productName} ${v.number}",
                "A versão continuará visível no histórico, marcada como descontinuada. Os assinantes da categoria serão avisados.",
                "Descontinuar", 5, fieldLabel = "Motivo da descontinuação",
                onConfirm = { reason -> dialog = null; act { api.discontinue(v.id, reason) } },
                onDismiss = { dialog = null },
            )
            "release-type" -> {
                val to = if (v.releaseType == br.jss.filezire.shared.ReleaseType.TEST) br.jss.filezire.shared.ReleaseType.PRODUCTION else br.jss.filezire.shared.ReleaseType.TEST
                ReasonDialog(
                    "Marcar ${v.number} como ${releaseTypeName(to)}",
                    "Os arquivos não mudam; só a classificação da versão. A mudança fica registrada na auditoria com o motivo.",
                    "Marcar como ${releaseTypeName(to)}", 5,
                    fieldLabel = if (to == br.jss.filezire.shared.ReleaseType.PRODUCTION) "Motivo (ex.: homologado no lote piloto)" else "Motivo",
                    onConfirm = { reason -> dialog = null; act { api.changeReleaseType(v.id, to, reason) } },
                    onDismiss = { dialog = null },
                )
            }
            "delete" -> ConfirmDialog(
                "Excluir rascunho", "O rascunho ${v.number} e os envios pendentes serão descartados.", "Excluir",
                onConfirm = { dialog = null; act { api.deleteDraft(v.id); app.navigate(Route.Product(v.productId)) } },
                onDismiss = { dialog = null },
            )
            "edit-notes" -> EditNotesDialog(v.releaseNotes, onDismiss = { dialog = null }) { notes, reason ->
                dialog = null
                act { api.saveReleaseNotes(v.id, notes, reason) }
            }
        }
    }
}

@Composable
private fun VersionActions(app: AppController, v: VersionDetailDto, onDialog: (String) -> Unit, act: (suspend () -> Unit) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (v.status == VersionStatus.DRAFT && app.canPublish) {
            Button(onClick = { app.navigate(Route.NewVersion(v.productId, v.id)) }) { Text("Continuar rascunho") }
            OutlinedButton(onClick = { onDialog("delete") }) { Text("Excluir") }
        }
        if (v.status != VersionStatus.DRAFT && app.isAdmin) {
            OutlinedButton(onClick = { onDialog("release-type") }) {
                Text(if (v.releaseType == br.jss.filezire.shared.ReleaseType.TEST) "Marcar como Produção" else "Marcar como Teste")
            }
        }
        if (v.status == VersionStatus.PUBLISHED && app.isAdmin) {
            OutlinedButton(onClick = { onDialog("discontinue") }) { Text("Descontinuar") }
        }
    }
}

@Composable
private fun Banner(title: String, text: String, fg: androidx.compose.ui.graphics.Color, bg: androidx.compose.ui.graphics.Color) {
    Column(
        Modifier.fillMaxWidth()
            .background(bg, RoundedCornerShape(8.dp))
            .border(1.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, color = fg, style = MaterialTheme.typography.labelLarge)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun FileRow(f: VersionFileDto, onDownload: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(f.name, style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatBytes(f.size) + " · SHA-256 ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                MonoText(f.sha256.take(16) + "…", color = MaterialTheme.colorScheme.onSurfaceVariant, size = 11)
                IconButton(onClick = { clipboard.setText(AnnotatedString(f.sha256)) }) { Icon(Icons.Outlined.ContentCopy, "Copiar hash") }
            }
        }
        OutlinedButton(onClick = onDownload) { Icon(Icons.Outlined.Download, null); Spacer(Modifier.width(6.dp)); Text("Baixar") }
    }
}

fun enqueueDownload(app: AppController, v: VersionDetailDto, f: VersionFileDto) {
    val target = Paths.get(app.settings.downloadDir, safe(v.productName), safe(v.number), f.name).toString()
    app.transfers?.enqueueDownload("${v.productName} ${v.number}", f.name, f.id, f.size, f.sha256, target)
    app.notify("Download de ${f.name} adicionado às transferências")
}

private fun safe(s: String) = s.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().trimEnd('.')

@Composable
fun ReleaseNotesView(n: ReleaseNotesDto) {
    val blocks = listOf("Novidades" to n.news, "Correções" to n.fixes, "Problemas conhecidos" to n.knownIssues, "Compatibilidade" to n.compatibility, "Observações" to n.freeText)
        .filter { it.second.isNotBlank() }
    if (blocks.isEmpty()) Text("Sem release notes.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    blocks.forEach { (title, text) ->
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = Palette.Teal)
            MarkdownText(text)
        }
    }
}

/** Markdown simples: listas com "-"/"*", **negrito** é exibido sem marcação. */
@Composable
fun MarkdownText(text: String) {
    text.lines().forEach { line ->
        val t = line.trim()
        when {
            t.startsWith("- ") || t.startsWith("* ") -> Text("•  " + t.drop(2).replace("**", ""), style = MaterialTheme.typography.bodyMedium)
            t.startsWith("#") -> Text(t.trimStart('#', ' '), style = MaterialTheme.typography.titleSmall)
            t.isEmpty() -> Spacer(Modifier.padding(2.dp))
            else -> Text(t.replace("**", ""), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun RevisionsSection(app: AppController, versionId: String) {
    val api = app.api ?: return
    val revs = rememberLoad(versionId) { api.revisions(versionId) }
    var open by remember { mutableStateOf(false) }
    Section("Histórico de correções do release notes", trailing = { TextButton(onClick = { open = !open }) { Text(if (open) "Ocultar" else "Mostrar") } }) {
        if (open) LoadView(revs) { list ->
            list.forEach { r ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                    Text("Revisão ${r.revision} · ${formatDate(r.editedAt)} · ${r.editedBy}", style = MaterialTheme.typography.labelLarge)
                    Text("Motivo: ${r.reason}", style = MaterialTheme.typography.bodySmall)
                    Text("Texto anterior:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ReleaseNotesView(r.previous)
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun EditNotesDialog(initial: ReleaseNotesDto, onDismiss: () -> Unit, onSave: (ReleaseNotesDto, String) -> Unit) {
    var notes by remember { mutableStateOf(initial) }
    var reason by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Corrigir release notes") },
        text = {
            Column(Modifier.width(640.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ReleaseNotesForm(notes, required = false) { notes = it }
                SpellTextField(reason, { reason = it }, label = { Text("Motivo da correção (obrigatório)") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onSave(notes, reason.trim()) }, enabled = reason.trim().length >= 5) { Text("Salvar correção") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
