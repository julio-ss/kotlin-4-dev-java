package br.jss.filezire.client.platform

import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid.CLSID
import com.sun.jna.platform.win32.Guid.IID
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.Executors

/** Palavra com problema: [start]/[length] em unidades de String (UTF-16), como no Windows. */
data class SpellIssue(val start: Int, val length: Int, val word: String, val suggestions: List<String>, val isRepeated: Boolean = false) {
    val end get() = start + length
}

/**
 * Corretor ortográfico do Windows (ISpellChecker, Windows 8+), no idioma do sistema: o mesmo
 * dicionário do Word/Edge, inclusive as palavras que o usuário já adicionou. Todas as chamadas COM
 * rodam numa única thread. Fora do Windows, ou sem o idioma instalado, fica desligado (lista vazia).
 */
object SpellChecker {

    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "filezire-spell").apply { isDaemon = true } }
    private val dispatcher = thread.asCoroutineDispatcher()

    private val CLSID_SpellCheckerFactory = CLSID("{7AB36653-1796-484B-BDFA-E74F1DB7C1DC}")
    private val IID_ISpellCheckerFactory = IID("{8E018A9D-2415-4677-BF08-794EA61F94BB}")

    // vtables (IUnknown 0-2)
    private const val FACTORY_IS_SUPPORTED = 4
    private const val FACTORY_CREATE = 5
    private const val CHECKER_LANGUAGE_TAG = 3
    private const val CHECKER_CHECK = 4
    private const val CHECKER_SUGGEST = 5
    private const val CHECKER_ADD = 6
    private const val CHECKER_IGNORE = 7
    private const val ENUM_NEXT = 3
    private const val ERROR_START = 3
    private const val ERROR_LENGTH = 4
    private const val ERROR_ACTION = 5
    private const val ERROR_REPLACEMENT = 6
    private const val S_OK = 0

    private const val ACTION_GET_SUGGESTIONS = 1
    private const val ACTION_REPLACE = 2
    private const val ACTION_DELETE = 3

    private class Com(p: Pointer) : Unknown(p) {
        fun call(index: Int, vararg args: Any?): Int = _invokeNativeInt(index, arrayOf(pointer, *args))
    }

    /** Criado na thread do corretor na primeira chamada; null = indisponível. */
    private var checker: Com? = null
    private var initialized = false

    /** Idioma em uso (ex.: "pt-BR"), ou null se o corretor estiver indisponível. */
    var language: String? = null
        private set

    private fun ensure(): Com? {
        if (initialized) return checker
        initialized = true
        if (!Platform.isWindows()) return null
        runCatching {
            Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED)
            val ref = PointerByReference()
            if (Ole32.INSTANCE.CoCreateInstance(CLSID_SpellCheckerFactory, null, WTypes.CLSCTX_INPROC_SERVER, IID_ISpellCheckerFactory, ref).toInt() < 0) return null
            val factory = Com(ref.value)
            val candidates = listOf(Locale.getDefault(Locale.Category.DISPLAY).toLanguageTag(), Locale.getDefault().toLanguageTag(), "pt-BR").distinct()
            for (tag in candidates) {
                val ok = IntByReference()
                if (factory.call(FACTORY_IS_SUPPORTED, WString(tag), ok) == S_OK && ok.value != 0) {
                    val out = PointerByReference()
                    if (factory.call(FACTORY_CREATE, WString(tag), out) == S_OK) {
                        checker = Com(out.value)
                        language = tag
                        break
                    }
                }
            }
            factory.Release()
        }
        return checker
    }

    suspend fun check(text: String): List<SpellIssue> =
        if (text.isBlank()) emptyList() else withContext(dispatcher) { runCatching { checkNow(text) }.getOrDefault(emptyList()) }

    /** Adiciona ao dicionário do usuário no Windows (vale também para Word, Edge…). */
    suspend fun add(word: String) = withContext(dispatcher) { ensure()?.call(CHECKER_ADD, WString(word)); Unit }

    /** Ignora a palavra até o app fechar. */
    suspend fun ignore(word: String) = withContext(dispatcher) { ensure()?.call(CHECKER_IGNORE, WString(word)); Unit }

    private fun checkNow(text: String): List<SpellIssue> {
        val c = ensure() ?: return emptyList()
        val enumRef = PointerByReference()
        if (c.call(CHECKER_CHECK, WString(text), enumRef) != S_OK) return emptyList()
        val errors = Com(enumRef.value)
        val out = mutableListOf<SpellIssue>()
        try {
            while (out.size < 200) {
                val errRef = PointerByReference()
                if (errors.call(ENUM_NEXT, errRef) != S_OK) break // S_FALSE = fim
                val err = Com(errRef.value)
                try {
                    val start = IntByReference(); val length = IntByReference(); val action = IntByReference()
                    err.call(ERROR_START, start); err.call(ERROR_LENGTH, length); err.call(ERROR_ACTION, action)
                    val s = start.value; val e = (s + length.value).coerceAtMost(text.length)
                    if (s < 0 || s >= e) continue
                    val word = text.substring(s, e)
                    val suggestions = when (action.value) {
                        ACTION_GET_SUGGESTIONS -> suggest(c, word)
                        ACTION_REPLACE -> listOfNotNull(replacement(err)) + suggest(c, word)
                        ACTION_DELETE -> emptyList()
                        else -> continue
                    }.distinct().take(6)
                    out += SpellIssue(s, e - s, word, suggestions, isRepeated = action.value == ACTION_DELETE)
                } finally { err.Release() }
            }
        } finally { errors.Release() }
        return out
    }

    private fun replacement(err: Com): String? {
        val p = PointerByReference()
        if (err.call(ERROR_REPLACEMENT, p) != S_OK || p.value == null) return null
        return try { p.value.getWideString(0) } finally { Ole32.INSTANCE.CoTaskMemFree(p.value) }
    }

    private fun suggest(c: Com, word: String): List<String> {
        val enumRef = PointerByReference()
        if (c.call(CHECKER_SUGGEST, WString(word), enumRef) < 0 || enumRef.value == null) return emptyList()
        val strings = Com(enumRef.value)
        return try {
            buildList {
                while (size < 6) {
                    val item = PointerByReference(); val fetched = IntByReference()
                    if (strings.call(ENUM_NEXT, 1, item, fetched) != S_OK || fetched.value == 0) break
                    try { add(item.value.getWideString(0)) } finally { Ole32.INSTANCE.CoTaskMemFree(item.value) }
                }
            }
        } finally { strings.Release() }
    }

    /** Diagnóstico: idioma ativo do corretor (dispara a inicialização). */
    suspend fun activeLanguage(): String? = withContext(dispatcher) {
        ensure()?.let { c ->
            val p = PointerByReference()
            if (c.call(CHECKER_LANGUAGE_TAG, p) == S_OK) try { p.value.getWideString(0) } finally { Ole32.INSTANCE.CoTaskMemFree(p.value) } else language
        }
    }
}
