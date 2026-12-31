import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.floor
import kotlin.math.roundToInt

/** Conversions between the times and the frame numbers of a video, whose frame rate is taken as constant. */
internal class FrameTimeline(val lengthMs: Long, val fps: Float) {
    val frameCount: Int = (lengthMs * fps / 1000).roundToInt()
    val isKnown: Boolean get() = frameCount > 1

    // Not the very last frame: libVLC shows nothing when the target is after it, which happens when the length or the
    // average frame rate is slightly off (e.g. the phones' variable frame rate).
    fun clamp(frame: Int): Int = frame.coerceIn(0, (frameCount - 2).coerceAtLeast(0))

    fun frameAtFraction(fraction: Float): Int = clamp(floor(fraction * frameCount).toInt())

    /** The frame on screen when pausing [elapsedMs] after libVLC reported [fraction]: it shows one more frame before stopping. */
    fun frameAtPause(fraction: Float, elapsedMs: Double): Int =
        clamp(floor(fraction * frameCount + elapsedMs * fps / 1000).toInt() + 1)

    /** The middle of [frame], so that rounding never leads to its neighbor. */
    fun timeMsOf(frame: Int): Long = ((frame + 0.5) * 1000 / fps).toLong()

    fun startMsOf(frame: Int): Long = (frame * 1000.0 / fps).toLong()

    fun fractionOf(frame: Int): Float = ((frame + 0.5f) / frameCount).coerceIn(0f, 1f)
}

/**
 * Shows any frame of a paused video, through a second, silent player. The one that plays the video can't do it: when
 * the target is within its read-ahead buffer (0.3 s) of the end, a paused libVLC waits forever for the buffer to fill,
 * and ignores every later seek. It takes a player with no buffer and a single decoding thread (several ones keep the
 * last frames for themselves), settings that would make the playback itself choppy.
 *
 * Opens the file right away, so that it's ready for the first [seek]. Every libVLC call is made on [worker].
 */
internal class PausedFrameSeeker(private val file: File, private val onFrame: (BufferedImage) -> Unit) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "paused-frame-seeker").apply { isDaemon = true } }
    private val requestedTimeMs = AtomicReference<Long?>(null)
    private val firstFrame = CountDownLatch(1)
    @Volatile private var closed = false
    @Volatile private var showsFrames = false
    @Volatile private var framesSinceSeek = 0

    /**
     * True once the frame of the latest [seek] was given to onFrame. A paused libVLC sends the same frame again and
     * again (every 70 ms or so); only the first one after a seek can still be the previous one.
     */
    val isSettled: Boolean get() = requestedTimeMs.get() == null && framesSinceSeek >= SettledFrames

    // Only touched on the worker.
    private var instance: VlcInstance? = null
    private var player: VlcPlayer? = null

    init {
        worker.execute(::open)
    }

    /** Asks for the frame at [timeMs]. When called faster than libVLC follows, only the latest request counts. */
    fun seek(timeMs: Long) {
        if (closed) return
        requestedTimeMs.set(timeMs)
        worker.execute {
            framesSinceSeek = 0
            val target = requestedTimeMs.getAndSet(null)
            if (target != null && !closed) player?.let {
                showsFrames = true
                it.setTime(target)
            }
        }
    }

    /** With [wait], returns once libVLC has released the file (or after a few seconds). */
    fun close(wait: Boolean) {
        if (closed) return
        closed = true
        firstFrame.countDown()
        val done = worker.submit(::release)
        worker.shutdown()
        if (wait) { val _ = runCatching { done.get(CloseTimeoutMs, TimeUnit.MILLISECONDS) } }
    }

    private fun open() {
        if (closed) return
        try {
            val newInstance = VlcInstance().also { instance = it }
            val newPlayer = newInstance.newPlayer().also { player = it }
            newPlayer.setFrameListener { image ->
                firstFrame.countDown()
                if (showsFrames && !closed) {
                    onFrame(image)
                    framesSinceSeek++
                }
            }
            newPlayer.play(file.absolutePath, noAudio = true, options = listOf(":file-caching=0", ":avcodec-threads=1"))
            // libVLC loses the pause or the seek when they come before it is really playing or paused.
            firstFrame.await(OpenTimeoutMs, TimeUnit.MILLISECONDS)
            newPlayer.setPause(true)
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(PauseTimeoutMs)
            while (!closed && !newPlayer.isPaused && System.nanoTime() < deadline) Thread.sleep(5)
            if (!closed) Thread.sleep(SettleMs)
        } catch (_: Exception) { // VLC not installed (any more), ...
            release()
        } catch (_: LinkageError) { // libvlc.dll can't be loaded
            release()
        }
    }

    private fun release() {
        player?.release()
        player = null
        instance?.release()
        instance = null
    }

    private companion object {
        const val OpenTimeoutMs = 5000L
        const val PauseTimeoutMs = 1000L
        const val SettleMs = 150L
        const val SettledFrames = 3
        const val CloseTimeoutMs = 3000L
    }
}
