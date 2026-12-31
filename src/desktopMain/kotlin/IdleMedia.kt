import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

/** How long to wait before trying again a file OneDrive couldn't download. */
private val CloudRetryDelay = 10.seconds

/** Longest the UI thread waits for libVLC to stop when the idle video is closed. */
private const val VideoCloseTimeoutMs = 1000L

// One eye never covers more than half of a 4K display (3840 / 2 x 2160).
private const val IdlePhotoMaxWidth = 3840
private const val IdlePhotoMaxHeight = 2160

/**
 * The SBS photo or video the user chose to replace the idle screen's title and logo (Welcome
 * settings). Held once in Main.kt and drawn by every [IdleScreen] (the idle window, and the viewer
 * while it is opening over it), so a video has a single player. Filled by [IdleMediaEffects].
 */
@Stable
class IdleMedia(val file: File) {
    val isVideo = file.extension.lowercase() in VideoExtensions

    /** The decoded photo or the video's current frame; null until there is something to draw. */
    var frame by mutableStateOf<ImageBitmap?>(null)

    /** The file can't be read or played (for now, when OneDrive couldn't download it). */
    var failed by mutableStateOf(false)
}

/**
 * Loads or plays [media] while the idle window exists ([windowExists]). A video only runs while
 * [playing]: it is paused, keeping its last frame, when the viewer or demo mode's mirror covers it.
 */
@Composable
fun IdleMediaEffects(media: IdleMedia, windowExists: Boolean, playing: Boolean) {
    if (!windowExists) return
    if (media.isVideo) {
        val player = remember(media) { IdleVideoPlayer(media) }
        DisposableEffect(player) { onDispose { player.close() } }
        LaunchedEffect(player, playing) { player.setPlaying(playing) }
        LaunchedEffect(player, media.failed) {
            if (media.failed && withContext(Dispatchers.IO) { CloudFiles.isNotDownloaded(media.file) }) {
                while (true) {
                    delay(CloudRetryDelay)
                    player.retry()
                }
            }
        }
    } else {
        LaunchedEffect(media) {
            while (media.frame == null) {
                when (val result = withContext(Dispatchers.IO) { ImageDecodeCache.load(media.file) }) {
                    is ImageDecodeCache.Result.Loaded -> {
                        media.frame = withContext(Dispatchers.Default) { result.bitmap.scaledForIdleScreen() }
                        media.failed = false
                    }
                    ImageDecodeCache.Result.Failed -> {
                        media.failed = true
                        break
                    }
                    ImageDecodeCache.Result.CloudUnavailable -> {
                        media.failed = true
                        delay(CloudRetryDelay)
                    }
                }
            }
        }
    }
}

/**
 * The size an SBS photo of [width] x [height] is kept at: no more than a 4K display can show (the
 * photo stays in memory as long as the app runs), never enlarged, with an even width so both
 * eye-halves stay the same size.
 */
internal fun idlePhotoSize(width: Int, height: Int): IntSize {
    val scale = maxOf(IdlePhotoMaxWidth.toFloat() / width, IdlePhotoMaxHeight.toFloat() / height)
    if (scale >= 1f) return IntSize(width, height)
    return IntSize((width / 2 * scale).roundToInt().coerceAtLeast(1) * 2, (height * scale).roundToInt().coerceAtLeast(1))
}

private fun ImageBitmap.scaledForIdleScreen(): ImageBitmap {
    val target = idlePhotoSize(width, height)
    if (target.width == width && target.height == height) return this
    return try {
        ImageBitmap(target.width, target.height).also { scaled ->
            Canvas(scaled).drawImageRect(
                image = this,
                dstSize = target,
                // Medium = mipmaps, the right filter to reduce a picture.
                paint = Paint().apply { filterQuality = FilterQuality.Medium },
            )
        }
    } catch (_: OutOfMemoryError) {
        this
    }
}

/**
 * Loops [media]'s video, always silent (the app is being used on another screen meanwhile). Every
 * libVLC call is made on [Vlc.worker], so they never overlap nor run after [close]'s release.
 */
private class IdleVideoPlayer(private val media: IdleMedia) {
    @Volatile private var playing = false
    @Volatile private var hasFrame = false

    // Only touched on Vlc.worker.
    private var closed = false
    private var instance: VlcInstance? = null
    private var player: VlcPlayer? = null

    fun setPlaying(value: Boolean) {
        playing = value
        Vlc.worker.execute(::applyPlaying)
    }

    /** Opens the file again after a failure. */
    fun retry() = Vlc.worker.execute {
        if (!closed && playing) {
            release()
            start()
        }
    }

    fun close() {
        val done = Vlc.worker.submit {
            closed = true
            release()
        }
        // Waited for, so that quitting the app doesn't end the process while libVLC is still playing.
        val _ = runCatching { done.get(VideoCloseTimeoutMs, TimeUnit.MILLISECONDS) }
    }

    private fun applyPlaying() {
        if (closed) return
        val current = player
        when {
            current == null -> if (playing) start()
            // Before its first frame libVLC may not be able to pause yet, and would stop instead:
            // onFrame pauses it then.
            playing || hasFrame -> current.setPause(!playing)
        }
    }

    private fun start() {
        try {
            val newInstance = VlcInstance().also { instance = it }
            val newPlayer = newInstance.newPlayer().also { player = it }
            newPlayer.setFrameListener { image ->
                media.frame = image.toComposeImageBitmap()
                media.failed = false
                hasFrame = true
                if (!playing) Vlc.worker.execute(::applyPlaying)
            }
            newPlayer.setRepeat(true)
            newPlayer.onError = { media.failed = true }
            newPlayer.play(media.file.absolutePath, noAudio = true)
        } catch (_: Exception) { // VLC not installed (any more), ...
            media.failed = true
        } catch (_: LinkageError) { // libvlc.dll can't be loaded
            media.failed = true
        }
    }

    private fun release() {
        player?.release()
        player = null
        instance?.release()
        instance = null
        hasFrame = false
    }
}
