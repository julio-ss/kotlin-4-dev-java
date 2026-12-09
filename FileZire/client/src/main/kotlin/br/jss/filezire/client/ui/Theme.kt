package br.jss.filezire.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.jss.filezire.shared.VersionStatus
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// Direção visual: ferramenta técnica de repositório — tinta azul-ardósia, acento verde-petróleo,
// âmbar para ressalvas e vermelho tijolo para descontinuadas. Números de versão e hashes em monoespaçada.
object Palette {
    val Ink = Color(0xFF16202E)
    val Slate = Color(0xFF3B4A5E)
    val Mist = Color(0xFFF3F5F8)
    val Line = Color(0xFFD9DEE6)
    val Teal = Color(0xFF0E7C74)
    val TealSoft = Color(0xFFD7F0EC)
    val Amber = Color(0xFFB7791F)
    val AmberSoft = Color(0xFFFBEFD9)
    val Brick = Color(0xFFB4412F)
    val BrickSoft = Color(0xFFF8E0DA)
    val Draft = Color(0xFF6B5FB5)
    val DraftSoft = Color(0xFFE8E5F7)
    val Prod = Color(0xFF1F4E9C)
    val ProdSoft = Color(0xFFDDE7F7)
    val Test = Color(0xFF9A4D12)
    val TestSoft = Color(0xFFF6E3D3)
}

private val colors = lightColorScheme(
    primary = Palette.Teal,
    onPrimary = Color.White,
    primaryContainer = Palette.TealSoft,
    onPrimaryContainer = Palette.Ink,
    secondary = Palette.Slate,
    secondaryContainer = Color(0xFFE3E8EE),
    onSecondaryContainer = Palette.Ink,
    // tons neutros para diálogos, menus e campos (o padrão do Material é lilás)
    surfaceTint = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8F9FB),
    surfaceContainer = Color(0xFFF5F7F9),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFEDF0F4),
    background = Palette.Mist,
    surface = Color.White,
    surfaceVariant = Color(0xFFEDF0F4),
    onSurface = Palette.Ink,
    onSurfaceVariant = Palette.Slate,
    outline = Palette.Line,
    error = Palette.Brick,
    errorContainer = Palette.BrickSoft,
)

val Mono = FontFamily.Monospace

private val typography = Typography().let { t ->
    t.copy(
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun FileZireTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = colors, typography = typography, content = content)

/** Ícone do app desenhado em código (janela e bandeja). */
class AppIconPainter(private val badge: Boolean = false) : Painter() {
    override val intrinsicSize = Size(64f, 64f)
    override fun DrawScope.onDraw() {
        val w = size.width
        drawRoundRect(Palette.Ink, cornerRadius = CornerRadius(w * 0.22f))
        // pasta estilizada com "pilha" de versões
        drawRoundRect(Palette.Teal, Offset(w * 0.18f, w * 0.34f), Size(w * 0.64f, w * 0.44f), CornerRadius(w * 0.06f))
        drawRoundRect(Palette.Teal, Offset(w * 0.18f, w * 0.26f), Size(w * 0.28f, w * 0.12f), CornerRadius(w * 0.04f))
        drawRect(Color.White, Offset(w * 0.30f, w * 0.46f), Size(w * 0.40f, w * 0.05f))
        drawRect(Color.White.copy(alpha = 0.7f), Offset(w * 0.30f, w * 0.56f), Size(w * 0.30f, w * 0.05f))
        if (badge) drawCircle(Palette.Amber, radius = w * 0.16f, center = Offset(w * 0.80f, w * 0.20f))
    }
}

// ---------- componentes ----------

@Composable
fun StatusChip(status: VersionStatus, reservation: Boolean = false) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        when (status) {
            VersionStatus.PUBLISHED -> Chip("Publicada", Palette.Teal, Palette.TealSoft)
            VersionStatus.DISCONTINUED -> Chip("⛔ Descontinuada", Palette.Brick, Palette.BrickSoft)
            VersionStatus.DRAFT -> Chip("Rascunho", Palette.Draft, Palette.DraftSoft)
        }
        if (reservation) Chip("⚠ Ressalva", Palette.Amber, Palette.AmberSoft)
    }
}

/** Selo Produção/Teste: sempre ao lado do nome da versão. */
@Composable
fun ReleaseTypeChip(type: br.jss.filezire.shared.ReleaseType) = when (type) {
    br.jss.filezire.shared.ReleaseType.PRODUCTION -> Chip("PRODUÇÃO", Palette.Prod, Palette.ProdSoft)
    br.jss.filezire.shared.ReleaseType.TEST -> Chip("TESTE", Palette.Test, Palette.TestSoft)
}

fun releaseTypeName(type: br.jss.filezire.shared.ReleaseType) =
    if (type == br.jss.filezire.shared.ReleaseType.PRODUCTION) "Produção" else "Teste"

@Composable
fun Chip(text: String, fg: Color, bg: Color) {
    Text(
        text,
        color = fg,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        modifier = Modifier.background(bg, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** Caixa de seleção com rótulo: clicar no texto também marca/desmarca. */
@Composable
fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.toggleable(value = checked, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = onChange)
            .padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Checkbox(checked, onCheckedChange = null)
        Text(label)
    }
}

@Composable
fun Section(title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth().border(1.dp, Palette.Line, RoundedCornerShape(10.dp)),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                trailing()
            }
            content()
        }
    }
}

@Composable
fun ErrorBanner(message: String?, modifier: Modifier = Modifier) {
    if (message == null) return
    Row(
        modifier.fillMaxWidth().background(Palette.BrickSoft, RoundedCornerShape(8.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.ErrorOutline, null, tint = Palette.Brick)
        Spacer(Modifier.width(8.dp))
        Text(message, color = Palette.Brick, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun Busy(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
}

@Composable
fun MonoText(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, size: Int = 12) =
    Text(text, modifier = modifier, color = color, style = TextStyle(fontFamily = Mono, fontSize = size.sp))

@Composable
fun Labeled(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Diálogo que pede um texto obrigatório (motivo, observação). */
@Composable
fun ReasonDialog(
    title: String,
    explanation: String,
    confirmLabel: String,
    minLength: Int,
    fieldLabel: String = "Motivo",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(explanation, style = MaterialTheme.typography.bodyMedium)
                SpellTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(fieldLabel) }, minLines = 3, supportingText = {
                    Text("${text.trim().length}/$minLength caracteres no mínimo")
                })
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()) }, enabled = text.trim().length >= minLength) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
)

// ---------- formatação ----------

private val dateFmt = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")

fun formatDate(iso: String?): String =
    iso?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.systemDefault()).format(dateFmt) }.getOrDefault(it) } ?: "—"

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var v = bytes.toDouble() / 1024
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return "%.1f %s".format(v, units[i]).replace('.', ',')
}

fun formatEta(remaining: Long, speed: Long): String {
    if (speed <= 0) return ""
    val s = remaining / speed
    return when {
        s < 60 -> "${s}s"
        s < 3600 -> "${s / 60}min ${s % 60}s"
        else -> "${s / 3600}h ${(s % 3600) / 60}min"
    }
}
