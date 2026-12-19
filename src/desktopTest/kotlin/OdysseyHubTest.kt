import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OdysseyHubTest {
    private val samsung3D = ConnectedScreen(
        id = "samsung", gdiDeviceName = "\\\\.\\DISPLAY1", modelName = "Odyssey G90XF", manufacturerCode = "SAM",
        brand = "Samsung", widthPx = 3840, heightPx = 2160, nativeWidthPx = 3840, nativeHeightPx = 2160,
        isPrimary = true, isBuiltIn = false,
    )

    private fun ScreenWatcher.poll(hubRunning: Boolean?) =
        apply(ScreenWatcher.PollResult(listOf(samsung3D), ScreenMode.SINGLE, samsung3D.gdiDeviceName, hubRunning))

    @Test
    fun warnsOnlyWhenTheHubIsKnownToBeMissing() {
        val watcher = ScreenWatcher()
        watcher.poll(null)
        assertFalse(watcher.showOdysseyHubWarning)
        watcher.poll(false)
        assertTrue(watcher.showOdysseyHubWarning)
        watcher.poll(true)
        assertFalse(watcher.showOdysseyHubWarning)
    }

    @Test
    fun dismissalLasts() {
        val watcher = ScreenWatcher()
        watcher.poll(false)
        watcher.dismissOdysseyHubWarning()
        watcher.poll(false)
        assertFalse(watcher.showOdysseyHubWarning)
    }

    @Test
    fun retriesEvery10sUntilFoundThenNeverAgain() {
        var now = 0L
        var running = false
        var calls = 0
        val check = OdysseyHubCheck(isRunning = { calls++; running }, nowMs = { now })
        assertEquals(false, check.poll())
        now = 9_999
        running = true
        assertEquals(false, check.poll())
        assertEquals(1, calls)
        now = 10_000
        assertEquals(true, check.poll())
        assertEquals(2, calls)
        now = 1_000_000
        running = false
        assertEquals(true, check.poll())
        assertEquals(2, calls)
    }

    /** The native lookup agrees with Windows' own process list, whether or not the Hub is installed. */
    @Test
    fun nativeLookupMatchesTasklist() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        val session = ProcessBuilder("tasklist", "/FI", "PID eq ${ProcessHandle.current().pid()}", "/FO", "CSV", "/NH")
            .start().inputStream.bufferedReader().readText().split("\",\"")[3]
        val listed = ProcessBuilder(
            "tasklist", "/FI", "IMAGENAME eq Odyssey3DHubService.exe", "/FI", "SESSION eq $session", "/FO", "CSV", "/NH",
        ).start().inputStream.bufferedReader().readText().contains("Odyssey3DHubService.exe", ignoreCase = true)
        println("Hub listed by tasklist: $listed")
        assertEquals(listed, OdysseyHub.isRunning())
    }
}
