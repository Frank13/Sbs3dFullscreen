import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Memory
import com.sun.jna.Pointer
import fr.camera3d.camera.feature_edit.videoalign.Mp4Info
import fr.camera3d.camera.feature_edit.videoalign.VideoFrame
import fr.camera3d.camera.feature_edit.videoalign.VideoFrameReader
import java.io.File
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

// smem's callbacks (libVLC 3.x, modules/stream_out/smem.c); size_t is 64-bit.
private interface SmemPrerenderCallback : Callback { fun invoke(data: Pointer?, buffer: Pointer, size: Long) }
private interface SmemPostrenderCallback : Callback {
    fun invoke(data: Pointer?, buffer: Pointer?, width: Int, height: Int, pixelPitch: Int, size: Long, timeUs: Long)
}

/**
 * Every frame of a video, decoded by the user's VLC (any codec it knows, e.g. the HEVC of the phones, which Windows
 * only decodes with an optional extension). Through libVLC's "smem" output rather than VlcPlayer.setFrameListener:
 * that one plays in real time and drops the late frames, while this one runs as fast as the frames are read.
 */
class VlcFrameReader(private val file: File, private val info: Mp4Info) : VideoFrameReader {
    private sealed interface Item
    private class Frame(val i420: ByteArray, val width: Int, val height: Int, val timeUs: Long) : Item
    private object End : Item
    private object Failure : Item

    private val queue = ArrayBlockingQueue<Item>(4)
    @Volatile private var closed = false
    private var ended = false
    private var firstFrameRead = false

    private var buffer: Memory? = null
    // Fields: JNA only keeps a weak reference to the callbacks.
    private val prerender = object : SmemPrerenderCallback {
        override fun invoke(data: Pointer?, buffer: Pointer, size: Long) {
            val memory = this@VlcFrameReader.buffer?.takeIf { it.size() >= size } ?: Memory(size).also { this@VlcFrameReader.buffer = it }
            buffer.setPointer(0, memory)
        }
    }
    private val postrender = object : SmemPostrenderCallback {
        override fun invoke(data: Pointer?, buffer: Pointer?, width: Int, height: Int, pixelPitch: Int, size: Long, timeUs: Long) {
            // A graphics card decodes into padded images (1088 x 1440 for 1080 x 1440): VLC announces that size, but
            // sends the real one, without any padding.
            val (w, h) = listOf(info.width to info.height, width to height)
                .firstOrNull { (w, h) -> size == w.toLong() * h * 3 / 2 } ?: (0 to 0)
            if (buffer == null || w == 0) offer(Failure)
            else offer(Frame(buffer.getByteArray(0, size.toInt()), w, h, timeUs))
        }
    }

    // One thread: at the end of the file, VLC loses the frames that the other ones are still decoding.
    private val instance = VlcInstance("--quiet", "--avcodec-threads=1")
    private val player: VlcPlayer

    init {
        try {
            player = instance.newPlayer()
        } catch (e: Throwable) {
            instance.release()
            throw e
        }
        player.onFinished = { offer(End) }
        player.onError = { offer(Failure) }
        fun address(callback: Callback) = Pointer.nativeValue(CallbackReference.getFunctionPointer(callback))
        player.play(
            file.absolutePath, noAudio = true,
            options = listOf(
                ":sout=#transcode{vcodec=I420}:smem{video-prerender-callback=${address(prerender)}," +
                    "video-postrender-callback=${address(postrender)},no-time-sync}",
                ":no-sout-audio",
            ),
        )
    }

    /** Called on libVLC's threads: waits for the reader, which is what makes libVLC decode at its pace. */
    private fun offer(item: Item) {
        while (!closed && !queue.offer(item, 50, TimeUnit.MILLISECONDS)) { /* the queue is full: try again */ }
    }

    override fun next(): VideoFrame? {
        if (ended) return null
        when (val item = queue.poll(TimeoutSeconds, TimeUnit.SECONDS)) {
            is Frame -> {
                firstFrameRead = true
                return VideoFrame(info.colors.i420ToBgr(item.i420, item.width, item.height), item.timeUs)
            }
            is End -> {
                // e.g. a 0-byte file, or an online-only OneDrive file while OneDrive isn't running
                if (!firstFrameRead) throw IOException("No video frame in ${file.name}")
                ended = true
                return null
            }
            is Failure -> throw IOException("VLC cannot read ${file.name}")
            null -> throw IOException("VLC stopped sending the frames of ${file.name}")
        }
    }

    override fun close() {
        closed = true
        queue.clear()
        player.release()
        instance.release()
    }

    private companion object {
        /** Long: the first read of an online-only OneDrive file downloads it. */
        const val TimeoutSeconds = 60L
    }
}
