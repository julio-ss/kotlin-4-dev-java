package br.jss.filezire.client.platform

import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WinNT.HRESULT
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Valida as chamadas COM da caixa "Abrir" do Windows sem exibi-la. */
class NativeFileDialogTest {

    private interface Shell : StdCallLibrary {
        fun SHCreateItemFromParsingName(path: WString, bc: Pointer?, riid: Guid.REFIID, out: PointerByReference): HRESULT
        fun SHCreateShellItemArrayFromShellItem(item: Pointer, riid: Guid.REFIID, out: PointerByReference): HRESULT
        companion object { val I: Shell by lazy { Native.load("shell32", Shell::class.java) } }
    }

    @Test
    fun `file and folder dialogs are created and configured`() {
        assumeTrue(Platform.isWindows())
        assertTrue(NativeFileDialog.canCreate(folders = false))
        assertTrue(NativeFileDialog.canCreate(folders = true))
    }

    @Test
    fun `selected items are read back as file system paths`() {
        assumeTrue(Platform.isWindows())
        val file = Files.createTempFile("fz pasta ção ", ".bin")
        Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_APARTMENTTHREADED)
        try {
            val item = PointerByReference()
            val iidShellItem = Guid.REFIID(Guid.IID("{43826d1e-e718-42ee-bc55-a1e261c37bfe}"))
            assertTrue(Shell.I.SHCreateItemFromParsingName(WString(file.toString()), null, iidShellItem, item).toInt() >= 0)
            val array = PointerByReference()
            val iidArray = Guid.REFIID(Guid.IID("{b63ea76d-1f85-456f-a19c-48159efa858b}"))
            assertTrue(Shell.I.SHCreateShellItemArrayFromShellItem(item.value, iidArray, array).toInt() >= 0)
            val items = NativeFileDialog.Com(array.value)
            val count = IntByReference()
            items.check(NativeFileDialog.ARRAY_GET_COUNT, count)
            assertEquals(1, count.value)
            val first = PointerByReference()
            items.check(NativeFileDialog.ARRAY_GET_ITEM_AT, 0, first)
            assertEquals(file.toRealPath().toString(), NativeFileDialog.path(NativeFileDialog.Com(first.value)))
            items.Release()
            NativeFileDialog.Com(item.value).Release()
        } finally {
            Ole32.INSTANCE.CoUninitialize()
            Files.deleteIfExists(file)
        }
    }
}
