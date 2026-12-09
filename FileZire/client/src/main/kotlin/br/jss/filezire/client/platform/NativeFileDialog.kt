package br.jss.filezire.client.platform

import com.sun.jna.Native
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
import kotlinx.coroutines.suspendCancellableCoroutine
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Window
import kotlin.concurrent.thread
import kotlin.coroutines.resume

/**
 * Caixa "Abrir" padrão do Windows (IFileOpenDialog, a mesma do Explorer: barra lateral, pastas
 * do OneDrive/SharePoint, pesquisa). Roda numa thread STA própria, modal sobre a janela do app.
 * Fora do Windows, ou se o COM falhar, cai no FileDialog do AWT.
 */
object NativeFileDialog {

    /** Janela dona do diálogo (fica bloqueada enquanto ele está aberto). */
    @Volatile var owner: Window? = null

    /** [filter]: descrição e padrões, ex.: "Certificados" to "*.cer;*.crt;*.pem". */
    suspend fun openFiles(title: String, multiple: Boolean, filter: Pair<String, String>? = null): List<String> =
        show(title, multiple, folders = false, filter)

    suspend fun openFolder(title: String): String? = show(title, multiple = false, folders = true, filter = null).firstOrNull()

    private suspend fun show(title: String, multiple: Boolean, folders: Boolean, filter: Pair<String, String>?): List<String> =
        suspendCancellableCoroutine { cont ->
            thread(name = "filezire-file-dialog", isDaemon = true) {
                val result = runCatching { if (Platform.isWindows()) windowsDialog(title, multiple, folders, filter) else null }
                    .getOrNull() ?: awtDialog(title, multiple, folders, filter)
                cont.resume(result)
            }
        }

    // ---------- IFileOpenDialog via COM ----------

    private val CLSID_FileOpenDialog = CLSID("{DC1C5A9C-E88A-4dde-A5A1-60F82A20AEF7}")
    private val IID_IFileOpenDialog = IID("{d57c7288-d4ad-4768-be02-9d969532d960}")
    private const val FOS_PICKFOLDERS = 0x20
    private const val FOS_FORCEFILESYSTEM = 0x40
    private const val FOS_ALLOWMULTISELECT = 0x200
    private const val FOS_PATHMUSTEXIST = 0x800
    private const val FOS_FILEMUSTEXIST = 0x1000
    private const val SIGDN_FILESYSPATH = 0x80058000.toInt()
    private const val ERROR_CANCELLED = 0x800704C7.toInt()

    // Índices na vtable (IUnknown 0-2, IModalWindow 3, IFileDialog 4-26, IFileOpenDialog 27-28).
    private const val SHOW = 3
    private const val SET_FILE_TYPES = 4
    private const val SET_OPTIONS = 9
    private const val GET_OPTIONS = 10
    private const val SET_TITLE = 17
    private const val GET_RESULT = 20
    private const val GET_RESULTS = 27
    internal const val ARRAY_GET_COUNT = 7
    internal const val ARRAY_GET_ITEM_AT = 8
    private const val ITEM_GET_DISPLAY_NAME = 5

    internal class Com(p: Pointer) : Unknown(p) {
        fun call(index: Int, vararg args: Any?): Int = _invokeNativeInt(index, arrayOf(pointer, *args))
        fun check(index: Int, vararg args: Any?) {
            val hr = call(index, *args)
            if (hr < 0) throw IllegalStateException("COM 0x%08X".format(hr))
        }
    }

    /** Cria e configura a caixa sem exibi-la (diagnóstico/testes): true se o COM aceitou tudo. */
    internal fun canCreate(folders: Boolean): Boolean {
        val init = Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_APARTMENTTHREADED)
        try {
            val ref = PointerByReference()
            if (Ole32.INSTANCE.CoCreateInstance(CLSID_FileOpenDialog, null, WTypes.CLSCTX_INPROC_SERVER, IID_IFileOpenDialog, ref).toInt() < 0) return false
            val dialog = Com(ref.value)
            try {
                val opts = IntByReference()
                dialog.check(GET_OPTIONS, opts)
                dialog.check(SET_OPTIONS, opts.value or FOS_FORCEFILESYSTEM or if (folders) FOS_PICKFOLDERS else FOS_ALLOWMULTISELECT)
                dialog.check(GET_OPTIONS, opts)
                dialog.check(SET_TITLE, WString("teste"))
                return opts.value and (if (folders) FOS_PICKFOLDERS else FOS_ALLOWMULTISELECT) != 0
            } finally { dialog.Release() }
        } finally { if (init.toInt() >= 0) Ole32.INSTANCE.CoUninitialize() }
    }

    /** null = API indisponível (usa o fallback); lista vazia = usuário cancelou. */
    private fun windowsDialog(title: String, multiple: Boolean, folders: Boolean, filter: Pair<String, String>?): List<String>? {
        val init = Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_APARTMENTTHREADED or Ole32.COINIT_DISABLE_OLE1DDE)
        try {
            val ref = PointerByReference()
            if (Ole32.INSTANCE.CoCreateInstance(CLSID_FileOpenDialog, null, WTypes.CLSCTX_INPROC_SERVER, IID_IFileOpenDialog, ref).toInt() < 0) return null
            val dialog = Com(ref.value)
            try {
                val opts = IntByReference()
                dialog.check(GET_OPTIONS, opts)
                var flags = opts.value or FOS_FORCEFILESYSTEM or FOS_PATHMUSTEXIST
                flags = if (folders) flags or FOS_PICKFOLDERS else flags or FOS_FILEMUSTEXIST
                if (multiple && !folders) flags = flags or FOS_ALLOWMULTISELECT
                dialog.check(SET_OPTIONS, flags)
                dialog.check(SET_TITLE, WString(title))
                if (filter != null && !folders) {
                    // COMDLG_FILTERSPEC[]: { pszName, pszSpec } — o filtro escolhido e "Todos os arquivos".
                    val specs = listOf(filter, "Todos os arquivos" to "*.*")
                    val strings = specs.flatMap { listOf(it.first, it.second) }.map { s -> com.sun.jna.Memory((s.length + 1L) * 2).apply { setWideString(0, s) } }
                    val array = com.sun.jna.Memory(Native.POINTER_SIZE.toLong() * strings.size)
                    strings.forEachIndexed { i, m -> array.setPointer(Native.POINTER_SIZE.toLong() * i, m) }
                    dialog.check(SET_FILE_TYPES, specs.size, array)
                }

                val hwnd = owner?.takeIf { it.isDisplayable }?.let { runCatching { Native.getWindowPointer(it) }.getOrNull() }
                val shown = dialog.call(SHOW, hwnd)
                if (shown == ERROR_CANCELLED) return emptyList()
                if (shown < 0) return null

                return if (multiple && !folders) {
                    val arr = PointerByReference()
                    dialog.check(GET_RESULTS, arr)
                    val items = Com(arr.value)
                    try {
                        val count = IntByReference()
                        items.check(ARRAY_GET_COUNT, count)
                        (0 until count.value).mapNotNull { i ->
                            val item = PointerByReference()
                            items.check(ARRAY_GET_ITEM_AT, i, item)
                            Com(item.value).use { path(it) }
                        }
                    } finally { items.Release() }
                } else {
                    val item = PointerByReference()
                    dialog.check(GET_RESULT, item)
                    listOfNotNull(Com(item.value).use { path(it) })
                }
            } finally { dialog.Release() }
        } finally {
            if (init.toInt() >= 0) Ole32.INSTANCE.CoUninitialize()
        }
    }

    internal fun path(item: Com): String? {
        val name = PointerByReference()
        if (item.call(ITEM_GET_DISPLAY_NAME, SIGDN_FILESYSPATH, name) < 0) return null
        return try { name.value.getWideString(0) } finally { Ole32.INSTANCE.CoTaskMemFree(name.value) }
    }

    private inline fun <T> Com.use(block: (Com) -> T): T = try { block(this) } finally { Release() }

    // ---------- fallback ----------

    private fun awtDialog(title: String, multiple: Boolean, folders: Boolean, filter: Pair<String, String>?): List<String> {
        if (folders) {
            val chooser = javax.swing.JFileChooser().apply {
                dialogTitle = title
                fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
            }
            return if (chooser.showOpenDialog(owner) == javax.swing.JFileChooser.APPROVE_OPTION) listOf(chooser.selectedFile.absolutePath) else emptyList()
        }
        val dialog = FileDialog(owner as? Frame, title, FileDialog.LOAD).apply {
            isMultipleMode = multiple
            filter?.let { file = it.second }
            isVisible = true
        }
        return dialog.files.map { it.absolutePath }
    }
}
