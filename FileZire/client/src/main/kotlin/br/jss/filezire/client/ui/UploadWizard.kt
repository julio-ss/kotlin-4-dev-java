package br.jss.filezire.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import br.jss.filezire.client.AppController
import br.jss.filezire.client.Route
import br.jss.filezire.client.api.ApiFailure
import br.jss.filezire.client.transfer.FileHasher
import br.jss.filezire.client.transfer.TransferKind
import br.jss.filezire.client.transfer.TransferStatus
import br.jss.filezire.client.userMessage
import br.jss.filezire.shared.ConflictType
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.FileRole
import br.jss.filezire.shared.dto.CreateVersionRequest
import br.jss.filezire.shared.dto.DuplicateConflict
import br.jss.filezire.shared.dto.FileDescriptor
import br.jss.filezire.shared.dto.ReleaseNotesDto
import br.jss.filezire.shared.dto.ReservationDto
import br.jss.filezire.shared.dto.VersionDetailDto
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.nio.file.Files
import java.nio.file.Paths

/** Arquivo local escolhido no assistente; o hash é calculado em segundo plano. */
class LocalFile(val path: String, val role: FileRole) {
    val name: String = Paths.get(path).fileName.toString()
    val size: Long = Files.size(Paths.get(path))
    var sha256 by mutableStateOf<String?>(null)
    var hashed by mutableStateOf(0L)
    var error by mutableStateOf<String?>(null)
    var job: Job? = null
    fun descriptor() = FileDescriptor(name, sha256!!, size, role)
}

private val steps = listOf("Versão e arquivos", "Duplicidade", "Release notes", "Revisão", "Envio e publicação")

@Composable
fun UploadWizardScreen(
    app: AppController,
    productId: String,
    draftVersionId: String?,
    /** Dentro de "Adicionar arquivo" da categoria: o cabeçalho fica por conta da tela de fora. */
    embedded: Boolean = false,
    onStepChange: (Int) -> Unit = {},
) {
    val api = app.api ?: return
    val data = rememberLoad(productId) {
        val product = api.product(productId)
        val category = api.categories().first { it.id == product.categoryId }
        product to category
    }
    LoadView(data) { (product, category) ->
        // Rascunho existente: vai direto para o envio.
        var step by remember { mutableStateOf(if (draftVersionId != null) 4 else 0) }
        var versionId by remember { mutableStateOf(draftVersionId) }
        var number by remember { mutableStateOf("") }
        var releaseType by remember { mutableStateOf<br.jss.filezire.shared.ReleaseType?>(null) }
        val files = remember { mutableStateListOf<LocalFile>() }
        var conflicts by remember { mutableStateOf<List<DuplicateConflict>>(emptyList()) }
        var reservationOn by remember { mutableStateOf(false) }
        var reservationNote by remember { mutableStateOf("") }
        var notes by remember { mutableStateOf(ReleaseNotesDto()) }
        var error by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(step) { onStepChange(step) }

        fun run(block: suspend () -> Unit) {
            busy = true; error = null
            scope.launch {
                try { block() } catch (e: ApiFailure) {
                    if (e.code == ErrorCode.DUPLICATE_CONFLICT) { conflicts = e.error?.conflicts.orEmpty(); step = 1 }
                    error = e.userMessage()
                } catch (e: Exception) { error = e.userMessage() }
                busy = false
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (!embedded) {
                TextButton(onClick = { app.navigate(Route.Product(productId)) }) { Text("← ${category.name} / ${product.name}") }
                Text("Nova versão de ${product.name}", style = MaterialTheme.typography.headlineSmall)
            }
            Stepper(step)
            ErrorBanner(error)

            when (step) {
                0 -> FilesStep(app, number, { number = it }, releaseType, { releaseType = it }, files, onNext = {
                    run {
                        conflicts = api.check(productId, number.trim(), files.map { it.descriptor() }).conflicts
                        reservationOn = false
                        step = 1
                    }
                }, busy)

                1 -> DuplicatesStep(
                    conflicts, reservationOn, { reservationOn = it }, reservationNote, { reservationNote = it },
                    onBack = { step = 0 }, onNext = { step = 2 },
                )

                2 -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Section("Release notes" + if (category.releaseNotesRequired) " (obrigatório em ${category.name})" else " (opcional)") {
                        ReleaseNotesForm(notes, category.releaseNotesRequired) { notes = it }
                    }
                    val missing = category.releaseNotesRequired && notes.news.isBlank() && notes.fixes.isBlank()
                    if (missing) Text("Preencha \"Novidades\" ou \"Correções\" para continuar.", color = Palette.Amber, style = MaterialTheme.typography.bodySmall)
                    NavButtons(onBack = { step = 1 }, nextLabel = "Revisar", nextEnabled = !missing, onNext = { step = 3 })
                }

                3 -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Section("Revisão") {
                        Labeled("Produto", "${category.name} / ${product.name}")
                        Labeled("Versão", number.trim())
                        Labeled("Tipo", releaseType?.let(::releaseTypeName))
                        Labeled("Arquivos", files.joinToString("\n") { "${it.name} (${formatBytes(it.size)})" + if (it.role == FileRole.ATTACHMENT) " · anexo" else "" })
                        if (conflicts.isNotEmpty()) Labeled("Duplicidade com ressalva", reservationNote.trim())
                        HorizontalDivider()
                        ReleaseNotesView(notes)
                    }
                    Text(
                        "Ao confirmar, a versão é criada como rascunho e os arquivos começam a ser enviados. " +
                            "Ela só aparece para os outros usuários depois de publicada.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    NavButtons(onBack = { step = 2 }, nextLabel = if (busy) "Criando…" else "Criar e enviar", nextEnabled = !busy, onNext = {
                        run {
                            val reservation = if (conflicts.isNotEmpty()) ReservationDto(reservationNote.trim()) else null
                            val created = api.createVersion(CreateVersionRequest(productId, number.trim(), files.map { it.descriptor() }, reservation, releaseType = releaseType))
                            api.saveReleaseNotes(created.versionId, notes)
                            val label = "${product.name} ${number.trim()}"
                            created.uploads.filter { it.uploadId != null }.forEach { t ->
                                val local = files.first { it.sha256 == t.sha256 && it.name == t.fileName }
                                app.transfers?.enqueueUpload(label, t.fileName, local.path, t.size, t.sha256, t.uploadId!!, created.versionId)
                            }
                            versionId = created.versionId
                            step = 4
                        }
                    })
                }

                4 -> versionId?.let { id ->
                    SendAndPublishStep(app, id, reservationNote.trim().takeIf { conflicts.isNotEmpty() })
                }
            }
        }
    }
}

@Composable
private fun Stepper(current: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        steps.forEachIndexed { i, label ->
            val color = when {
                i < current -> Palette.Teal
                i == current -> Palette.Ink
                else -> Palette.Line
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${i + 1}", color = Color.White, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.background(color, CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, color = if (i <= current) Palette.Ink else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (i < steps.lastIndex) Text("—", color = Palette.Line)
        }
    }
}

@Composable
private fun NavButtons(onBack: (() -> Unit)?, nextLabel: String, nextEnabled: Boolean, onNext: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onBack != null) OutlinedButton(onClick = onBack) { Text("Voltar") }
        Button(onClick = onNext, enabled = nextEnabled) { Text(nextLabel) }
    }
}

@Composable
private fun FilesStep(
    app: AppController,
    number: String,
    onNumber: (String) -> Unit,
    releaseType: br.jss.filezire.shared.ReleaseType?,
    onReleaseType: (br.jss.filezire.shared.ReleaseType) -> Unit,
    files: MutableList<LocalFile>,
    onNext: () -> Unit,
    busy: Boolean,
) {
    val scope = rememberCoroutineScope()
    fun add(paths: List<String>, role: FileRole) {
        paths.filter { p -> files.none { it.path == p } }.forEach { p ->
            val f = runCatching { LocalFile(p, role) }.getOrNull() ?: return@forEach
            files += f
            f.job = scope.launch {
                try { f.sha256 = FileHasher.sha256(Paths.get(p)) { f.hashed = it } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { f.error = e.userMessage() }
            }
        }
    }
    val ready = number.isNotBlank() && releaseType != null && files.any { it.role == FileRole.MAIN } && files.all { it.sha256 != null }

    Section("Versão e arquivos") {
        OutlinedTextField(
            number, onNumber, label = { Text("Nome da versão") }, singleLine = true, modifier = Modifier.width(420.dp),
            supportingText = { Text("ex.: 2.4.0, Rev. B ou Manual de instalação 2026") },
        )
        // Sem valor pré-marcado: quem publica precisa dizer, conscientemente, se é Produção ou Teste.
        Text("Tipo da versão", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            br.jss.filezire.shared.ReleaseType.entries.forEach { t ->
                Row(
                    Modifier.selectable(selected = releaseType == t, role = androidx.compose.ui.semantics.Role.RadioButton) { onReleaseType(t) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.RadioButton(selected = releaseType == t, onClick = null)
                    Spacer(Modifier.width(6.dp))
                    Text(if (t == br.jss.filezire.shared.ReleaseType.PRODUCTION) "Produção — liberada para uso em campo" else "Teste — homologação, não usar em campo")
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { scope.launch { add(app.filePicker("Arquivo(s) principal(is)", true), FileRole.MAIN) } }) { Text("Adicionar arquivo principal") }
            OutlinedButton(onClick = { scope.launch { add(app.filePicker("Anexos (manuais, documentação)", true), FileRole.ATTACHMENT) } }) { Text("Adicionar anexo") }
        }
        if (files.isEmpty()) Text("Adicione pelo menos um arquivo principal (imagem, SDK, pacote, PDF…).", color = MaterialTheme.colorScheme.onSurfaceVariant)
        files.toList().forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(f.name + if (f.role == FileRole.ATTACHMENT) "  · anexo" else "", style = MaterialTheme.typography.bodyMedium)
                    when {
                        f.error != null -> Text(f.error!!, color = Palette.Brick, style = MaterialTheme.typography.bodySmall)
                        f.sha256 == null -> {
                            Text("Calculando SHA-256… ${formatBytes(f.hashed)} de ${formatBytes(f.size)}", style = MaterialTheme.typography.bodySmall)
                            LinearProgressIndicator(progress = { if (f.size == 0L) 1f else f.hashed.toFloat() / f.size }, modifier = Modifier.width(320.dp))
                        }
                        else -> Row {
                            Text(formatBytes(f.size) + " · ", style = MaterialTheme.typography.bodySmall)
                            MonoText(f.sha256!!.take(24) + "…", color = MaterialTheme.colorScheme.onSurfaceVariant, size = 11)
                        }
                    }
                }
                IconButton(onClick = { f.job?.cancel(); files.remove(f) }) { Icon(Icons.Outlined.Close, "Remover") }
            }
        }
        NavButtons(null, if (busy) "Verificando…" else "Verificar duplicidade", ready && !busy, onNext)
    }
}

@Composable
private fun DuplicatesStep(
    conflicts: List<DuplicateConflict>,
    reservationOn: Boolean, onReservation: (Boolean) -> Unit,
    note: String, onNote: (String) -> Unit,
    onBack: () -> Unit, onNext: () -> Unit,
) {
    if (conflicts.isEmpty()) {
        Section("Duplicidade") {
            Text("✓ Nenhuma duplicidade encontrada: o nome da versão e o conteúdo dos arquivos são inéditos.", color = Palette.Teal)
            NavButtons(onBack, "Continuar", true, onNext)
        }
        return
    }
    Section("Duplicidade encontrada") {
        conflicts.forEach { c ->
            val text = when (c.type) {
                ConflictType.NUMBER -> "Já existe uma versão com o nome \"${c.versionNumber}\" em ${c.productName}."
                ConflictType.CONTENT -> "O arquivo \"${c.localFileName}\" é idêntico a \"${c.existingFileName}\" de ${c.productName}, versão \"${c.versionNumber}\"."
            }
            Row(Modifier.fillMaxWidth().background(Palette.AmberSoft, RoundedCornerShape(6.dp)).padding(10.dp)) {
                Text("⚠  $text", style = MaterialTheme.typography.bodyMedium)
            }
        }
        Text(
            "O envio está bloqueado. Se esta duplicidade é intencional (ex.: mesmo pacote reaproveitado em outro produto, " +
                "ou republicação corrigida), marque \"Duplicidade com ressalva\" e explique o motivo. " +
                "A versão ficará identificada com ⚠ e a observação visível para todos.",
            style = MaterialTheme.typography.bodySmall,
        )
        CheckRow("Duplicidade com ressalva", reservationOn, onReservation)
        if (reservationOn) {
            val len = note.trim().length
            SpellTextField(
                note, onNote, label = { Text("Observação (por que publicar mesmo assim)") }, minLines = 3, modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("$len/${ReservationDto.MIN_NOTE_LENGTH} caracteres no mínimo", color = if (len >= ReservationDto.MIN_NOTE_LENGTH) Palette.Teal else Palette.Amber) },
            )
        }
        NavButtons(onBack, "Continuar com ressalva", reservationOn && note.trim().length >= ReservationDto.MIN_NOTE_LENGTH, onNext)
    }
}

@Composable
fun ReleaseNotesForm(notes: ReleaseNotesDto, required: Boolean, onChange: (ReleaseNotesDto) -> Unit) {
    val star = if (required) " *" else ""
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SpellTextField(notes.news, { onChange(notes.copy(news = it)) }, label = { Text("Novidades$star") }, minLines = 3, modifier = Modifier.fillMaxWidth())
        SpellTextField(notes.fixes, { onChange(notes.copy(fixes = it)) }, label = { Text("Correções$star") }, minLines = 3, modifier = Modifier.fillMaxWidth())
        SpellTextField(notes.knownIssues, { onChange(notes.copy(knownIssues = it)) }, label = { Text("Problemas conhecidos") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        SpellTextField(notes.compatibility, { onChange(notes.copy(compatibility = it)) }, label = { Text("Compatibilidade") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        SpellTextField(notes.freeText, { onChange(notes.copy(freeText = it)) }, label = { Text("Observações") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        if (required) Text("* preencha pelo menos um dos dois. Use \"- item\" para listas.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Acompanha o envio do rascunho e libera "Publicar" quando nada mais estiver pendente. */
@Composable
private fun SendAndPublishStep(app: AppController, versionId: String, reservationNote: String?) {
    val api = app.api ?: return
    val scope = rememberCoroutineScope()
    val transfers = app.transfers?.items?.collectAsState()?.value.orEmpty().filter { it.kind == TransferKind.UPLOAD && it.versionId == versionId }
    val doneCount = transfers.count { it.status == TransferStatus.DONE }
    val detail = rememberLoad(versionId, doneCount) { api.version(versionId) }
    var error by remember { mutableStateOf<String?>(null) }
    var needsReservation by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf(reservationNote.orEmpty()) }
    var busy by remember { mutableStateOf(false) }

    LoadView(detail) { v ->
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Section("Envio dos arquivos") {
                if (transfers.isEmpty() && v.pendingUploads.isEmpty()) Text("Todos os arquivos já estão no servidor.", color = Palette.Teal)
                transfers.forEach { t ->
                    Column {
                        Text(t.fileName, style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(progress = { if (t.size == 0L) 1f else t.transferred.toFloat() / t.size }, modifier = Modifier.fillMaxWidth())
                        Text(
                            when (t.status) {
                                TransferStatus.DONE -> "Concluído"
                                TransferStatus.FAILED -> "Falhou: ${t.message}"
                                TransferStatus.PAUSED -> "Pausado"
                                else -> "${formatBytes(t.transferred)} de ${formatBytes(t.size)}" + (t.message?.let { " · $it" } ?: "")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (t.status == TransferStatus.FAILED) Palette.Brick else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                // Pendências sem transferência local (ex.: rascunho criado em outra máquina): pedir o arquivo de novo.
                MissingUploads(app, v, transfers.mapNotNull { it.uploadId }.toSet())
            }

            ErrorBanner(error)
            if (needsReservation) {
                Text("Surgiu uma duplicidade depois da criação do rascunho. Informe a ressalva para publicar.", color = Palette.Amber)
                SpellTextField(note, { note = it }, label = { Text("Observação da ressalva") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            }
            val ready = v.pendingUploads.isEmpty()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    enabled = ready && !busy,
                    onClick = {
                        busy = true; error = null
                        scope.launch {
                            try {
                                val res = note.trim().takeIf { it.length >= ReservationDto.MIN_NOTE_LENGTH }?.let { ReservationDto(it) }
                                api.publish(versionId, res)
                                app.notify("Versão ${v.number} publicada")
                                app.navigate(Route.Version(versionId))
                            } catch (e: ApiFailure) {
                                if (e.code == ErrorCode.DUPLICATE_CONFLICT) needsReservation = true
                                error = e.userMessage()
                            } catch (e: Exception) { error = e.userMessage() }
                            busy = false
                        }
                    },
                ) { Text("Publicar versão") }
                if (!ready) Text("Aguardando o envio de ${v.pendingUploads.size} arquivo(s). Você pode sair desta tela: o envio continua em Transferências.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun MissingUploads(app: AppController, v: VersionDetailDto, tracked: Set<String>) {
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    val missing = v.pendingUploads.filter { it.uploadId != null && it.uploadId !in tracked }
    if (missing.isEmpty()) return
    Text("Arquivos aguardando seleção nesta máquina:", style = MaterialTheme.typography.labelLarge)
    missing.forEach { t ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${t.fileName} (${formatBytes(t.size)})", modifier = Modifier.weight(1f))
            OutlinedButton(onClick = {
                scope.launch {
                    val path = app.filePicker("Selecione ${t.fileName}", false).firstOrNull() ?: return@launch
                    error = null
                    val p = Paths.get(path)
                    val sha = runCatching { if (Files.size(p) == t.size) FileHasher.sha256(p) else null }.getOrNull()
                    if (sha != t.sha256) { error = "O arquivo escolhido não é o mesmo declarado no rascunho (tamanho ou hash diferente)."; return@launch }
                    app.transfers?.enqueueUpload("${v.productName} ${v.number}", t.fileName, path, t.size, t.sha256, t.uploadId!!, v.id)
                }
            }) { Text("Selecionar arquivo") }
        }
    }
    ErrorBanner(error)
}
