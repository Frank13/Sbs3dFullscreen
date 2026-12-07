import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.awt.Desktop
import java.io.File

/**
 * Moves [file] (a file or a whole folder) to the Windows Recycle Bin instead of deleting it
 * permanently, so a mistaken delete can be restored. Returns false (file left in place) when the
 * platform has no trash support or the move fails - e.g. a locked file or an online-only OneDrive
 * file whose provider isn't running - and never throws.
 *
 * Calls SHFileOperationW itself (see [ShellRecycleBin]) rather than going straight to
 * java.awt.Desktop.moveToTrash: the JDK's version omits FOF_SILENT, so Windows may pop up its
 * ownerless "Deleting..." progress window, which un-maximized the fullscreen viewer when a photo
 * was deleted from it (the borderless viewer shrank back to the app window's pre-fullscreen
 * bounds). Desktop.moveToTrash is only the fallback when the JNA call can't be made at all.
 */
fun moveToRecycleBin(file: File): Boolean =
    ShellRecycleBin.moveToTrash(file) ?: try {
        Desktop.isDesktopSupported() &&
            Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH) &&
            Desktop.getDesktop().moveToTrash(file)
    } catch (e: Exception) {
        false
    }

/**
 * SHFileOperationW(FO_DELETE) with the same flags as the JDK's Desktop.moveToTrash (recycle,
 * no confirmation, no error UI) plus FOF_SILENT and FOF_NOCONFIRMMKDIR, i.e. no shell window at
 * all - see [moveToRecycleBin].
 */
internal object ShellRecycleBin {
    private const val FoDelete = 0x0003
    private const val FofSilent = 0x0004
    private const val FofNoConfirmation = 0x0010
    private const val FofAllowUndo = 0x0040
    private const val FofNoConfirmMkdir = 0x0200
    private const val FofNoErrorUi = 0x0400
    private const val Flags = FofAllowUndo or FofNoConfirmation or FofNoErrorUi or FofSilent or FofNoConfirmMkdir

    /** SHFILEOPSTRUCTW (64-bit layout: natural alignment, which JNA's default matches). */
    @Structure.FieldOrder("hwnd", "wFunc", "pFrom", "pTo", "fFlags", "fAnyOperationsAborted", "hNameMappings", "lpszProgressTitle")
    class ShFileOpStruct : Structure() {
        @JvmField var hwnd: Pointer? = null
        @JvmField var wFunc: Int = 0
        @JvmField var pFrom: Pointer? = null
        @JvmField var pTo: Pointer? = null
        @JvmField var fFlags: Short = 0
        @JvmField var fAnyOperationsAborted: Int = 0
        @JvmField var hNameMappings: Pointer? = null
        @JvmField var lpszProgressTitle: Pointer? = null
    }

    private interface Shell32Api : Library {
        fun SHFileOperationW(op: ShFileOpStruct): Int
    }

    private val api: Shell32Api? by lazy {
        runCatching { Native.load("shell32", Shell32Api::class.java) }.getOrNull()
    }

    /** True/false = moved or not; null = the shell call itself is unavailable (caller falls back). */
    fun moveToTrash(file: File): Boolean? {
        val shell = api ?: return null
        return try {
            val path = file.absolutePath
            // pFrom is a list of paths ending with an empty one: double-null terminated.
            val from = Memory((path.length + 2) * 2L).apply {
                clear()
                setWideString(0, path)
            }
            val op = ShFileOpStruct().apply {
                wFunc = FoDelete
                pFrom = from
                fFlags = Flags.toShort()
            }
            val result = shell.SHFileOperationW(op)
            result == 0 && op.fAnyOperationsAborted == 0
        } catch (e: Throwable) {
            null
        }
    }
}
