package br.jss.filezire.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import br.jss.filezire.client.ui.FileZireTheme
import br.jss.filezire.client.ui.PasswordField
import br.jss.filezire.client.ui.TemporaryPassword
import br.jss.filezire.client.ui.generateTemporaryPassword
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PasswordFieldsTest {

    private class FakeClipboard(var text: String? = null) : ClipboardManager {
        override fun getText() = text?.let(::AnnotatedString)
        override fun setText(annotatedString: AnnotatedString) { text = annotatedString.text }
    }

    @Test
    fun `eye reveals the password, copy and paste go through the clipboard`() = runDesktopComposeUiTest {
        val clipboard = FakeClipboard("Tmp7xKq2mPzR4w")
        var typed by mutableStateOf("")
        setContent {
            CompositionLocalProvider(LocalClipboardManager provides clipboard) {
                FileZireTheme {
                    Surface {
                        Column(Modifier.padding(16.dp).width(420.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            var hidden by remember { mutableStateOf("segredo-123") }
                            PasswordField(hidden, { hidden = it }, "Senha", copyable = true)
                            PasswordField(typed, { typed = it }, "Senha atual (temporária)", pasteable = true)
                            TemporaryPassword("Ab3dEf7hJk9mNp")
                        }
                    }
                }
            }
        }
        onNodeWithText("•••••••••••", substring = true).assertExists()
        onAllNodes(androidx.compose.ui.test.hasContentDescription("Mostrar senha"))[0].performClick()
        onNodeWithText("segredo-123").assertExists()

        onNodeWithContentDescription("Colar senha").performClick()
        assertEquals("Tmp7xKq2mPzR4w", typed)

        onAllNodes(androidx.compose.ui.test.hasContentDescription("Copiar senha"))[1].performClick()
        assertEquals("Ab3dEf7hJk9mNp", clipboard.text)
        onNodeWithContentDescription("Copiada").assertExists()

        val out = File("build/ui-shots").apply { mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "campos-de-senha.png"))
    }

    @Test
    fun `generated passwords avoid look-alike characters`() {
        repeat(50) {
            val pw = generateTemporaryPassword()
            assertEquals(14, pw.length)
            assertTrue(pw.none { it in "0O1lI" }, pw)
        }
    }
}
