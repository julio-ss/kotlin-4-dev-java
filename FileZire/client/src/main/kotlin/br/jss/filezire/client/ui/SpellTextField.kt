package br.jss.filezire.client.ui

import androidx.compose.foundation.ContextMenuDataProvider
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import br.jss.filezire.client.platform.SpellChecker
import br.jss.filezire.client.platform.SpellIssue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SpellRed = Color(0xFFD13438)

/**
 * OutlinedTextField com o corretor ortográfico do Windows: sublinha em vermelho ondulado e,
 * no clique direito sobre a palavra, oferece as sugestões, "Adicionar ao dicionário" e "Ignorar".
 * Mesma aparência e parâmetros usados no app; para texto livre (release notes, motivos, descrições).
 */
@Composable
fun SpellTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    enabled: Boolean = true,
    isError: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length.coerceAtMost(field.selection.end)))
    var issues by remember { mutableStateOf<List<SpellIssue>>(emptyList()) }
    var recheck by remember { mutableIntStateOf(0) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var pressedAt by remember { mutableStateOf<Int?>(null) }
    val interaction = remember { MutableInteractionSource() }

    LaunchedEffect(value, recheck) {
        delay(300) // espera a digitação pausar
        issues = SpellChecker.check(value)
    }
    // Só desenha o que ainda corresponde ao texto atual (a verificação é assíncrona).
    val visible = issues.filter { it.end <= value.length && value.regionMatches(it.start, it.word, 0, it.length) }

    fun replace(issue: SpellIssue, with: String) {
        var start = issue.start
        var end = issue.end
        if (with.isEmpty()) { // palavra repetida: remove também o espaço antes
            while (start > 0 && value[start - 1] == ' ') start--
        }
        val text = value.replaceRange(start, end, with)
        field = TextFieldValue(text, TextRange(start + with.length))
        onValueChange(text)
    }

    ContextMenuDataProvider(items = {
        val at = pressedAt ?: field.selection.start
        val issue = visible.firstOrNull { at in it.start..it.end }
        when {
            issue == null -> emptyList()
            issue.isRepeated -> listOf(ContextMenuItem("Remover palavra repetida \"${issue.word}\"") { replace(issue, "") })
            else -> issue.suggestions.map { s -> ContextMenuItem(s) { replace(issue, s) } } +
                (if (issue.suggestions.isEmpty()) listOf(ContextMenuItem("(sem sugestões)") {}) else emptyList()) +
                listOf(
                    ContextMenuItem("Adicionar \"${issue.word}\" ao dicionário") { scope.launch { SpellChecker.add(issue.word); recheck++ } },
                    ContextMenuItem("Ignorar") { scope.launch { SpellChecker.ignore(issue.word); recheck++ } },
                )
        }
    }) {
        val colors = OutlinedTextFieldDefaults.colors()
        BasicTextField(
            value = field,
            onValueChange = { new ->
                field = new
                if (new.text != value) onValueChange(new.text)
            },
            modifier = modifier
                .defaultMinSize(OutlinedTextFieldDefaults.MinWidth, OutlinedTextFieldDefaults.MinHeight)
                .semantics { if (visible.isNotEmpty()) contentDescription = "Erros de ortografia: " + visible.joinToString { it.word } },
            enabled = enabled,
            textStyle = LocalTextStyle.current.copy(color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)),
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            interactionSource = interaction,
            cursorBrush = SolidColor(if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary),
            onTextLayout = { layout = it },
            decorationBox = { inner ->
                OutlinedTextFieldDefaults.DecorationBox(
                    value = field.text,
                    innerTextField = {
                        Box(
                            Modifier
                                .pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val e = awaitPointerEvent(PointerEventPass.Initial)
                                            if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) {
                                                pressedAt = layout?.getOffsetForPosition(e.changes.first().position)
                                            }
                                        }
                                    }
                                }
                                .drawWithContent {
                                    drawContent()
                                    val l = layout ?: return@drawWithContent
                                    clipRect { visible.forEach { squiggle(l, it) } }
                                },
                        ) { inner() }
                    },
                    enabled = enabled,
                    singleLine = singleLine,
                    visualTransformation = VisualTransformation.None,
                    interactionSource = interaction,
                    isError = isError,
                    label = label,
                    placeholder = placeholder,
                    supportingText = supportingText,
                    colors = colors,
                    container = {
                        OutlinedTextFieldDefaults.Container(enabled = enabled, isError = isError, interactionSource = interaction, colors = colors)
                    },
                )
            },
        )
    }
}

/** Sublinhado ondulado sob a palavra, linha a linha (a palavra pode quebrar no fim da linha). */
private fun DrawScope.squiggle(layout: TextLayoutResult, issue: SpellIssue) {
    val textLength = layout.layoutInput.text.length
    if (issue.end > textLength) return
    val amplitude = 1.2.dp.toPx()
    val wave = 3.dp.toPx()
    val firstLine = layout.getLineForOffset(issue.start)
    val lastLine = layout.getLineForOffset((issue.end - 1).coerceAtLeast(issue.start))
    for (line in firstLine..lastLine) {
        val from = maxOf(issue.start, layout.getLineStart(line))
        val to = minOf(issue.end, layout.getLineEnd(line, visibleEnd = true))
        if (from >= to) continue
        val x1 = layout.getHorizontalPosition(from, usePrimaryDirection = true)
        val x2 = layout.getHorizontalPosition(to, usePrimaryDirection = true)
        val y = layout.getLineBaseline(line) + amplitude + 1.dp.toPx()
        val path = Path().apply {
            moveTo(minOf(x1, x2), y)
            var x = minOf(x1, x2)
            var up = true
            val end = maxOf(x1, x2)
            while (x < end) {
                val next = minOf(x + wave, end)
                quadraticTo((x + next) / 2, if (up) y - amplitude * 2 else y + amplitude * 2, next, y)
                x = next; up = !up
            }
        }
        drawPath(path, SpellRed, style = Stroke(width = 1.dp.toPx()))
    }
}
