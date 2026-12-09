package br.jss.filezire.client.platform

import com.sun.jna.Platform
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpellCheckerTest {
    @Test
    fun `windows spell checker flags misspelled portuguese words with suggestions`() = runBlocking {
        assumeTrue(Platform.isWindows())
        val lang = SpellChecker.activeLanguage()
        println("idioma do corretor: $lang")
        assumeTrue(lang != null && lang.startsWith("pt"), "corretor em português não instalado")
        val text = "Corrige travamento na impresão do comprovante"
        val issues = SpellChecker.check(text)
        println(issues)
        val issue = issues.single()
        assertEquals("impresão", issue.word)
        assertEquals(text.indexOf("impresão"), issue.start)
        assertTrue("impressão" in issue.suggestions, issue.suggestions.toString())
        assertTrue(SpellChecker.check("Versão homologada para produção").isEmpty())
    }
}
