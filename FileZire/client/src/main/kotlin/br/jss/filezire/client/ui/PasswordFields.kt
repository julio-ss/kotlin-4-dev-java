package br.jss.filezire.client.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Campo de senha com o olho para mostrar/ocultar o que foi digitado.
 * [copyable]: botão de copiar (senha que alguém vai repassar); [pasteable]: botão de colar (senha temporária recebida).
 */
@Composable
fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    copyable: Boolean = false,
    pasteable: Boolean = false,
) {
    var visible by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    OutlinedTextField(
        value, onValueChange, label = { Text(label) }, singleLine = true, enabled = enabled, modifier = modifier,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pasteable) IconButton(enabled = enabled, onClick = {
                    clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let(onValueChange)
                }) { Icon(Icons.Outlined.ContentPaste, "Colar senha") }
                if (copyable) CopyButton(value, "Copiar senha", enabled = enabled && value.isNotEmpty())
                IconButton(onClick = { visible = !visible }) {
                    Icon(
                        if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        if (visible) "Ocultar senha" else "Mostrar senha",
                    )
                }
            }
        },
    )
}

/** Copia [text]; o ícone vira um ✓ verde por um instante para confirmar. */
@Composable
fun CopyButton(text: String, description: String, enabled: Boolean = true) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1600); copied = false } }
    IconButton(enabled = enabled, onClick = { clipboard.setText(AnnotatedString(text)); copied = true }) {
        AnimatedContent(copied, transitionSpec = { fadeIn() togetherWith fadeOut() }) { done ->
            if (done) Icon(Icons.Outlined.Check, "Copiada", tint = Palette.Teal)
            else Icon(Icons.Outlined.ContentCopy, description, tint = LocalContentColor.current)
        }
    }
}

/** Senha temporária gerada pelo sistema, mostrada uma única vez: legível, selecionável e com botão de copiar. */
@Composable
fun TemporaryPassword(password: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth()
            .background(Palette.TealSoft, RoundedCornerShape(8.dp))
            .border(1.dp, Palette.Teal.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
            .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SelectionContainer(Modifier.weight(1f)) {
            Text(password, color = Palette.Ink, style = TextStyle(fontFamily = Mono, fontSize = 18.sp, letterSpacing = 1.5.sp))
        }
        Spacer(Modifier.width(8.dp))
        CopyButton(password, "Copiar senha")
    }
}

/** Senha temporária forte, sem caracteres que se confundem ao ditar ou digitar (0/O, 1/l/I). */
fun generateTemporaryPassword(length: Int = 14): String {
    val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
    val rnd = java.security.SecureRandom()
    return (1..length).map { chars[rnd.nextInt(chars.length)] }.joinToString("")
}
