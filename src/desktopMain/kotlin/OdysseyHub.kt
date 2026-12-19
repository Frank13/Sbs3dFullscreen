import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

/**
 * Detects whether Samsung's "Odyssey 3D Hub" - the software that drives the Odyssey 3D monitor's
 * 3D mode (see [ConnectedScreen.isSamsung3D]) - is running.
 *
 * The process to look for is the one that owns the Hub's notification-area icon: despite its name,
 * Odyssey3DHubService.exe is an ordinary per-user process, not a Windows service.
 * Odyssey3DHubUI.exe is only the Hub's window, normally closed, so its absence means nothing.
 */
object OdysseyHub {
    private const val HubProcessName = "Odyssey3DHubService.exe"

    /**
     * True/false when known, null when the processes couldn't be listed (callers must not warn
     * then). Blocking but fast; safe from any thread, never throws.
     *
     * Uses WTSEnumerateProcesses because the Hub runs elevated: its name is readable this way
     * without opening the process, which a non-elevated app may not be allowed to do.
     */
    fun isRunning(): Boolean? = try {
        val processes = PointerByReference()
        val count = IntByReference()
        if (!Wtsapi32Processes.INSTANCE.WTSEnumerateProcessesW(null, 0, 1, processes, count)) {
            null
        } else {
            val array = processes.value
            try {
                // WTS_PROCESS_INFOW: SessionId, ProcessId (DWORDs), pProcessName @8, pUserSid.
                val entrySize = 8L + 2 * Native.POINTER_SIZE
                val entries = (0 until count.value).map { i ->
                    val offset = i * entrySize
                    Triple(array.getInt(offset), array.getInt(offset + 4), array.getPointer(offset + 8)?.getWideString(0))
                }
                // Another signed-in user's Hub doesn't drive this session's screen.
                val ownPid = ProcessHandle.current().pid().toInt()
                val ownSession = entries.firstOrNull { it.second == ownPid }?.first
                if (ownSession == null) {
                    null
                } else {
                    entries.any { it.first == ownSession && it.third.equals(HubProcessName, ignoreCase = true) }
                }
            } finally {
                Wtsapi32Processes.INSTANCE.WTSFreeMemory(array)
            }
        }
    } catch (e: Throwable) {
        null
    }
}

/**
 * Decides when [OdysseyHub.isRunning] is worth calling: the Hub starts with Windows and isn't
 * expected to stop, so once found it's never looked for again; until then, every 10 seconds.
 */
class OdysseyHubCheck(
    private val isRunning: () -> Boolean? = OdysseyHub::isRunning,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private var lastResult: Boolean? = null
    private var lastCheckMs: Long? = null

    /** The latest answer, refreshed first if it's due. Blocking; safe from any thread. */
    @Synchronized
    fun poll(): Boolean? {
        val last = lastCheckMs
        if (lastResult != true && (last == null || nowMs() - last >= RetryDelayMs)) {
            lastResult = isRunning()
            lastCheckMs = nowMs()
        }
        return lastResult
    }

    private companion object {
        const val RetryDelayMs = 10_000L
    }
}

@Suppress("FunctionName")
private interface Wtsapi32Processes : Library {
    fun WTSEnumerateProcessesW(server: Pointer?, reserved: Int, version: Int, processInfo: PointerByReference, count: IntByReference): Boolean
    fun WTSFreeMemory(memory: Pointer)

    companion object {
        val INSTANCE: Wtsapi32Processes by lazy { Native.load("wtsapi32", Wtsapi32Processes::class.java) }
    }
}
