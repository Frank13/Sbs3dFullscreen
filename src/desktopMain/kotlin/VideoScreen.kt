import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import sbs3dViewer.resources.Res
import sbs3dViewer.resources.video_extract_picture_button
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// Same sign convention as InfoPanelShiftPercent/CursorShiftPercent (negative = toward the
// viewer): -1% makes the controls read as floating just in front of the screen.
private const val ProgressBarShiftPercent = -0.01f
private val ProgressBarHeight = 4.dp
// Taller than the visual track so the handle is easy to grab - same "bigger hit area than visual
// mark" idea as CursorClickSlop.
private val ProgressBarTouchHeight = 20.dp
private val ProgressHandleRadius = 6.dp
private val ProgressBarBottomPadding = 40.dp
private val ProgressBarHorizontalPadding = 60.dp
private val PlayPauseButtonSize = 32.dp

// The button in the middle of the screen once the video has ended.
private const val ReplayButtonShiftPercent = -0.01f
private val ReplayButtonSize = 96.dp

// Buttons shown after the progress bar of a paused video, in frames.
private val FrameSteps = listOf(-100, -10, -1, 1, 10, 100)
// Wide enough for "+100" at Stereo3DMinFontSize.
private val FrameStepButtonSize = 52.dp
private val ControlsSecondRowHeight = 40.dp

// The slowest seeks (a long video with few keyframes) take 1 or 2 s.
private const val FrameShownTimeoutMs = 6000L

// libVLC reports the position every 0.25 s or so: an older report means that the playback itself was held up.
private const val MaxReportAgeMs = 500.0

// Same rationale as ImageScreen's SettingsMenuShiftPercent - UI chrome, not part of the video
// itself, so it reads as pinned to the screen glass rather than floating.
private const val VideoSettingsMenuShiftPercent = 0f

private val VideoFailedAdvanceDelay = 4.seconds

private val ControlsPadding = 12.dp
// Below this width, the controls of a paused video don't fit beside the info panel, which then goes above them.
private val ControlsMinWidth = 560.dp
// Just above the controls at their tallest (paused).
private val VideoInfoPanelBottomPadding = ProgressBarBottomPadding + ControlsPadding * 3 + FrameStepButtonSize + ControlsSecondRowHeight

/**
 * Where the playback controls go in a half: [start] is their left edge as drawn, [width] their width before the 3D mode squeeze.
 * Centered, unless the info panel in the bottom left corner is in the way: then just at its right.
 */
private class ControlsPlacement(halfWidth: Dp, infoPanelWidth: Dp, mode3D: Boolean) {
    private val scale = if (mode3D) Mode3DScaleX else 1f
    private val fullWidth = (halfWidth - ProgressBarHorizontalPadding * 2).coerceAtLeast(0.dp)
    private val minStart = if (infoPanelWidth > 0.dp) InfoPanelMargin + infoPanelWidth + ControlsPadding else 0.dp
    private val widthBesidePanel = (halfWidth - ProgressBarHorizontalPadding - minStart) / scale
    val fitsBesidePanel = infoPanelWidth <= 0.dp || widthBesidePanel >= minOf(ControlsMinWidth, fullWidth)
    val width = if (fitsBesidePanel) minOf(fullWidth, widthBesidePanel).coerceAtLeast(0.dp) else fullWidth
    val start = ((halfWidth - width * scale) / 2).let { if (fitsBesidePanel) maxOf(it, minStart) else it }
}

/** The info panel of an aligned video, and its delete confirmation, which can be asked while the panel is closed. */
class VideoInfoPanel(
    val visible: Boolean,
    val onToggle: () -> Unit,
    /** A task is running: no delete meanwhile. */
    val isBusy: Boolean,
    val actions: PhotoToolActions,
    val deletePromptShown: Boolean,
    val onDeletePromptDismissed: () -> Unit,
    /** Same as ImageScreen's: while a dialog is open, the keys must reach it. */
    val onDialogShownChanged: (Boolean) -> Unit,
    val onRequestKeyboardFocus: () -> Unit,
)

/**
 * Mutable playback state backing [VideoScreen]/[PlaylistVideoSlide], built by [rememberVideoPlayerState].
 * A plain `by mutableStateOf`-backed holder (not a data class) so its identity stays stable across
 * recomposition while individual fields still trigger recomposition on change, same idea as e.g.
 * AppViewModel's PhotoTools holder.
 */
internal class VideoPlayerState(private val file: File, private val isMuted: Boolean = false) {
    var frameBitmap by mutableStateOf<ImageBitmap?>(null)

    // Fraction [0,1] of playback elapsed, or null before the first positionChanged event - in
    // which case the progress bar just stays hidden.
    var progress by mutableStateOf<Float?>(null)

    // Live scrub position while the handle is being dragged, overriding `progress` for display
    // only - the actual seek is requested once on release (onScrubEnd), not on every drag frame.
    var dragProgress by mutableStateOf<Float?>(null)
    var paused by mutableStateOf(false)

    // True once libVLC couldn't play the file at all - see VlcPlayer.onError.
    var playbackFailed by mutableStateOf(false)
    var mediaPlayer: VlcPlayer? = null

    // The mmdevice (Windows) devices this player can send audio to, enumerated once from the
    // factory at setup - what the "Audio output" picker lists. Includes libVLC's own "default"
    // entry (empty deviceId, localized long name) so the user can hand control back to Windows.
    var audioDevices: List<AudioDevice> = emptyList()

    // Position last reported by libVLC (every 0.25 s or so) and when: tells which frame a pause stops on.
    private class Report(val fraction: Float, val nanos: Long = System.nanoTime())
    @Volatile private var lastReport = Report(0f)

    // While paused only: the frame on screen, and the second player that shows the ones asked for.
    private var timeline by mutableStateOf(FrameTimeline(0, 0f))
    private var pausedFrame = 0
    private var frameSeeker: PausedFrameSeeker? = null

    // True once another frame than the one the pause stopped on was asked for: frameSeeker then draws the video
    // instead of mediaPlayer, which keeps sending its own frame while paused.
    @Volatile private var seekedWhilePaused = false

    /** Set on a libVLC thread when the video reaches its end, see [pauseAtEnd]. */
    var reachedEnd by mutableStateOf(false)

    /** True while the video stays on its last frame after its end, until it is played again or another frame is asked for. */
    var showsReplay by mutableStateOf(false)
        private set

    // libVLC can neither resume nor seek in a video that ended: it must be played again.
    private var hasEnded = false

    /** Duration of the video, 0 until libVLC knows it. */
    var durationMs by mutableStateOf(0L)

    /** Whether the frame on screen is known: always true a moment after the video started, unless libVLC can't tell its length. */
    val canPickFrames: Boolean get() = paused && timeline.isKnown

    /** "0:07 / 0:12", with hundredths while paused, where each frame counts. Null until known. */
    val timeLabel: String?
        get() {
            val fraction = dragProgress ?: progress ?: return null
            if (durationMs <= 0) return null
            val withHundredths = canPickFrames
            val timeMs = if (withHundredths) timeline.startMsOf(timeline.frameAtFraction(fraction)) else (fraction * durationMs).toLong()
            return "${formatVideoTime(timeMs, withHundredths)} / ${formatVideoTime(durationMs, withHundredths)}"
        }

    /** The frame a paused video shows, once it's really on screen, and its time in ms. Null if it never comes. */
    suspend fun currentFrame(): Pair<ImageBitmap, Long>? {
        if (!canPickFrames) return null
        return withTimeoutOrNull(FrameShownTimeoutMs) {
            while (seekedWhilePaused && frameSeeker?.isSettled == false) delay(20)
            // Resumed meanwhile: which frame is on screen isn't known anymore.
            if (canPickFrames) frameBitmap?.let { it to timeline.startMsOf(pausedFrame) } else null
        }
    }

    val onTogglePause: () -> Unit = { if (paused) resume() else pause() }
    val onScrub: (Float) -> Unit = { fraction -> dragProgress = fraction }
    val onScrubEnd: (Float) -> Unit = { fraction ->
        dragProgress = null
        if (paused && timeline.isKnown) {
            seekToFrame(timeline.frameAtFraction(fraction))
        } else if (hasEnded) {
            playAgain((fraction * durationMs).toLong())
        } else {
            lastReport = Report(fraction)
            mediaPlayer?.setPosition(fraction)
        }
    }

    /** Moves by [delta] frames, while paused. */
    val onStepFrames: (Int) -> Unit = { delta ->
        if (paused && timeline.isKnown) seekToFrame(timeline.clamp(pausedFrame + delta))
    }

    /** Called on a libVLC thread. */
    fun onPlayerFrame(image: BufferedImage) {
        if (!seekedWhilePaused) frameBitmap = image.toComposeImageBitmap()
    }

    /** Called on a libVLC thread. */
    fun onPlayerPosition(fraction: Float) {
        if (paused) return // a late report: the frame of the pause is already worked out
        lastReport = Report(fraction)
        progress = fraction
    }

    private fun pause() {
        val player = mediaPlayer ?: return
        val report = lastReport
        val elapsedMs = ((System.nanoTime() - report.nanos) / 1e6).coerceAtMost(MaxReportAgeMs)
        player.setPause(true)
        showPaused(player) { it.frameAtPause(report.fraction, elapsedMs) }
    }

    /** Once [reachedEnd]: same as a pause on the last frame. Not from libVLC's own thread, which must not call it. */
    fun pauseAtEnd() {
        val player = mediaPlayer ?: return
        hasEnded = true
        showsReplay = true
        // Paused just before the end: already showing its frame.
        if (paused) return
        dragProgress = null
        showPaused(player) { it.frameAtFraction(1f) }
        progress = 1f
    }

    private fun showPaused(player: VlcPlayer, frameOf: (FrameTimeline) -> Int) {
        paused = true
        timeline = FrameTimeline(player.lengthMs, player.fps)
        if (timeline.isKnown) {
            pausedFrame = frameOf(timeline)
            progress = timeline.fractionOf(pausedFrame)
            frameSeeker = PausedFrameSeeker(file) { image -> if (seekedWhilePaused) frameBitmap = image.toComposeImageBitmap() }
        }
    }

    private fun resume() {
        val player = mediaPlayer ?: return
        if (hasEnded) {
            Analytics.logEvent("video_replay", mapOf("from" to if (seekedWhilePaused) "chosen_frame" else "start"))
            // From the frame chosen since then, if any.
            playAgain(if (seekedWhilePaused) timeline.timeMsOf(pausedFrame) else 0)
            return
        }
        // Before resuming, or the frame the pause stopped on would flash.
        if (seekedWhilePaused) player.setTime(timeline.timeMsOf(pausedFrame))
        player.setPause(false)
        if (timeline.isKnown) lastReport = Report(timeline.fractionOf(pausedFrame))
        paused = false
        seekedWhilePaused = false
        closeFrameSeeker(wait = false)
    }

    private fun playAgain(fromMs: Long) {
        val player = mediaPlayer ?: return
        hasEnded = false
        reachedEnd = false
        showsReplay = false
        val fraction = if (durationMs > 0) fromMs.toFloat() / durationMs else 0f
        lastReport = Report(fraction)
        progress = fraction
        paused = false
        seekedWhilePaused = false
        closeFrameSeeker(wait = false)
        // An option rather than a seek, which libVLC loses while it is starting.
        val options = if (fromMs > 0) listOf(":start-time=%.3f".format(Locale.ROOT, fromMs / 1000.0)) else emptyList()
        player.play(file.absolutePath, noAudio = isMuted, options = options)
    }

    private fun seekToFrame(frame: Int) {
        val seeker = frameSeeker ?: return
        showsReplay = false
        pausedFrame = frame
        seekedWhilePaused = true
        progress = timeline.fractionOf(frame)
        seeker.seek(timeline.timeMsOf(frame))
    }

    fun closeFrameSeeker(wait: Boolean) {
        frameSeeker?.close(wait)
        frameSeeker = null
    }
}

/**
 * Sets up real libVLC (through Vlc.kt's own JNA binding) playback of [file] - the same engine the
 * standalone VLC app uses - hardware-decoded and frame-paced by libVLC itself, unlike the earlier
 * FFmpegFrameGrabber-based pipeline (software decode with a hand-rolled, drift-prone frame clock)
 * which still looked choppy even after forcing hardware decoder names. Requires VLC to be
 * installed on the machine - see Vlc.kt for where it's looked up.
 * Rendering stays headless (no AWT/Swing video surface): libVLC's video callbacks write each
 * decoded frame into native memory, which Vlc.kt copies into a BufferedImage that is then handed
 * to Compose. No manual audio pipeline either - libVLC plays the audio track itself through its own
 * output, to the Windows default playback device unless [audioOutputDeviceId] pins a specific
 * mmdevice one (see AppViewModel.audioOutputDeviceId for why that's needed). At its end, the
 * video either stays on its last frame ([pauseAtEnd]: standalone [VideoScreen] or manual playlist), or calls [onEnded]
 * (a [PlaylistVideoSlide] advancing an automated slideshow).
 */
@Composable
private fun rememberVideoPlayerState(file: File, pauseAtEnd: Boolean, audioOutputDeviceId: String, isMuted: Boolean = false, onEnded: () -> Unit = {}): VideoPlayerState {
    val state = remember(file) { VideoPlayerState(file, isMuted) }

    DisposableEffect(file) {
        val factory = VlcInstance()
        val player = factory.newPlayer()
        state.audioDevices = factory.audioDevices()
        // Before play(): with a module name, libVLC stores this as the "mmdevice-audio-device"
        // variable the output reads when it's created on the first decoded audio frame. Only a
        // non-empty id is pinned - "" means leave the default alone (see the LaunchedEffect below
        // for the mid-playback path, which handles "" itself).
        if (audioOutputDeviceId.isNotEmpty()) player.setOutputDevice("mmdevice", audioOutputDeviceId)
        // Mirrors CameraSync3D's per-item "muted" flag (PlaylistItem.isMuted): silences this
        // video's own audio track without touching the Windows output device/volume. Done with the
        // ":no-audio" media option (see play() below), not setMute: libVLC's mute is process-wide
        // on Windows and would also silence the playlist soundtrack.

        // Each decoded frame arrives as a BufferedImage reused by the player, so it's converted to
        // an ImageBitmap (a copy) right here.
        player.setFrameListener(state::onPlayerFrame)
        player.onPositionChanged = { newPosition -> state.onPlayerPosition(newPosition.coerceIn(0f, 1f)) }
        player.onFinished = { if (pauseAtEnd) state.reachedEnd = true else onEnded() }
        player.onError = { state.playbackFailed = true }
        state.mediaPlayer = player
        player.play(file.absolutePath, noAudio = isMuted)

        onDispose {
            state.mediaPlayer = null
            state.closeFrameSeeker(wait = true)
            player.release()
            factory.release()
        }
    }

    LaunchedEffect(state, state.reachedEnd) {
        if (state.reachedEnd) state.pauseAtEnd()
    }

    // Asked from here: libVLC must not be called from its own callbacks.
    LaunchedEffect(state) {
        while (state.durationMs <= 0 && !state.playbackFailed) {
            state.durationMs = state.mediaPlayer?.lengthMs ?: 0
            delay(200.milliseconds)
        }
    }

    // Mid-playback switch when the user picks a device in the "Audio output" dialog, so it takes
    // effect audibly right away rather than only from the next video. A null module means "apply
    // to the live audio output" (libVLC's aout_DeviceSet), which also accepts "" to go back to
    // the Windows default - it's just a no-op while no output exists yet (e.g. on this effect's
    // very first run right after play(), where the pre-play path above already covers it). Runs
    // on the Compose thread, not libVLC's event thread, so no MediaPlayer.submit() is needed.
    LaunchedEffect(state, audioOutputDeviceId) {
        state.mediaPlayer?.setOutputDevice(null, audioOutputDeviceId)
    }

    // An unplayable video never reaches onFinished, so an automated slideshow would otherwise stay
    // stuck on it forever: advance once VideoFailedToast has had time to be read.
    LaunchedEffect(state, state.playbackFailed) {
        if (state.playbackFailed) {
            Analytics.logEvent("app_error", mapOf("type" to "video_playback"))
            if (!pauseAtEnd) {
                delay(VideoFailedAdvanceDelay)
                onEnded()
            }
        }
    }

    return state
}

@Composable
private fun VideoPlayerSurface(
    file: File,
    state: VideoPlayerState,
    isHalfWidth: Boolean,
    isMuted: Boolean,
    mode3D: Boolean,
    audioOutputDeviceId: String,
    onAudioOutputDeviceChosen: (String) -> Unit,
    onExitFullscreen: () -> Unit,
    onNextImage: (() -> Unit)? = null,
    onPreviousImage: (() -> Unit)? = null,
    photoFilters: PhotoFilterMenu? = null,
    showSettingsMenu: Boolean = true,
    onAudioDevicesKnown: (List<AudioDevice>) -> Unit = {},
    onExtractPicture: ((currentFrame: suspend () -> Pair<ImageBitmap, Long>?) -> Unit)? = null,
    saveToast: SaveToast? = null,
    infoPanel: VideoInfoPanel? = null,
    showReplayButton: Boolean = false,
) {
    // Reported by InfoPanel, see ImageScreen's.
    var infoPanelDialogOpen by remember(file) { mutableStateOf(false) }
    val dialogShown = infoPanel != null && (infoPanelDialogOpen || infoPanel.deletePromptShown)
    // Reported up for the 2D remote control window's own "Audio output" picker (see
    // RemoteControlWindow.kt), which lives outside this screen. Runs after
    // rememberVideoPlayerState's DisposableEffect has filled state.audioDevices.
    LaunchedEffect(state) { onAudioDevicesKnown(state.audioDevices) }
    Stereo3DCursorHost(
        mode3D = mode3D,
        // The mouse wheel is an alias of the Next/Previous arrow keys, as in ImageScreen.
        onScroll = { delta ->
            if (!dialogShown) {
                if (delta > 0) onNextImage?.invoke() else if (delta < 0) onPreviousImage?.invoke()
            }
        },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val halfWidthDp = maxWidth / 2
            // Kept from one video to the next, so that the controls don't move while the panel loads.
            var infoPanelWidth by remember { mutableStateOf(0.dp) }
            val controlsPlacement = ControlsPlacement(halfWidthDp, if (infoPanel?.visible == true) infoPanelWidth else 0.dp, mode3D)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                state.frameBitmap?.let { bitmap ->
                    VideoFrame(bitmap, mode3D, isHalfWidth)
                }
            }
            VideoFailedToast(visible = state.playbackFailed && state.frameBitmap == null)
            SaveResultToast(saveToast)
            // Not under a dialog: a click on it could reach them (see InfoPanel's panelHidden).
            if (LocalCursorVisible.current && !dialogShown) {
                StereoVideoControls(
                    state.paused, state.onTogglePause, state.progress, state.dragProgress,
                    state.onScrub, state.onScrubEnd, state.onStepFrames, halfWidthDp, controlsPlacement, mode3D, isMuted, state.timeLabel,
                    onExtractPicture = onExtractPicture?.takeIf { state.canPickFrames }?.let { extract -> { extract(state::currentFrame) } },
                )
            }
            if (showReplayButton && state.showsReplay && !dialogShown) ReplayButtonOverlay(mode3D, state.onTogglePause)
            RawEditedLabelOverlay(file, mode3D)
            if (showSettingsMenu) VideoSettingsMenuOverlay(
                mode3D, onExitFullscreen, onNextImage, onPreviousImage,
                photoFilters = photoFilters,
                onToggleInfoPanel = infoPanel?.onToggle,
                audioDevices = state.audioDevices,
                audioOutputDeviceId = audioOutputDeviceId,
                onAudioOutputDeviceChosen = onAudioOutputDeviceChosen,
            )
            if (infoPanel != null) VideoInfoPanelOverlay(
                file, mode3D, infoPanel, dialogShown,
                bottomPadding = if (controlsPlacement.fitsBesidePanel) InfoPanelMargin else VideoInfoPanelBottomPadding,
                onWidthChanged = { infoPanelWidth = it },
                onPanelDialogOpenChanged = { infoPanelDialogOpen = it },
            )
        }
    }
}

/** Inside the Stereo3DCursorHost, like all that can be clicked. */
@Composable
private fun VideoInfoPanelOverlay(
    file: File,
    mode3D: Boolean,
    panel: VideoInfoPanel,
    dialogShown: Boolean,
    bottomPadding: Dp,
    onWidthChanged: (Dp) -> Unit,
    onPanelDialogOpenChanged: (Boolean) -> Unit,
) {
    LaunchedEffect(dialogShown) {
        panel.onDialogShownChanged(dialogShown)
        // The closed dialog had the focus.
        if (!dialogShown) panel.onRequestKeyboardFocus()
    }
    DisposableEffect(Unit) { onDispose { panel.onDialogShownChanged(false) } }
    var updatedToken by remember(file) { mutableStateOf(0) }
    var updateFailedToken by remember(file) { mutableStateOf(0) }
    if (panel.visible) {
        InfoPanel(
            file,
            mode3D = mode3D,
            onDialogOpenChanged = onPanelDialogOpenChanged,
            onExifUpdated = { updatedToken++ },
            onExifUpdateFailed = { updateFailedToken++ },
            tools = PhotoToolsUiState(isAligning = panel.isBusy),
            actions = panel.actions,
            deletePromptShown = panel.deletePromptShown,
            bottomPadding = bottomPadding,
            onWidthChanged = onWidthChanged,
        )
    }
    ExifUpdatedToast(updatedToken)
    ExifUpdateFailedToast(updateFailedToken)
    if (panel.deletePromptShown) DeletePhotoDialog(file, mode3D, panel.actions, onDismiss = panel.onDeletePromptDismissed)
}

/**
 * Standalone video playback (file-association double-click, or a video picked directly) - played
 * once, then a button in the middle of the screen plays it again. There's no per-item [isHalfWidth][PlaylistItem.isHalfWidth] flag outside a playlist, so
 * the video itself says whether it is half-width if it was aligned by this app, else the global "My content is in full-width
 * images" setting ([contentFullWidth]) does, same as ImageScreen's photo viewing; 3D mode ([mode3D]) says
 * whether the display needs a squeezed frame - see [VideoFrameHalf].
 */
@Composable
fun VideoScreen(
    file: File,
    contentFullWidth: Boolean,
    mode3D: Boolean,
    audioOutputDeviceId: String,
    onAudioOutputDeviceChosen: (String) -> Unit,
    onExitFullscreen: () -> Unit,
    onNextImage: (() -> Unit)? = null,
    onPreviousImage: (() -> Unit)? = null,
    photoFilters: PhotoFilterMenu? = null,
    showSettingsMenu: Boolean = true,
    onAudioDevicesKnown: (List<AudioDevice>) -> Unit = {},
    onExtractPicture: ((currentFrame: suspend () -> Pair<ImageBitmap, Long>?) -> Unit)? = null,
    saveToast: SaveToast? = null,
    infoPanel: VideoInfoPanel? = null,
) {
    VideoPlayerSurface(
        file,
        rememberVideoPlayerState(file, pauseAtEnd = true, audioOutputDeviceId = audioOutputDeviceId),
        isHalfWidth = rememberRecordedHalfWidth(file) ?: !contentFullWidth,
        photoFilters = photoFilters,
        isMuted = false,
        mode3D = mode3D,
        audioOutputDeviceId = audioOutputDeviceId,
        onAudioOutputDeviceChosen = onAudioOutputDeviceChosen,
        onExitFullscreen = onExitFullscreen,
        onNextImage = onNextImage,
        onPreviousImage = onPreviousImage,
        showSettingsMenu = showSettingsMenu,
        onAudioDevicesKnown = onAudioDevicesKnown,
        onExtractPicture = onExtractPicture,
        saveToast = saveToast,
        infoPanel = infoPanel,
        showReplayButton = true,
    )
}

/**
 * A video mid-playlist (Playlist Show).
 * [pauseAtEnd] keeps the last frame on screen (a manual/non-automated playlist, where the user goes to the next
 * item); when false, [onEnded] fires once playback naturally finishes so the caller can advance the slideshow,
 * mirroring CameraSync3D's confirmed SlideshowViewModel behavior. In both cases, no play button in the middle at
 * the end, unlike [VideoScreen]: the one of the controls plays the video again. Unlike
 * standalone [VideoScreen], this also gets the settings menu's Next/Previous rows (see
 * [VideoSettingsMenuOverlay]) - ImageScreen's photo slides already have them, so a video slide
 * should let the user skip past it with the mouse too, not just the keyboard.
 *
 * [mode3D] (3D mode, output: does the display need a squeezed frame) and [isHalfWidth]
 * (input: is this particular item's source already squeezed) are independent - see [VideoFrame].
 */
@Composable
fun PlaylistVideoSlide(
    file: File,
    pauseAtEnd: Boolean,
    isHalfWidth: Boolean,
    isMuted: Boolean,
    mode3D: Boolean,
    audioOutputDeviceId: String,
    onAudioOutputDeviceChosen: (String) -> Unit,
    onEnded: () -> Unit,
    onExitFullscreen: () -> Unit,
    onNextImage: () -> Unit,
    onPreviousImage: () -> Unit,
    showSettingsMenu: Boolean = true,
    onAudioDevicesKnown: (List<AudioDevice>) -> Unit = {},
) {
    VideoPlayerSurface(
        file,
        rememberVideoPlayerState(file, pauseAtEnd = pauseAtEnd, audioOutputDeviceId = audioOutputDeviceId, isMuted = isMuted, onEnded = onEnded),
        isHalfWidth = isHalfWidth,
        isMuted = isMuted,
        mode3D = mode3D,
        audioOutputDeviceId = audioOutputDeviceId,
        onAudioOutputDeviceChosen = onAudioOutputDeviceChosen,
        onExitFullscreen = onExitFullscreen,
        onNextImage = onNextImage,
        onPreviousImage = onPreviousImage,
        showSettingsMenu = showSettingsMenu,
        onAudioDevicesKnown = onAudioDevicesKnown,
    )
}

/**
 * Crops the combined L+R video frame apart and draws each eye-half fit and centered within its own
 * half of the window, same split as ImageScreen's `StereoImage` (see that doc for why splitting per
 * half - rather than fitting the combined bitmap as one unit - keeps the L/R split centered on each
 * half's own midpoint). A single unsplit fit (the previous behavior here) is only correct when
 * neither factor below rescales anything; once either does, the combined frame must be cropped in
 * half first, or the "shrunk" content ends up as one squeezed block with black bars down the
 * middle, half of it being the wrong eye's content bleeding into the other half's box.
 * Also draws the idle screen's custom photo or video, see IdleScreen.kt.
 */
@Composable
internal fun VideoFrame(bitmap: ImageBitmap, squeezeOutput: Boolean, isHalfWidth: Boolean) {
    val halfWidth = bitmap.width / 2
    Row(modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().weight(1f), contentAlignment = Alignment.Center) {
            VideoFrameHalf(bitmap, IntOffset(0, 0), IntSize(halfWidth, bitmap.height), squeezeOutput, isHalfWidth)
        }
        Box(Modifier.fillMaxSize().weight(1f), contentAlignment = Alignment.Center) {
            VideoFrameHalf(bitmap, IntOffset(halfWidth, 0), IntSize(halfWidth, bitmap.height), squeezeOutput, isHalfWidth)
        }
    }
}

/**
 * Draws one eye-half ([srcOffset]/[srcSize] crop of [bitmap]) fit-and-centered in its own box, same
 * "virtual effective width" trick as ImageScreen's `StereoHalfImage`, generalized to combine two
 * independent factors instead of one:
 *
 * - [isHalfWidth] (input): this item's source frame is itself squeezed/half-width and needs a 2x
 *   horizontal stretch to look right - see [PlaylistItem.isHalfWidth].
 * - [squeezeOutput] (output): 3D mode - the display wants a 2x-squeezed frame (its own hardware
 *   unsqueezes per eye) - see `AppViewModel.mode3D`.
 *
 * The two stack multiplicatively rather than needing separate cases: an already-squeezed source
 * fed to a monitor that also wants squeezed input needs no further scaling at all (the factors
 * cancel out), which falls out naturally from multiplying them instead of branching on every
 * combination.
 */
@Composable
private fun VideoFrameHalf(bitmap: ImageBitmap, srcOffset: IntOffset, srcSize: IntSize, squeezeOutput: Boolean, isHalfWidth: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val inputFactor = if (isHalfWidth) 2f else 1f
        val outputFactor = if (squeezeOutput) 0.5f else 1f
        val effectiveWidthPx = srcSize.width * inputFactor * outputFactor
        val scale = minOf(size.width / effectiveWidthPx, size.height / srcSize.height)
        val dstWidth = effectiveWidthPx * scale
        val dstHeight = srcSize.height * scale
        drawImage(
            image = bitmap,
            srcOffset = srcOffset,
            srcSize = srcSize,
            dstOffset = IntOffset(((size.width - dstWidth) / 2).toInt(), ((size.height - dstHeight) / 2).toInt()),
            dstSize = IntSize(dstWidth.toInt(), dstHeight.toInt()),
            filterQuality = FilterQuality.High,
        )
    }
}

/**
 * Play/pause button plus playback-position bar (and, while paused, [FrameSteps] buttons), duplicated on both halves and offset by
 * [ProgressBarShiftPercent] so they read correctly in 3D - same left/right-duplication technique
 * as InfoPanel/Stereo3DCursorHost. Only shown while [LocalCursorVisible] is true, i.e. in sync
 * with the auto-hiding 3D cursor. Under [mode3D] the bar is squeezed by 2 (see Mode3D.kt).
 * [placement] centers it, or moves it beside the info panel.
 */
@Composable
private fun StereoVideoControls(
    paused: Boolean,
    onTogglePause: () -> Unit,
    progress: Float?,
    dragProgress: Float?,
    onScrub: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    onStepFrames: (Int) -> Unit,
    halfWidthDp: Dp,
    placement: ControlsPlacement,
    mode3D: Boolean,
    isMuted: Boolean,
    timeLabel: String?,
    onExtractPicture: (() -> Unit)?,
) {
    val shift = halfWidthDp * ProgressBarShiftPercent
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().weight(1f)) {
            VideoControlsHalf(paused, onTogglePause, progress, dragProgress, onScrub, onScrubEnd, onStepFrames, placement, mode3D, isMuted, timeLabel, onExtractPicture, offsetX = -shift / 2)
        }
        Box(Modifier.fillMaxSize().weight(1f)) {
            VideoControlsHalf(paused, onTogglePause, progress, dragProgress, onScrub, onScrubEnd, onStepFrames, placement, mode3D, isMuted, timeLabel, onExtractPicture, offsetX = shift / 2)
        }
    }
}

@Composable
private fun VideoControlsHalf(
    paused: Boolean,
    onTogglePause: () -> Unit,
    progress: Float?,
    dragProgress: Float?,
    onScrub: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    onStepFrames: (Int) -> Unit,
    placement: ControlsPlacement,
    mode3D: Boolean,
    isMuted: Boolean,
    timeLabel: String?,
    onExtractPicture: (() -> Unit)?,
    offsetX: Dp,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset(x = offsetX + placement.start)
            .padding(bottom = ProgressBarBottomPadding),
        contentAlignment = Alignment.BottomStart
    ) {
        Column(
            modifier = Modifier
                .width(placement.width)
                .shrinkHorizontally(mode3D, TransformOrigin(0f, 0.5f))
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black.copy(alpha = 0.5f))
                .cursor3DKeepVisibleTarget()
                .padding(ControlsPadding)
                .cursor3DDepthTarget(ProgressBarShiftPercent),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // canFocus = false for the same reason as Exif3dInfoPanel's icons: a click stealing
                // keyboard focus would break Escape/arrow key handling on Main.kt's root Box.
                Box(
                    modifier = Modifier
                        .size(PlayPauseButtonSize)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.5f))
                        .focusProperties { canFocus = false }
                        .clickable(onClick = onTogglePause)
                        .cursor3DClickTarget(onTogglePause),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
                if (isMuted) {
                    Spacer(Modifier.width(12.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.VolumeOff,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
                if (progress != null) {
                    Spacer(Modifier.width(12.dp))
                    // dragProgress overrides progress while the handle is being dragged, so the bar
                    // follows the pointer even though the actual seek only fires on release
                    // (onScrubEnd) - see VideoScreen's onScrub/onScrubEnd.
                    val displayedProgress = (dragProgress ?: progress).coerceIn(0f, 1f)
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .height(ProgressBarTouchHeight)
                            .cursor3DScrubTarget(onScrub = onScrub, onScrubEnd = onScrubEnd),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(ProgressBarHeight)
                                .clip(RoundedCornerShape(ProgressBarHeight / 2))
                                .background(Color.White.copy(alpha = 0.3f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(displayedProgress)
                                    .clip(RoundedCornerShape(ProgressBarHeight / 2))
                                    .background(Color.White.copy(alpha = 0.9f))
                            )
                        }
                        Box(
                            modifier = Modifier
                                .offset(x = maxWidth * displayedProgress - ProgressHandleRadius)
                                .size(ProgressHandleRadius * 2)
                                .clip(CircleShape)
                                .background(Color.White)
                        )
                    }
                    if (paused) {
                        Spacer(Modifier.width(4.dp))
                        FrameSteps.forEach { step -> FrameStepButton(step, onStepFrames) }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().height(ControlsSecondRowHeight),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    timeLabel.orEmpty(),
                    color = Color.White,
                    fontSize = Stereo3DMinFontSize,
                    maxLines = 1,
                    // Digits of the same width: the text doesn't shake while playing.
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                )
                if (onExtractPicture != null) ExtractPictureButton(onExtractPicture)
            }
        }
    }
}

/** Round play button in the middle of the 3D screen, that is to say of each half, to play a video again after its end. */
@Composable
private fun ReplayButtonOverlay(mode3D: Boolean, onClick: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val shift = maxWidth / 2 * ReplayButtonShiftPercent
        Row(Modifier.fillMaxSize()) {
            ReplayButtonHalf(mode3D, onClick, Modifier.weight(1f).offset(x = -shift / 2))
            ReplayButtonHalf(mode3D, onClick, Modifier.weight(1f).offset(x = shift / 2))
        }
    }
}

@Composable
private fun ReplayButtonHalf(mode3D: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .shrinkHorizontally(mode3D, TransformOrigin.Center)
                .size(ReplayButtonSize)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.6f))
                .cursor3DDepthTarget(ReplayButtonShiftPercent)
                .focusProperties { canFocus = false }
                .clickable(onClick = onClick)
                .cursor3DClickTarget(onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(ReplayButtonSize * 0.7f))
        }
    }
}

@Composable
private fun ExtractPictureButton(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxHeight()
            .clip(CircleShape)
            .actionButtonBackground(enabled = true)
            .focusProperties { canFocus = false }
            .clickable(onClick = onClick)
            .cursor3DClickTarget(onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.PhotoCamera, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.video_extract_picture_button), color = Color.White, fontSize = Stereo3DMinFontSize, maxLines = 1)
    }
}

/** "1:02:03" or "2:03", followed by ".45" [withHundredths]. */
internal fun formatVideoTime(timeMs: Long, withHundredths: Boolean): String {
    val seconds = timeMs / 1000
    val minutes = seconds / 60
    val start = if (minutes >= 60) "%d:%02d".format(minutes / 60, minutes % 60) else "$minutes"
    return start + ":%02d".format(seconds % 60) + if (withHundredths) ".%02d".format(timeMs % 1000 / 10) else ""
}

/** Round button moving a paused video by [step] frames. */
@Composable
private fun FrameStepButton(step: Int, onStepFrames: (Int) -> Unit) {
    val onClick = { onStepFrames(step) }
    Box(
        modifier = Modifier
            .padding(start = 8.dp)
            .size(FrameStepButtonSize)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.5f))
            .focusProperties { canFocus = false }
            .clickable(onClick = onClick)
            .cursor3DClickTarget(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (step > 0) "+$step" else "\u2212${-step}",
            color = Color.White,
            fontSize = Stereo3DMinFontSize,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * Settings gear at the top start of each half, built from the same [SettingsMenuGear]/
 * [SettingsMenuPanel]/[SettingsMenuItemRow] pieces ImageScreen's settings menu uses - previously
 * videos had no way to reach Exit fullscreen/Next/Previous except the keyboard. Trimmed down to
 * the items that make sense for a video (no crop/align/share - those are photo-editing
 * tools with no video equivalent). [onToggleInfoPanel] is only for an aligned video. [onNextImage]/[onPreviousImage] are null for standalone
 * [VideoScreen] playback (no multi-video browsing today), which hides those rows.
 *
 * The "Audio output" row expands in place into a submenu of [audioDevices] as radio rows (their
 * VLC-localized long names, including libVLC's own "default" entry whose empty id hands control
 * back to the Windows default playback device) - picking one applies immediately, no OK step.
 */
@Composable
private fun VideoSettingsMenuOverlay(
    mode3D: Boolean,
    onExitFullscreen: () -> Unit,
    onNextImage: (() -> Unit)?,
    onPreviousImage: (() -> Unit)?,
    photoFilters: PhotoFilterMenu?,
    onToggleInfoPanel: (() -> Unit)?,
    audioDevices: List<AudioDevice>,
    audioOutputDeviceId: String,
    onAudioOutputDeviceChosen: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var audioOutputExpanded by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val halfWidth = maxWidth / 2
        // With 3D mode off (mode3D false), only the left half gets a copy, unshifted.
        val shift = if (mode3D) halfWidth * VideoSettingsMenuShiftPercent else 0.dp
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().weight(1f)) {
                VideoSettingsMenuHalf(offsetX = -shift / 2, expanded, { expanded = !expanded }, { expanded = false }, mode3D, onExitFullscreen, onNextImage, onPreviousImage, photoFilters, onToggleInfoPanel, audioOutputExpanded, { audioOutputExpanded = !audioOutputExpanded }, audioDevices, audioOutputDeviceId, onAudioOutputDeviceChosen)
            }
            Box(Modifier.fillMaxSize().weight(1f)) {
                if (mode3D) VideoSettingsMenuHalf(offsetX = shift / 2, expanded, { expanded = !expanded }, { expanded = false }, mode3D, onExitFullscreen, onNextImage, onPreviousImage, photoFilters, onToggleInfoPanel, audioOutputExpanded, { audioOutputExpanded = !audioOutputExpanded }, audioDevices, audioOutputDeviceId, onAudioOutputDeviceChosen)
            }
        }
    }
}

@Composable
private fun VideoSettingsMenuHalf(
    offsetX: Dp,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onClose: () -> Unit,
    mode3D: Boolean,
    onExitFullscreen: () -> Unit,
    onNextImage: (() -> Unit)?,
    onPreviousImage: (() -> Unit)?,
    photoFilters: PhotoFilterMenu?,
    onToggleInfoPanel: (() -> Unit)?,
    audioOutputExpanded: Boolean,
    onToggleAudioOutputExpanded: () -> Unit,
    audioDevices: List<AudioDevice>,
    audioOutputDeviceId: String,
    onAudioOutputDeviceChosen: (String) -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize().padding(start = 24.dp, top = 24.dp).offset(x = offsetX),
        contentAlignment = Alignment.TopStart,
    ) {
        Column {
            SettingsMenuGear(mode3D, VideoSettingsMenuShiftPercent, photoFilters?.favoritesOnly == true, onToggleExpanded)
            if (expanded) {
                Spacer(Modifier.height(8.dp))
                SettingsMenuPanel(mode3D, VideoSettingsMenuShiftPercent, onClickOutside = onClose) {
                    ViewerMenuRows(
                        mode3D = mode3D,
                        photoFilters = photoFilters,
                        onNextImage = onNextImage,
                        onPreviousImage = onPreviousImage,
                        onToggleInfoPanel = onToggleInfoPanel,
                        audioOutput = AudioOutputMenu(audioDevices, audioOutputDeviceId, audioOutputExpanded, onToggleAudioOutputExpanded, onAudioOutputDeviceChosen),
                        onExitFullscreen = onExitFullscreen,
                        videoAnalytics = true,
                    )
                }
            }
        }
    }
}
