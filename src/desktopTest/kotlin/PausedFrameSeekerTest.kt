import org.junit.jupiter.api.Assumptions.assumeTrue
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Covers going to an exact frame of a paused video. The players' tests need VLC, like the feature. */
class PausedFrameSeekerTest {
    // é: the paths given to VLC aren't always plain ASCII
    private val dir = createTempDirectory("vidéo-seek-test").toFile()
    private val video = File(dir, "vidéo.mp4")

    @AfterTest
    fun deleteDir() {
        dir.deleteRecursively()
    }

    /** Each image shows its own number, in binary: one white or black column per bit. */
    private fun writeVideo() {
        assumeTrue(Vlc.isInstalled())
        AutoAlign.ensureOpenCvLoaded()
        MediaFoundationWriter(video, Bits * ColumnWidth, 240, 30.0).use { writer ->
            for (i in 0 until Frames) {
                val frame = Mat(240, Bits * ColumnWidth, CvType.CV_8UC3, Scalar(0.0, 0.0, 0.0))
                for (bit in 0 until Bits) if (i shr bit and 1 == 1) {
                    frame.submat(Rect(bit * ColumnWidth, 0, ColumnWidth, 240)).setTo(Scalar(255.0, 255.0, 255.0))
                }
                writer.write(frame, i * 1_000_000L / 30)
                frame.release()
            }
            writer.finish()
        }
    }

    private fun numberOf(image: BufferedImage) =
        (0 until Bits).sumOf { bit -> if (image.getRGB(bit * ColumnWidth + ColumnWidth / 2, 120) and 0xFF > 128) 1 shl bit else 0 }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(5)
    }

    @Test
    fun `the exact frame is shown, up to the end of the video`() {
        writeVideo()
        val timeline = FrameTimeline(Frames * 1000L / 30, 30f)
        repeat(3) {
            var shown = -1
            val seeker = PausedFrameSeeker(video) { shown = numberOf(it) }
            try {
                for (frame in listOf(150, 160, 150, 50, 290, 298, 295, 298, 0, 10, 298, 100)) {
                    seeker.seek(timeline.timeMsOf(frame))
                    waitUntil(3000) { seeker.isSettled } // the right frame from then on
                    assertEquals(frame, shown)
                }
                for (frame in 110..200 step 10) seeker.seek(timeline.timeMsOf(frame))
                waitUntil(3000) { shown == 200 }
                Thread.sleep(100)
                assertEquals(200, shown)
            } finally {
                seeker.close(wait = true)
            }
        }
        assertTrue(video.delete(), "the file is still open")
    }

    @Test
    fun `the playback resumes from the frame chosen while paused`() {
        writeVideo()
        for (frame in listOf(100, 285, 297)) {
            val shown = CopyOnWriteArrayList<Int>()
            var ended = false
            val instance = VlcInstance()
            val player = instance.newPlayer()
            try {
                player.setFrameListener { shown += numberOf(it) }
                player.onFinished = { ended = true }
                player.play(video.absolutePath, noAudio = true)
                waitUntil(5000) { shown.any { it >= 20 } }
                player.setPause(true)
                waitUntil(1000) { player.isPaused }
                val timeline = FrameTimeline(player.lengthMs, player.fps)
                assertTrue(timeline.frameCount in Frames - 1..Frames + 1, "${timeline.frameCount}")
                Thread.sleep(200)
                shown.clear()
                player.setTime(timeline.timeMsOf(frame))
                player.setPause(false)
                waitUntil(3000) { ended || shown.any { it >= frame + 5 } }
                assertTrue(ended || shown.any { it in frame..frame + 10 }, "$frame: $shown")
            } finally {
                player.release()
                instance.release()
            }
        }
    }

    @Test
    fun `an ended video stays on its last frame, then plays again from the start or the chosen frame`() {
        writeVideo()
        val shown = CopyOnWriteArrayList<Int>()
        val state = VideoPlayerState(video)
        val instance = VlcInstance()
        val player = instance.newPlayer()
        fun waitForEnd() {
            waitUntil(15_000) { state.reachedEnd }
            assertTrue(state.reachedEnd)
            state.pauseAtEnd()
            assertTrue(state.paused && state.showsReplay && state.canPickFrames)
            assertEquals(1f, state.progress)
        }
        try {
            player.setFrameListener { shown += numberOf(it); state.onPlayerFrame(it) }
            player.onPositionChanged = state::onPlayerPosition
            player.onFinished = { state.reachedEnd = true }
            state.mediaPlayer = player
            // Near the end, not to wait for the whole video.
            player.play(video.absolutePath, options = listOf(":start-time=8"))
            waitUntil(5000) { player.lengthMs > 0 }
            state.durationMs = player.lengthMs
            waitForEnd()

            shown.clear()
            state.onTogglePause()
            assertTrue(!state.paused && !state.showsReplay)
            waitUntil(5000) { shown.size > 5 }
            assertTrue(shown.first() <= 5, "$shown")

            // Again near the end, this time through the state.
            state.onTogglePause()
            state.onScrubEnd(0.9f)
            state.onTogglePause()
            waitForEnd()
            state.onScrubEnd(0.5f)
            assertTrue(!state.showsReplay && state.paused)
            waitUntil(3000) { state.progress!! < 0.6f }
            shown.clear()
            state.onTogglePause()
            waitUntil(5000) { shown.size > 5 }
            assertTrue(shown.first() in 145..155, "$shown")
        } finally {
            state.closeFrameSeeker(wait = true)
            player.release()
            instance.release()
        }
    }

    @Test
    fun `frames and positions`() {
        val timeline = FrameTimeline(20_000, 30f)
        assertEquals(600, timeline.frameCount)
        assertEquals(300, timeline.frameAtFraction(0.5f))
        assertEquals(598, timeline.frameAtFraction(1f))
        assertEquals(0, timeline.clamp(-100))
        assertEquals(598, timeline.clamp(700))
        for (frame in 0..598) assertEquals(frame, timeline.frameAtFraction(timeline.fractionOf(frame)))
        assertEquals(304, timeline.frameAtPause(0.5f, 100.0))
        assertEquals(1033, timeline.startMsOf(31))
        assertEquals(false, FrameTimeline(0, 0f).isKnown)
    }

    private companion object {
        const val Frames = 300
        const val Bits = 10
        const val ColumnWidth = 64
    }
}
