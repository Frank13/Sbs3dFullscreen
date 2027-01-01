import fr.camera3d.camera.shared.EyeSide
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import fr.camera3d.camera.feature_playlists.domain.isVideoFilename
import fr.camera3d.camera.feature_playlists.ui.LocalGoogleFontsLoader
import fr.camera3d.camera.feature_playlists.ui.LocalPlaylistFonts
import fr.camera3d.camera.feature_playlists.ui.fullscreenScrollDurationMs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import sbs3dViewer.resources.Res
import sbs3dViewer.resources.crash_loop_message
import sbs3dViewer.resources.icon
import sbs3dViewer.resources.playlist_add_music_dialog_title
import sbs3dViewer.resources.playlist_add_photos_directory_dialog_title
import sbs3dViewer.resources.remote_control_window_title
import java.io.File
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import kotlin.time.Duration.Companion.milliseconds

private val Key.isShift: Boolean get() = this == Key.ShiftLeft || this == Key.ShiftRight
private val Key.isCtrl: Boolean get() = this == Key.CtrlLeft || this == Key.CtrlRight

fun main(args: Array<String>) {
    try {
        CrashReporting.install()
        runApp(args)
    } catch (t: Throwable) {
        reportStartupCrash(t)
        throw t
    }
}

// The packaged app's jpackage launcher turns any exception escaping main() into a bare "Failed to
// launch JVM" box with no stack trace, so surface the real error: shown in a dialog and saved to
// ~/sbs3dViewer-crash.log (see CrashReporting), and sent to Sentry with consent. Shown as the
// FeedbackScreen in crash-report mode, so the user can mail it to the developer with some context;
// falls back to a plain Swing dialog if Compose itself can't start (e.g. a missing jlink module).
private fun reportStartupCrash(t: Throwable) {
    val trace = t.stackTraceToString()
    CrashReporting.report(t, source = "startup")
    CrashReporting.flush()
    if (runCatching { showStartupCrashReport(CrashReporting.scrub(trace)) }.getOrDefault(false)) return
    val _ = runCatching {
        val text = javax.swing.JTextArea(trace, 25, 100).apply { isEditable = false }
        javax.swing.JOptionPane.showMessageDialog(
            null, javax.swing.JScrollPane(text), "SBS 3D Viewer - startup error", javax.swing.JOptionPane.ERROR_MESSAGE
        )
    }
}

/** Blocks until the crash report window is closed. False if it failed to compose/render. */
@OptIn(ExperimentalComposeUiApi::class)
private fun showStartupCrashReport(trace: String): Boolean {
    var failed = false
    // exitProcessOnExit = false: main() still rethrows afterwards, same as with the old dialog.
    application(exitProcessOnExit = false) {
        val exceptionHandlerFactory = remember {
            WindowExceptionHandlerFactory { _ ->
                WindowExceptionHandler { error ->
                    if (!failed) CrashReporting.report(error, source = "startup-report")
                    failed = true
                    SwingUtilities.invokeLater { exitApplication() }
                }
            }
        }
        CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides exceptionHandlerFactory) {
            Window(
                onCloseRequest = ::exitApplication,
                state = rememberWindowState(size = DpSize(900.dp, 750.dp)),
                title = "SBS 3D Viewer",
                icon = painterResource(Res.drawable.icon),
            ) {
                AppTheme {
                    FeedbackScreen(onBack = ::exitApplication, crashReport = trace, crashAtStartup = true)
                }
            }
        }
    }
    return !failed
}

private fun runApp(args: Array<String>) = application {
    // Windows launches the app with the file path as an argument when it's opened
    // via a file association (double-click, "Open with sbs3dViewer", etc.).
    val initialFile = args.firstOrNull()?.let(::File)?.takeIf { it.isFile }
    // How the app was opened: the associated file's extension (jpg/jpeg/mpo), or "none" from the Start menu/shortcut.
    val appLaunchParams = mapOf("launch_file_type" to (initialFile?.extension?.lowercase() ?: "none"))
    // A double-clicked file opens straight in the fullscreen viewer, so where it opens is decided
    // here, before the Window exists: the screen watcher is seeded synchronously (its regular poll
    // below needs the window), then FullscreenDisplayState decides - see LaunchPlan.
    val launch = remember { planLaunch(initialFile) }
    val windowState = rememberWindowState(
        placement = if (launch.openViewerNow) WindowPlacement.Maximized else WindowPlacement.Floating,
        position = launch.viewerPosition ?: WindowPosition.PlatformDefault,
    )
    val viewModel = remember { AppViewModel(initialFile.takeIf { launch.openViewerNow }, launch.watcher) }
    val coroutineScope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    // Mirrors Analytics.hasAnsweredConsent (backed by Preferences, not Compose state) so the
    // consent dialog below disappears immediately once answered, without waiting on some other
    // unrelated recomposition to notice the Preferences value changed.
    var analyticsConsentAnswered by remember { mutableStateOf(Analytics.hasAnsweredConsent) }
    remember { WhatsNewTracker.onLaunch() }
    // GA4 user properties, sent with every event so reports can be split by user setup. Kept up to
    // date as these change; declared before the app_launch effect below so that event carries them.
    LaunchedEffect(viewModel.language, viewModel.mode3D, viewModel.screenWatcher.mode, viewModel.screenWatcher.screens.size) {
        Analytics.setUserProperty("app_language", viewModel.language ?: "system")
        Analytics.setUserProperty("mode_3D", viewModel.mode3D.toString())
        Analytics.setUserProperty(
            "screen_setup",
            viewModel.screenWatcher.mode?.let { "${it.name.lowercase()}_${viewModel.screenWatcher.screens.size}" },
        )
    }
    LaunchedEffect(Unit) {
        // Vlc.isInstalled may query the registry through a child process: kept off the UI thread.
        val hasVlc = withContext(Dispatchers.IO) { runCatching { Vlc.isInstalled() }.getOrNull() }
        Analytics.setUserProperty("has_vlc", hasVlc?.toString())
        // No-ops until consent is granted - see Analytics.logEvent. Confirming the dialog below
        // fires this same event explicitly, so a first-run "Allow" still counts as a launch.
        Analytics.logEvent("app_launch", appLaunchParams)
    }
    // Announced once after an update, on the Welcome screen only (a launch via file association
    // goes straight to the viewer and must not be interrupted) and after the consent dialog.
    // The fullscreen opening waiting on FullscreenDisplayDialog's answer (see requestFullscreen),
    // null when no dialog is up. Already set at launch when a double-clicked file needs the question.
    var pendingFullscreenOpen by remember {
        mutableStateOf<(() -> Boolean)?>(
            if (launch.askDisplay && initialFile != null) ({ viewModel.onFilesChosen(listOf(initialFile)) }) else null
        )
    }
    var whatsNewRelease by remember { mutableStateOf<WhatsNewRelease?>(null) }
    var whatsNewChecked by remember { mutableStateOf(false) }
    LaunchedEffect(analyticsConsentAnswered, viewModel.screen, pendingFullscreenOpen) {
        if (!whatsNewChecked && analyticsConsentAnswered && viewModel.screen == Screen.Welcome && pendingFullscreenOpen == null) {
            whatsNewChecked = true
            whatsNewRelease = WhatsNewTracker.releaseToShow()?.also { Analytics.logEvent("whats_new_shown") }
        }
    }
    // Hoisted above key(undecorated) below (which disposes/recreates the whole Window subtree,
    // including anything remembered inside GalleryScreen) so the scroll position survives
    // Gallery -> ImageView -> Gallery round-trips.
    val galleryListState = rememberLazyListState()
    // Same hoisting for the playlist editor, so its scroll position survives PlaylistEdit ->
    // PlaylistItem -> PlaylistEdit (and playing the playlist) round-trips. Reset whenever we're
    // back on a screen a (possibly different) playlist gets opened from, so a newly opened
    // playlist starts at the top.
    var playlistEditListState by remember { mutableStateOf(LazyListState()) }
    // Same for the playlist list (PlaylistList -> PlaylistEdit/playing -> PlaylistList), reset
    // only when leaving the playlists section through the Welcome screen.
    var playlistListState by remember { mutableStateOf(LazyListState()) }
    LaunchedEffect(viewModel.screen) {
        if (viewModel.screen == Screen.PlaylistList || viewModel.screen == Screen.Welcome) {
            playlistEditListState = LazyListState()
        }
        if (viewModel.screen == Screen.Welcome) playlistListState = LazyListState()
    }
    val undecorated = viewModel.screen == Screen.ImageView || viewModel.screen == Screen.VideoView

    // Remembers the window's placement/size/position from just before entering the
    // undecorated+Maximized "fullscreen" mode, so Escape can restore it exactly instead of
    // just flipping placement back to Floating (which left the window sized to fill the
    // screen, i.e. still looking fullscreen, just with borders).
    var previousPlacement by remember { mutableStateOf(WindowPlacement.Floating) }
    var previousSize by remember { mutableStateOf(windowState.size) }
    // A launch straight onto another screen restores onto the primary one, not where the viewer is.
    var previousPosition by remember { mutableStateOf(launch.restorePosition ?: windowState.position) }

    // Where the 2D "remote control" window goes (the app's pre-fullscreen spot, so the original
    // display) while the viewer runs fullscreen on ANOTHER display - null otherwise. Hoisted above
    // key(undecorated) like the fields above, so it survives the viewer Window's recreation.
    var remoteControlBounds by remember { mutableStateOf(launch.remoteControlBounds) }
    // The screen last chosen for the viewer this session (FullscreenDisplayDialog's "just this
    // time" answer included) - with the remembered choice, where the idle window below goes.
    var lastViewerScreenId by remember { mutableStateOf<String?>(null) }
    // ImageScreen's photoUnreadable, mirrored for the remote's copy of the info panel.
    var photoUnreadable by remember { mutableStateOf(false) }
    // The viewer can also be left without exitFullscreen (e.g. deleting the last photo calls
    // AppViewModel.closeImageView directly): end remote-control mode there too, and bring the
    // window back from the other display, or the next opening would wrongly start in remote mode.
    LaunchedEffect(undecorated) {
        if (!undecorated && remoteControlBounds != null) {
            windowState.placement = previousPlacement
            windowState.size = previousSize
            windowState.position = previousPosition
            remoteControlBounds = null
        }
    }

    // Toggled open/closed by ImageScreen each time Shift or Ctrl is pressed (see
    // onPreviewKeyEvent below).
    var showImageInfoPanel by remember { mutableStateOf(false) }

    // Mirrors ImageScreen's own anyDialogShown (a confirmation dialog, the share picker, the
    // stereo-issue comment TextField, ...) - under "3D mode" these render in-scene
    // rather than as a separate native window (see Mode3D.kt), so without this,
    // onPreviewKeyEvent below would keep hijacking Escape/Space/arrow keys/"A" as app-wide
    // shortcuts instead of letting them reach the dialog's own TextField/buttons.
    var imageDialogShown by remember { mutableStateOf(false) }

    // DeletePhotoDialog, asked by the info panel's Delete button or the Del key. Shown by ImageScreen or VideoScreen,
    // or by the remote control window when there is one. Holds the photo it's about, and is dropped when
    // the photo or the screen changes. Always the same state object, as the remote window keeps callbacks setting it.
    var deletePromptFile by remember { mutableStateOf<File?>(null) }
    val deletePromptShown = deletePromptFile != null && deletePromptFile == viewModel.currentImage &&
        (viewModel.screen == Screen.ImageView || viewModel.screen == Screen.VideoView)
    LaunchedEffect(viewModel.currentImage, viewModel.screen) { deletePromptFile = null }
    // What opened it, for the photo_delete analytics event.
    var deletePromptSource by remember { mutableStateOf(AppViewModel.DeleteSource.BUTTON) }

    // The current video's audio output devices (see VideoPlayerState.audioDevices), for the 2D
    // remote control window's "Audio output" picker - the 3D viewer's own menu is hidden there.
    var videoAudioDevices by remember { mutableStateOf<List<AudioDevice>>(emptyList()) }

    // Currently-held direction keys during manual-align mode, key -> press-start timestamp (ms).
    // Plain (non-Compose-state) map: read/written from onPreviewKeyEvent and the tick loop below,
    // never needs to trigger recomposition on its own.
    val manualAlignKeyPressStart = remember { mutableMapOf<Key, Long>() }

    // Set by ImageScreen's Ctrl+wheel zoom (see its onCtrlZoomed) and reset on each Ctrl key-up,
    // so releasing a Ctrl that was held for zooming doesn't also toggle the info panel. Plain
    // (non-Compose-state) holder, same rationale as manualAlignKeyPressStart.
    val ctrlUsedForZoom = remember { booleanArrayOf(false) }
    val manualAlignDirectionKeys = remember { setOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown) }

    // Drives the accelerating nudge (viewModel.manualAlignStepPercent per second, 10x that once a
    // key's been held 5s continuously - see AlignButtonsRow's Manual Align button and the settings
    // menu's manual-align-step row) for whichever direction keys onPreviewKeyEvent below is
    // currently tracking in manualAlignKeyPressStart, independent of the OS's own key-repeat
    // rate/timing. Deltas are fractions of the eye-half's width(X)/height(Y) - see
    // PhotoToolsState.manualAlignOffsetX/Y - so, unlike the old whole-pixel version, no
    // remainder/rounding bookkeeping is needed here: the fraction accumulates continuously.
    LaunchedEffect(viewModel.photoTools.manualAlignMode) {
        if (!viewModel.photoTools.manualAlignMode) {
            manualAlignKeyPressStart.clear()
            return@LaunchedEffect
        }
        var lastTickMs = System.currentTimeMillis()
        while (true) {
            delay(50.milliseconds)
            val now = System.currentTimeMillis()
            val dtSeconds = (now - lastTickMs) / 1000f
            lastTickMs = now
            val stepFraction = viewModel.manualAlignStepPercent / 100f
            var dx = 0f
            var dy = 0f
            for ((key, pressedAtMs) in manualAlignKeyPressStart) {
                val heldMs = now - pressedAtMs
                val rateFractionPerSec = if (heldMs < 5000) stepFraction else stepFraction * 10f
                val delta = rateFractionPerSec * dtSeconds
                when (key) {
                    Key.DirectionRight -> dx += delta
                    Key.DirectionLeft -> dx -= delta
                    Key.DirectionDown -> dy += delta
                    Key.DirectionUp -> dy -= delta
                    else -> {}
                }
            }
            if (dx != 0f || dy != 0f) viewModel.nudgeManualAlign(dx, dy)
        }
    }

    // True from the moment enterFullscreen() is called until whatever's being entered is ready to
    // show (the first photo's decode, a video's first frame, or immediately for a playlist's title
    // slide) - drives FullscreenLoadingOverlay. Hoisted above key(undecorated) so it survives the
    // Window recreation that happens at the same time.
    var isEnteringFullscreen by remember { mutableStateOf(false) }
    var enteredFullscreenAtMs by remember { mutableStateOf(0L) }
    // Whether the idle window (IdleScreen.kt) is currently shown, and whether the fullscreen
    // opening in progress goes onto its display: the viewer then shows the idle screen itself
    // (instead of FullscreenLoadingOverlay's black "Opening..." screen) until the photo is ready,
    // so the 3D picture directly replaces the idle screen.
    var idleWindowShown by remember { mutableStateOf(false) }
    var enteringOverIdle by remember { mutableStateOf(false) }
    // While true the idle window is kept always-on-top, covering the viewer window that is being
    // created, moved, maximized and first drawn on its display (that new window's first frames are
    // the flash a Next/Previous never shows, since it reuses the same window) - until the photo is
    // drawn, then the viewer is brought in front of it in one step (see the viewer window's
    // LaunchedEffect(isEnteringFullscreen, idleCoversViewer)).
    var idleCoversViewer by remember { mutableStateOf(false) }
    // The user's own photo/video for the idle screen, if any (see IdleMedia.kt): one instance shared
    // by the idle window and the viewer opening over it.
    val idleMedia = remember(viewModel.idleMediaFile) { viewModel.idleMediaFile?.let(::IdleMedia) }
    // The idle window's AWT window while it exists, for IdleWindowZOrder (not Compose state).
    val idleAwtWindow = remember { arrayOfNulls<java.awt.Window>(1) }
    // The app window's AWT window while it exists, mirrored by demo mode's "Duplicate on 3D
    // screen" (DemoMirror.kt) - not Compose state either.
    val appAwtWindow = remember { arrayOfNulls<java.awt.Window>(1) }
    // Same for the remote control window (RemoteControlWindow.kt), mirrored over the viewer by
    // demo mode's Tab while the viewer runs on another display (see mirrorRemoteControl).
    val remoteAwtWindow = remember { arrayOfNulls<java.awt.Window>(1) }

    // Photo decode is often fast enough (well under a second for typical camera JPEGs) that
    // clearing isEnteringFullscreen the instant it's done makes the overlay flash for only a
    // frame or two - imperceptible rather than reassuring. Keeping it up for at least this long
    // (padding out the remainder with a delay if the real work finished sooner) makes it read as
    // a deliberate "opening..." message instead of a glitch.
    val minFullscreenLoadingMs = 500L
    val finishEnteringFullscreen = {
        // No minimum over the idle screen: it's no "opening..." message, just the idle screen staying up.
        val remaining = if (enteringOverIdle) 0L else minFullscreenLoadingMs - (System.currentTimeMillis() - enteredFullscreenAtMs)
        if (remaining > 0) {
            coroutineScope.launch {
                delay(remaining.milliseconds)
                isEnteringFullscreen = false
            }
        } else {
            isEnteringFullscreen = false
        }
        Unit
    }

    // Shared by the Escape key handler below and ImageScreen's settings-menu "exit fullscreen"
    // item, so both paths restore the window the same way.
    val exitFullscreen = {
        windowState.placement = previousPlacement
        windowState.size = previousSize
        windowState.position = previousPosition
        showImageInfoPanel = false
        isEnteringFullscreen = false
        idleCoversViewer = false
        remoteControlBounds = null
        viewModel.closeImageView()
    }

    // For a dialog shown in the remote control window, if there is one: the keyboard must reach it even
    // if the viewer had the focus, and it must be visible even if that window was minimized.
    fun focusRemoteWindow() {
        if (remoteControlBounds == null) return
        val remoteWindow = remoteAwtWindow[0] ?: return
        (remoteWindow as? java.awt.Frame)?.let { it.extendedState = it.extendedState and java.awt.Frame.ICONIFIED.inv() }
        remoteWindow.toFront()
        remoteWindow.requestFocus()
    }

    // The photo's depth map in place of the photo (D key, see DepthMap), on a plainly viewed photo only.
    val depthMapAvailable = viewModel.screen == Screen.ImageView && viewModel.playingPlaylist == null && !viewModel.isAligning &&
        viewModel.photoTools.run { !manualAlignMode && !cropMode && !spotIssuesMode && !clickAlignMode && !copyFromImageMode }
    var depthMapShown by remember(viewModel.currentImage, depthMapAvailable) { mutableStateOf(false) }
    val toggleDepthMap: (() -> Unit)? = if (depthMapAvailable) ({ depthMapShown = !depthMapShown }) else null
    // True while D is held: its auto-repeated key-downs must not toggle again.
    val depthMapKeyHeld = remember { BooleanArray(1) }

    // Shared by the viewer window's root Box and the remote control window (see
    // RemoteControlWindow.kt), so the viewer shortcuts work whichever of the two has focus.
    // True while Enter is held in the crop tool: its auto-repeated key-downs must not toggle the preview again.
    val cropEnterHeld = remember { BooleanArray(1) }
    val handleViewerKey: (KeyEvent) -> Boolean = { event ->
        val inViewer = viewModel.screen == Screen.ImageView || viewModel.screen == Screen.VideoView
        val tools = viewModel.photoTools
        // The active edit tool's own "discard" action, null when none is active.
        val cancelActiveTool: (() -> Unit)? = when {
            tools.manualAlignMode -> viewModel::cancelManualAlign
            tools.cropMode -> viewModel::cancelCrop
            tools.spotIssuesMode -> viewModel::cancelSpotIssues
            tools.clickAlignMode -> viewModel::cancelClickAlign
            tools.copyFromImageMode -> {
                {
                    viewModel.requestExitCopyFromImage()
                    // Its dialog is in the remote control window when there is one.
                    if (tools.copyExitPrompt) focusRemoteWindow()
                }
            }
            else -> null
        }
        if (imageDialogShown) {
            // Leave every key untouched (see imageDialogShown's doc) so
            // it reaches the in-scene dialog's own TextField/buttons
            // instead of being swallowed as an app-wide shortcut -
            // Escape closing the dialog, Space typing a literal space,
            // and arrow keys moving the text caret all rely on this.
            false
        } else if (cancelActiveTool != null) {
            // While an edit tool is active: Escape or Backspace (Samsung's
            // Odyssey 3D Hub seems to turn the monitor's 3D off on Escape) cancels it instead of
            // exiting fullscreen, Shift/Ctrl still toggle the info panel,
            // and every other key-down is swallowed so nothing else -
            // navigation, auto-align's "A" shortcut - can mutate state out
            // from under the pending edit. Tool-specific exceptions: Enter toggles crop's preview,
            // manual align's arrow keys feed the tick-loop LaunchedEffect
            // above, and click align repurposes Shift (held) for its
            // alignment preview (see ClickAlign.Preview) - the info panel
            // is already open there by definition, so only Ctrl toggles it.
            when {
                tools.manualAlignMode && event.key in manualAlignDirectionKeys -> {
                    when (event.type) {
                        KeyEventType.KeyDown -> { val _ = manualAlignKeyPressStart.getOrPut(event.key) { System.currentTimeMillis() } }
                        KeyEventType.KeyUp -> manualAlignKeyPressStart.remove(event.key)
                        else -> {}
                    }
                    true
                }
                tools.clickAlignMode && event.key.isShift -> {
                    when (event.type) {
                        KeyEventType.KeyDown -> viewModel.setClickAlignPreviewActive(true)
                        KeyEventType.KeyUp -> viewModel.setClickAlignPreviewActive(false)
                        else -> {}
                    }
                    true
                }
                // Same Shift-held repurposing for "Copy from image": while
                // held, the alignment is dropped to preview the result as
                // it will be saved (see PhotoToolsState.copyUnalignedPreview).
                tools.copyFromImageMode && event.key.isShift -> {
                    when (event.type) {
                        KeyEventType.KeyDown -> viewModel.setCopyUnalignedPreview(true)
                        KeyEventType.KeyUp -> viewModel.setCopyUnalignedPreview(false)
                        else -> {}
                    }
                    true
                }
                // Alias of CropRatioPicker's Preview button.
                tools.cropMode && (event.key == Key.Enter || event.key == Key.NumPadEnter) -> {
                    if (event.type == KeyEventType.KeyDown && !cropEnterHeld[0]) viewModel.toggleCropPreview()
                    cropEnterHeld[0] = event.type == KeyEventType.KeyDown
                    true
                }
                // Ctrl toggles on key-up, unless the wheel zoomed meanwhile -
                // same rule as plain viewing below, since manual/click align
                // and copy from image allow Ctrl+wheel zoom too (see ImageScreen's zoomAllowed).
                event.key.isCtrl -> {
                    if (event.type == KeyEventType.KeyUp) {
                        if (!ctrlUsedForZoom[0]) showImageInfoPanel = !showImageInfoPanel
                        ctrlUsedForZoom[0] = false
                    }
                    true
                }
                event.type != KeyEventType.KeyDown -> false
                event.key == Key.Escape || event.key == Key.Backspace -> {
                    cancelActiveTool()
                    true
                }
                event.key.isShift -> {
                    showImageInfoPanel = !showImageInfoPanel
                    true
                }
                else -> true
            }
        } else {
            // Toggles on the key-down of Shift itself (not on every
            // event where one happens to be held as a modifier), so a
            // press opens the panel and the next press closes it again -
            // holding the key no longer matters. Ctrl toggles on key-up
            // instead, and only if the wheel wasn't used while it was held,
            // since Ctrl+wheel zooms the photo (see ImageScreen's onCtrlZoomed).
            if (inViewer && event.type == KeyEventType.KeyDown && event.key.isShift) {
                showImageInfoPanel = !showImageInfoPanel
            }
            // Reset on key-up rather than key-down: holding Ctrl auto-repeats
            // key-down events, which would wipe the flag mid-zoom.
            if (inViewer && event.key.isCtrl && event.type == KeyEventType.KeyUp) {
                if (!ctrlUsedForZoom[0]) showImageInfoPanel = !showImageInfoPanel
                ctrlUsedForZoom[0] = false
            }
            if (event.key == Key.D && event.type == KeyEventType.KeyUp) depthMapKeyHeld[0] = false
            if (viewModel.screen == Screen.ImageView && (event.key == Key.AltLeft || event.key == Key.AltRight)) {
                // Alt+click measures the disparity: keep Windows from opening the window's system menu on release.
                true
            } else if (!inViewer || event.type != KeyEventType.KeyDown) {
                false
            } else when (event.key) {
                Key.Escape -> {
                    exitFullscreen()
                    true
                }
                Key.Spacebar, Key.DirectionRight -> {
                    viewModel.showNextImage()
                    true
                }
                Key.DirectionLeft -> {
                    viewModel.showPreviousImage()
                    true
                }
                Key.A -> {
                    // Runs on a background thread via performAutoAlign
                    // (same path as AlignButtonsRow's Correct zoom button),
                    // which also no-ops if a task is already running.
                    // Only meaningful for still images, not video.
                    if (viewModel.screen == Screen.ImageView) {
                        viewModel.currentImage?.let { file ->
                            coroutineScope.launch {
                                viewModel.performAutoAlign(file, AlignKind.AFFINE)
                            }
                        }
                    }
                    true
                }
                Key.D -> {
                    if (!depthMapKeyHeld[0]) toggleDepthMap?.invoke()
                    depthMapKeyHeld[0] = true
                    true
                }
                Key.Delete -> {
                    // Same conditions as the info panel's Delete button (see AlignButtonsRow):
                    // not for a video that isn't an aligned one, a playlist, a running task or an unsaved aligned preview.
                    val file = viewModel.currentImage
                    if (file != null && (viewModel.screen == Screen.ImageView || isAlignedVideo(file)) &&
                        viewModel.playingPlaylist == null && !viewModel.isAligning &&
                        tools.alignedPreview == null && !isEnteringFullscreen
                    ) {
                        deletePromptSource = AppViewModel.DeleteSource.KEY
                        deletePromptFile = file
                        // The dialog is in the remote control window when there is one.
                        focusRemoteWindow()
                    }
                    true
                }
                else -> false
            }
        }
    }

    // Undecorated + Maximized ("borderless fullscreen") rather than WindowPlacement.Fullscreen: on
    // Windows, Fullscreen puts the window into real OS exclusive full-screen mode
    // (GraphicsDevice.fullScreenWindow), which Windows auto-minimizes if the window loses focus -
    // e.g. when the 3D monitor's own "activate 3D" popup steals focus. Maximized is a normal
    // window, so it just deactivates instead of getting iconified.
    //
    // [target] (from FullscreenDisplayDialog or the remembered choice) is the screen to go
    // fullscreen on: when it isn't the one the window is on, the window is first placed inside
    // that screen's bounds - the key(undecorated) recreation then builds the new window there and
    // Windows maximizes it on that monitor - and the 2D remote control window opens where the app
    // was. If the screen's AWT bounds can't be found, it stays where it is, as before.
    fun enterFullscreen(target: ConnectedScreen? = null) {
        if (target != null) lastViewerScreenId = target.id
        previousPlacement = windowState.placement
        previousSize = windowState.size
        previousPosition = windowState.position
        val targetBounds = target
            ?.takeIf { it.gdiDeviceName != viewModel.screenWatcher.currentGdiDeviceName }
            ?.let(ScreenManager::awtBoundsOf)
        enteringOverIdle = targetBounds != null && idleWindowShown
        idleCoversViewer = enteringOverIdle && idleAwtWindow[0]?.let(IdleWindowZOrder::placeOnTop) == true
        if (targetBounds != null) {
            remoteControlBounds = RemoteControlBounds(previousPosition, previousSize)
            val (position, size) = centeredIn(targetBounds, windowState.size)
            windowState.placement = WindowPlacement.Floating
            windowState.size = size
            windowState.position = position
        }
        windowState.placement = WindowPlacement.Maximized
        isEnteringFullscreen = true
        enteredFullscreenAtMs = System.currentTimeMillis()
    }

    // Every "open in the fullscreen viewer" path goes through here. [precheck] is the part of
    // [open] that can refuse (VLC missing) - run first, so the caller's own failure toast still
    // works even when the actual opening waits on FullscreenDisplayDialog; [open] switches the
    // view model to the viewer and returns whether it did.
    fun requestFullscreen(precheck: () -> Boolean, open: () -> Boolean): Boolean {
        if (!precheck()) return false
        when (val decision = viewModel.fullscreenDisplay.decide()) {
            DisplayDecision.Ask -> pendingFullscreenOpen = open
            is DisplayDecision.Use -> if (open()) enterFullscreen(decision.target)
        }
        return true
    }

    // Shared by the viewer's InfoPanel (inside ImageScreen) and the remote control window's copy.
    fun photoToolActionsFor(file: File) = PhotoToolActions(
        onAutoAlign = { kind -> coroutineScope.launch { viewModel.performAutoAlign(file, kind) } },
        onCorrectZoom = { coroutineScope.launch { viewModel.performAutoAlign(file, AlignKind.AFFINE) } },
        onMatchColors = { reference -> coroutineScope.launch { viewModel.performColorMatch(file, reference) } },
        onStartVideoAlign = { onEnd ->
            coroutineScope.launch {
                try {
                    viewModel.performVideoAlign(file)
                } finally {
                    onEnd()
                }
            }
        },
        onVideoAlignOptionsChosen = viewModel::onVideoAlignOptionsChosen,
        onCancelVideoAlign = viewModel::cancelVideoAlign,
        onSaveAligned = { coroutineScope.launch { viewModel.performSaveAligned() } },
        onCancelAligned = viewModel::cancelAligned,
        onStartManualAlign = viewModel::startManualAlign,
        onCancelManualAlign = viewModel::cancelManualAlign,
        onSaveManualAlign = { coroutineScope.launch { viewModel.performSaveManualAlign() } },
        onStartCrop = viewModel::startCrop,
        onCropRectFinalized = viewModel::finalizeCropRect,
        onCropRatioChosen = viewModel::chooseCropRatio,
        onToggleCropPreview = viewModel::toggleCropPreview,
        onCancelCrop = viewModel::cancelCrop,
        onSaveCrop = { coroutineScope.launch { viewModel.performSaveCrop() } },
        onStartSpotIssues = viewModel::startSpotIssues,
        onSpotIssueRectAdded = viewModel::addSpotIssueRect,
        onCancelSpotIssues = viewModel::cancelSpotIssues,
        onSaveSpotIssues = { coroutineScope.launch { viewModel.performSaveSpotIssues() } },
        onStartClickAlign = viewModel::startClickAlign,
        onClickAlignPointSet = viewModel::setClickAlignPoint,
        onCancelClickAlign = viewModel::cancelClickAlign,
        onSaveClickAlign = { coroutineScope.launch { viewModel.performSaveClickAlign() } },
        onRequestClickAlignPreview = { coroutineScope.launch { viewModel.refreshClickAlignPreview() } },
        onStartCopyFromImage = viewModel::startCopyFromImage,
        onCopyAlignPointSet = viewModel::setCopyAlignPoint,
        onCopyPaintStroke = viewModel::paintCopyStroke,
        onScaleCopyBrush = viewModel::scaleCopyBrush,
        onCopyBrushChosen = viewModel::chooseCopyBrush,
        onCopyBrushRadiusChosen = viewModel::chooseCopyBrushRadius,
        onSwitchCopyDirection = viewModel::switchCopyDirection,
        onCopy3DOffChosen = viewModel::chooseCopy3DOff,
        onNewCopyAlignment = viewModel::requestNewCopyAlignment,
        onNewCopyAlignmentConfirmed = viewModel::startNewCopyAlignment,
        onNewCopyAlignmentDismissed = viewModel::dismissCopyRealignPrompt,
        onUndoCopy = viewModel::undoCopy,
        onCopyExitDismissed = viewModel::dismissCopyExitPrompt,
        onCancelCopyFromImage = viewModel::cancelCopyFromImage,
        onSaveCopyFromImage = { coroutineScope.launch { viewModel.performSaveCopyFromImage() } },
        onDeleteRequest = {
            deletePromptSource = AppViewModel.DeleteSource.BUTTON
            deletePromptFile = file
        },
        onDeleteCurrentImage = { coroutineScope.launch { viewModel.performDeleteCurrentImage(deletePromptSource) } },
        onDeleteKeepingLeft = { coroutineScope.launch { viewModel.performDeleteCurrentImage(deletePromptSource, EyeSide.LEFT) } },
        onDeleteKeepingRight = { coroutineScope.launch { viewModel.performDeleteCurrentImage(deletePromptSource, EyeSide.RIGHT) } },
    )

    // Bumped by the window exception handler below to throw away a crashed Window and compose a
    // fresh one (via the same key() that handles undecorated changes).
    var windowGeneration by remember { mutableStateOf(0) }
    var showCrashRecoveredDialog by remember { mutableStateOf(false) }
    // Scrubbed trace of the crash CrashRecoveredDialog is about, for its "Report" button.
    var lastCrashTrace by remember { mutableStateOf<String?>(null) }
    val recentWindowCrashesMs = remember { ArrayDeque<Long>() }

    // Replaces Compose's default handler (error dialog, then close the window - which, as the only
    // window, quits the app) for exceptions thrown while composing/drawing/handling input: report
    // it, then reset to Welcome in a new window. A crash loop (e.g. Welcome itself throwing) still
    // quits, after telling the user.
    @OptIn(ExperimentalComposeUiApi::class)
    val windowExceptionHandlerFactory = remember {
        WindowExceptionHandlerFactory { _ ->
            var handled = false
            WindowExceptionHandler { throwable ->
                // A broken composition keeps throwing on every frame until the window is gone.
                if (handled) return@WindowExceptionHandler
                handled = true
                CrashReporting.report(throwable, source = "window")
                val now = System.currentTimeMillis()
                recentWindowCrashesMs.addLast(now)
                while (recentWindowCrashesMs.first() < now - 30_000) recentWindowCrashesMs.removeFirst()
                // Deferred: the handler runs mid-frame, inside the very scene being torn down.
                SwingUtilities.invokeLater {
                    if (recentWindowCrashesMs.size >= 3) {
                        CrashReporting.flush()
                        val message = runCatching { runBlocking { getString(Res.string.crash_loop_message) } }
                            .getOrDefault(throwable.toString())
                        JOptionPane.showMessageDialog(null, message, "SBS 3D Viewer", JOptionPane.ERROR_MESSAGE)
                        exitApplication()
                        return@invokeLater
                    }
                    if (viewModel.screen == Screen.ImageView || viewModel.screen == Screen.VideoView) {
                        windowState.placement = previousPlacement
                        windowState.size = previousSize
                        windowState.position = previousPosition
                    }
                    showImageInfoPanel = false
                    imageDialogShown = false
                    isEnteringFullscreen = false
                    idleCoversViewer = false
                    remoteControlBounds = null
                    pendingFullscreenOpen = null
                    viewModel.resetAfterCrash()
                    lastCrashTrace = runCatching { CrashReporting.scrub(throwable.stackTraceToString()) }.getOrNull()
                    showCrashRecoveredDialog = true
                    windowGeneration++
                }
            }
        }
    }

    // The viewer's display (Extend mode) - remembered or chosen this session - and whether the app
    // window currently sits on it. Where the idle window below goes, and the target of demo mode's
    // "Duplicate on 3D screen" (its overlay button is offered only while it's another screen).
    val onIdleScreens = viewModel.screen == Screen.Welcome || viewModel.screen == Screen.Gallery
    val inViewer = viewModel.screen == Screen.ImageView || viewModel.screen == Screen.VideoView
    // Non-null while the viewer is on another display, and still during the exit's first frame
    // when it's left without exitFullscreen (see LaunchedEffect(undecorated)).
    val viewerOnOtherDisplay = remoteControlBounds != null
    val viewerDisplay: Pair<java.awt.Rectangle, Boolean>? = run {
        val watcher = viewModel.screenWatcher
        if (!watcher.needsDisplayChoice) return@run null
        val id = (if (viewerOnOtherDisplay) lastViewerScreenId else null)
            ?: viewModel.fullscreenDisplay.rememberedScreenId
            ?: lastViewerScreenId
            ?: return@run null
        val screen = watcher.distinctDesktopScreens.firstOrNull { it.id == id } ?: return@run null
        val bounds = ScreenManager.awtBoundsOf(screen) ?: return@run null
        // From the app window's own position (updated as soon as exitFullscreen moves it back),
        // not only the 2s-polled currentGdiDeviceName, which still names the 3D screen right
        // after leaving the viewer and would hide the idle window until the next poll.
        val position = windowState.position
        val size = windowState.size
        val appWindowThere = if (position is WindowPosition.Absolute && size.isSpecified) {
            bounds.contains((position.x + size.width / 2).value.toInt(), (position.y + size.height / 2).value.toInt())
        } else {
            screen.gdiDeviceName == watcher.currentGdiDeviceName
        }
        bounds to appWindowThere
    }
    // Demo mode, 3D mode on and the viewer's 3D display another screen: Tab (on any 2D screen, see
    // the root Box's key handler) starts/stops duplicating the app window there.
    val canDuplicateOn3DScreen = viewModel.demoMode && viewModel.mode3D && viewerDisplay?.second == false
    // Demo mode's mirror is up on every 2D screen (not only Welcome/Gallery), never over the viewer.
    val mirroring = canDuplicateOn3DScreen && viewModel.duplicateOn3DScreen && !inViewer
    // Demo mode while the viewer is on the 3D display and the remote control on the 2D one: Tab
    // swaps the photo/video for a live copy of the remote control, so the audience sees what the
    // presenter does there. Separate from duplicateOn3DScreen (opening a photo while duplicating
    // must show the photo) and dropped when the viewer ends.
    val canMirrorRemoteControl = viewModel.demoMode && viewModel.mode3D && viewerOnOtherDisplay && inViewer
    var mirrorRemoteControl by remember { mutableStateOf(false) }
    LaunchedEffect(canMirrorRemoteControl) { if (!canMirrorRemoteControl) mirrorRemoteControl = false }
    // Both the app window's and the remote control's keys: demo mode's Tab toggles, then the viewer shortcuts.
    val handleAppKey: (KeyEvent) -> Boolean = { event ->
        when {
            event.key != Key.Tab -> handleViewerKey(event)
            canDuplicateOn3DScreen && !inViewer -> {
                if (event.type == KeyEventType.KeyDown) {
                    viewModel.onDuplicateOn3DScreenChosen(!viewModel.duplicateOn3DScreen)
                }
                true
            }
            // Not while an in-scene dialog is up: Tab belongs to its fields then.
            canMirrorRemoteControl && !imageDialogShown -> {
                if (event.type == KeyEventType.KeyDown) {
                    mirrorRemoteControl = !mirrorRemoteControl
                    Analytics.logEvent("duplicate_remote_control_on_3d_screen", mapOf("enabled" to mirrorRemoteControl))
                }
                true
            }
            else -> handleViewerKey(event)
        }
    }

    // undecorated can only be set before the window's peer is created, so the
    // whole Window is disposed and recreated (via key()) whenever it changes.
    @OptIn(ExperimentalComposeUiApi::class)
    CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides windowExceptionHandlerFactory) {
        key(undecorated, windowGeneration) {
            Window(
                onCloseRequest = ::exitApplication,
                state = windowState,
                title = "SBS 3D Viewer",
                undecorated = undecorated,
                icon = painterResource(Res.drawable.icon),
            ) {
                LaunchedEffect(viewModel.screen) {
                    focusRequester.requestFocus()
                }

                DisposableEffect(window) {
                    appAwtWindow[0] = window
                    onDispose { if (appAwtWindow[0] === window) appAwtWindow[0] = null }
                }

                LaunchedEffect(viewModel.screen) {
                    Analytics.logScreen(viewModel.analyticsScreenName)
                }

                // Uncovers the viewer once the photo is ready (see idleCoversViewer): a short wait so
                // the decoded photo is actually drawn first, then the idle window drops its
                // always-on-top and this window comes in front of it.
                LaunchedEffect(isEnteringFullscreen, idleCoversViewer) {
                    if (idleCoversViewer && !isEnteringFullscreen) {
                        delay(150.milliseconds)
                        idleCoversViewer = false
                        val idle = idleAwtWindow[0]
                        if (idle == null || !IdleWindowZOrder.placeBelow(idle, window)) {
                            // Never leave the viewer hidden: without the idle window behind it, at
                            // worst leaving the viewer flashes black again.
                            idle?.isVisible = false
                        }
                    }
                }

                // Safety net: the viewer is undecorated + Maximized (see enterFullscreen), and if
                // Windows un-maximizes it behind our back (e.g. a shell window popping up - see
                // RecycleBin.kt), the borderless viewer shrinks to the pre-fullscreen window
                // bounds. Re-maximize then. exitFullscreen and the crash handler leave the viewer
                // screen in the same UI-thread step as their placement restore, so the screen check
                // keeps this from fighting them.
                if (undecorated) {
                    LaunchedEffect(Unit) {
                        snapshotFlow { windowState.placement }.collect { placement ->
                            val inViewer = viewModel.screen == Screen.ImageView || viewModel.screen == Screen.VideoView
                            if (inViewer && placement == WindowPlacement.Floating) {
                                windowState.placement = WindowPlacement.Maximized
                            }
                        }
                    }
                }

                // Connected-monitor polling (see ScreenWatcher's doc for why polling). Restarted with
                // each Window recreation, but the watcher itself lives in the view model, so a
                // recreation never makes the already-plugged screens read as newly connected.
                LaunchedEffect(Unit) {
                    var hwnd = ScreenManager.windowHandle(window)
                    while (true) {
                        if (hwnd == null) hwnd = ScreenManager.windowHandle(window)
                        val handle = hwnd
                        val result = withContext(Dispatchers.IO) { viewModel.screenWatcher.poll(handle) }
                        viewModel.screenWatcher.apply(result)
                        delay(2000.milliseconds)
                    }
                }

                LaunchedEffect(viewModel.alignToast) {
                    viewModel.alignToast?.let { toast ->
                        if (!toast.success) Analytics.logEvent("app_error", mapOf("type" to if (toast.colorMatch) "color_match" else "align"))
                    }
                }

                LaunchedEffect(viewModel.saveToast) {
                    viewModel.saveToast?.let { toast ->
                        if (!toast.success) Analytics.logEvent("app_error", mapOf("type" to "save"))
                    }
                }

                LaunchedEffect(viewModel.share.toast) {
                    // Only ever bumped on Share.EmailResult.FAILED - see ShareToast's doc comment.
                    if (viewModel.share.toast != null) Analytics.logEvent("app_error", mapOf("type" to "share"))
                }

                // Clears isEnteringFullscreen for the paths that don't decode a photo (a playlist's
                // title/end slide, a standalone video, or a video mid-playlist - VideoScreen/
                // PlaylistVideoSlide show their own black screen until the first frame arrives). The
                // photo path instead clears it via ImageScreen's onImageLoaded.
                LaunchedEffect(viewModel.screen, viewModel.playlistSlideKind, viewModel.currentPlaylistItem) {
                    if (isEnteringFullscreen &&
                        (viewModel.screen == Screen.VideoView ||
                            (viewModel.screen == Screen.ImageView && viewModel.playlistSlideKind != null &&
                                (viewModel.playlistSlideKind != PlaylistSlideKind.PHOTO || viewModel.currentPlaylistItem?.isVideo == true)))
                    ) {
                        finishEnteringFullscreen()
                    }
                }

                // Decodes the immediate Next/Previous neighbors into ImageDecodeCache ahead of time,
                // so a Next/Previous press usually lands on an already-decoded bitmap instead of
                // blocking on a fresh disk read + JPEG decode - see ImageScreen's use of the same
                // cache. Harmless to run for a playlist's title/end slide (currentImage is null there,
                // index just out of imageFiles' bounds) or a video (ImageDecodeCache.warm no-ops on
                // non-photo extensions).
                // Pre-reads the EXIF3D favorite/warning flags of the whole selection into
                // Exif3dFlagsCache, so the photo filters (see AppViewModel.visiblePhotos) hit the cache
                // instead of parsing every file's EXIF on the UI thread at each Next/Previous. Also tells
                // which files are half-width before they are shown, playlists included.
                LaunchedEffect(viewModel.screen, viewModel.imageFiles) {
                    if (viewModel.screen == Screen.ImageView || viewModel.screen == Screen.VideoView) {
                        val files = viewModel.imageFiles
                        withContext(Dispatchers.IO) { Exif3dFlagsCache.warm(files) }
                    }
                }

                LaunchedEffect(viewModel.screen, viewModel.imageFiles, viewModel.currentImageIndex) {
                    if (viewModel.screen == Screen.ImageView) {
                        viewModel.imageFiles.getOrNull(viewModel.currentImageIndex - 1)?.let(ImageDecodeCache::warm)
                        viewModel.imageFiles.getOrNull(viewModel.currentImageIndex + 1)?.let(ImageDecodeCache::warm)
                    }
                }

                // the embedded fonts (Playlist.embedFonts) and Google fonts of the playlist being played or edited
                val playlistFonts = rememberPlaylistFonts(viewModel.playingPlaylist ?: viewModel.playlistEditor.editing,
                    viewModel.playlistEditor.embeddedFontsVersion)
                CompositionLocalProvider(LocalAppLocale provides viewModel.language, LocalPlaylistFonts provides playlistFonts,
                    LocalGoogleFontsLoader provides PlaylistEmbeddedFonts.googleFontsLoader) {
                    // stringResource() re-reads Locale.getDefault() when it's newly composed,
                    // so the subtree must be recreated (via key()) whenever the language changes.
                    key(viewModel.language) {
                        AppTheme {
                            val inViewer = viewModel.screen == Screen.ImageView || viewModel.screen == Screen.VideoView
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .focusRequester(focusRequester)
                                    .focusable()
                                    .onPreviewKeyEvent(handleAppKey)
                            ) {
                                // Samsung 3D monitor sharing the desktop with other screens: its 3D
                                // mode needs it alone ("Second screen only"), so warn on the 2D entry
                                // screens. The band takes its own space under the screen content
                                // (rather than covering it), so that content's toasts/snackbars sit above it.
                                val showSamsung3DWarning = (viewModel.screen == Screen.Welcome || viewModel.screen == Screen.Gallery) &&
                                    viewModel.screenWatcher.showSamsung3DNotAloneWarning
                                // Duplicate mode letterboxes the SBS halves off-center; same band,
                                // same screens, but the Samsung warning above wins when both apply.
                                val showDuplicateWarning = (viewModel.screen == Screen.Welcome || viewModel.screen == Screen.Gallery) &&
                                    viewModel.screenWatcher.showDuplicateModeWarning
                                // Samsung 3D monitor without its Odyssey 3D Hub running: independent of
                                // the two above, so it gets its own band, stacked over theirs.
                                val showOdysseyHubWarning = (viewModel.screen == Screen.Welcome || viewModel.screen == Screen.Gallery) &&
                                    viewModel.screenWatcher.showOdysseyHubWarning
                                Column(modifier = Modifier.fillMaxSize()) {
                                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                when (viewModel.screen) {
                                    Screen.Welcome -> WelcomeScreen(
                                        window = window,
                                        language = viewModel.language,
                                        onLanguageChosen = viewModel::onLanguageChosen,
                                        autoAlignOptions = viewModel.autoAlignOptions,
                                        onAutoAlignOptionsChosen = viewModel::onAutoAlignOptionsChosen,
                                        audioOutputDeviceId = viewModel.audioOutputDeviceId,
                                        onAudioOutputDeviceChosen = viewModel::onAudioOutputDeviceChosen,
                                        halveLeftRightImages = viewModel.halveLeftRightImages,
                                        onHalveLeftRightImagesChosen = viewModel::onHalveLeftRightImagesChosen,
                                        mode3D = viewModel.mode3D,
                                        onMode3DChosen = viewModel::onMode3DChosen,
                                        demoMode = viewModel.demoMode,
                                        onDemoModeChosen = viewModel::onDemoModeChosen,
                                        idleMediaFile = viewModel.idleMediaFile,
                                        idleMediaHalfWidth = viewModel.idleMediaHalfWidth,
                                        idleMediaFailed = idleMedia?.failed == true,
                                        onIdleMediaChosen = viewModel::onIdleMediaChosen,
                                        onIdleMediaHalfWidthChosen = viewModel::onIdleMediaHalfWidthChosen,
                                        demoDuplicating = viewModel.duplicateOn3DScreen.takeIf { canDuplicateOn3DScreen },
                                        screens = viewModel.screenWatcher.screens,
                                        screenMode = viewModel.screenWatcher.mode,
                                        currentScreenGdiDeviceName = viewModel.screenWatcher.currentGdiDeviceName,
                                        onFilesChosen = { files ->
                                            requestFullscreen(
                                                precheck = { hideEyeVideos(files).firstOrNull()?.extension?.lowercase() !in VideoExtensions || viewModel.requireVlc() },
                                                open = { viewModel.onFilesChosen(files) },
                                            )
                                        },
                                        fullscreenDisplayId = viewModel.fullscreenDisplay.rememberedScreenId,
                                        onFullscreenDisplayChosen = viewModel.fullscreenDisplay::setRemembered,
                                        onOpenPlaylistList = { viewModel.openPlaylistList() },
                                        onOpenGallery = { folder -> viewModel.openGallery(folder) },
                                        onOpenAbout = { viewModel.openAbout() },
                                        onOpenFeedback = { viewModel.openFeedback() },
                                    )

                                    Screen.About -> AboutScreen(onBack = { viewModel.closeAbout() })

                                    Screen.Feedback -> FeedbackScreen(
                                        onBack = { viewModel.closeFeedback() },
                                        crashReport = viewModel.feedbackCrashReport,
                                        crashAtStartup = false,
                                    )

                                    Screen.Gallery -> {
                                        val changeFolderDialogTitle = stringResource(Res.string.playlist_add_photos_directory_dialog_title)
                                        GalleryScreen(
                                            groups = viewModel.gallery.groups,
                                            expandedGroups = viewModel.gallery.expandedGroups,
                                            listState = galleryListState,
                                            scrollTarget = viewModel.gallery.scrollTarget,
                                            onScrollTargetConsumed = { viewModel.consumeGalleryScrollTarget() },
                                            onToggleGroup = { path -> viewModel.toggleGalleryGroup(path) },
                                            onOpenImage = { group, index ->
                                                requestFullscreen(
                                                    precheck = { group.files.getOrNull(index)?.let { !isVideoFilename(it.name) || viewModel.requireVlc() } ?: false },
                                                    open = {
                                                        viewModel.openGalleryImage(group, index).also { opened ->
                                                            // The info panel offers to align a stereo video, from its first frames. Read once
                                                            // opened: the filters may have opened the aligned video instead.
                                                            val isStereoVideo = viewModel.currentImage?.let(StereoVideoAlign::eyeVideosOf) != null
                                                            if (opened && isStereoVideo) showImageInfoPanel = true
                                                        }
                                                    },
                                                )
                                            },
                                            onBack = {
                                                if (viewModel.gallery.pickerMode) viewModel.cancelGalleryPicker() else viewModel.closeGallery()
                                            },
                                            pickerMode = viewModel.gallery.pickerMode,
                                            selectedFiles = viewModel.gallery.selectedFiles,
                                            onToggleSelect = { file -> viewModel.toggleGallerySelection(file) },
                                            onConfirmSelection = { coroutineScope.launch { viewModel.confirmGalleryPicker() } },
                                            onChangeFolder = {
                                                chooseDirectory(window = window, title = changeFolderDialogTitle)?.let { folder ->
                                                    viewModel.changeGalleryPickerFolder(folder)
                                                    coroutineScope.launch { galleryListState.scrollToItem(0) }
                                                }
                                            },
                                        )
                                    }

                                    Screen.PlaylistList -> PlaylistsScreen(
                                        window = window,
                                        onImportPlaylist = { folder ->
                                            viewModel.importPlaylistFolder(folder)
                                        },
                                        playlists = viewModel.playlistEditor.all,
                                        onBack = { viewModel.closePlaylistList() },
                                        onRefresh = { viewModel.refreshPlaylistList() },
                                        onOpenPlaylist = { playlist -> viewModel.openPlaylistForEdit(playlist) },
                                        onPlayPlaylist = { playlist ->
                                            requestFullscreen(
                                                precheck = { viewModel.canPlayPlaylist(playlist) },
                                                open = { viewModel.playPlaylist(playlist) },
                                            )
                                        },
                                        onCreatePlaylist = { name ->
                                            viewModel.startCreatePlaylist(name)
                                        },
                                        canCreatePlaylist = viewModel::canCreatePlaylist,
                                        listState = playlistListState,
                                        isLoading = viewModel.playlistEditor.isLoadingList,
                                        writeError = viewModel.playlistEditor.writeError,
                                        onWriteErrorShown = viewModel.playlistEditor::consumeWriteError,
                                    )

                                    Screen.PlaylistEdit -> viewModel.playlistEditor.editing?.let { playlist ->
                                        val addPhotosDirectoryDialogTitle = stringResource(Res.string.playlist_add_photos_directory_dialog_title)
                                        val addMusicDialogTitle = stringResource(Res.string.playlist_add_music_dialog_title)
                                        PlaylistScreen(
                                            playlist = playlist,
                                            lazyListState = playlistEditListState,
                                            onAddMusic = {
                                                val files = chooseMusicFiles(window = window, title = addMusicDialogTitle, extensions = arrayOf("mp3", "m4a", "wav", "ogg", "flac"))
                                                if (files.isNotEmpty()) coroutineScope.launch { viewModel.addSoundtrackToEditingPlaylist(files) }
                                            },
                                            onRemoveSoundtrackItem = viewModel::removeSoundtrackItem,
                                            onAddPhotos = {
                                                // Straight to the gallery picker on the gallery's folder; the folder
                                                // chooser only shows the first time, before any gallery folder is known.
                                                (rememberedGalleryDirectory() ?: chooseDirectory(window = window, title = addPhotosDirectoryDialogTitle))?.let { folder ->
                                                    viewModel.openGalleryForPicking(folder)
                                                }
                                            },
                                            onPlay = {
                                                requestFullscreen(
                                                    precheck = { viewModel.playlistEditor.editing?.let(viewModel::canPlayPlaylist) ?: false },
                                                    open = { viewModel.playEditingPlaylist() },
                                                )
                                            },
                                            onBack = { viewModel.closePlaylistEdit() },
                                            onEditName = viewModel::modifyPlaylistName,
                                            canRenamePlaylist = viewModel::canRenamePlaylist,
                                            onModifyDefaultDuration = viewModel::modifyDefaultDuration,
                                            onModifyIsAutomated = viewModel::modifyIsAutomated,
                                            onModifyScrollSpeedLimitPercent = viewModel::modifyScrollSpeedLimitPercent,
                                            onModifySubtitle = viewModel::modifySubtitle,
                                            onModifyTitleZPercent = viewModel::modifyTitleZPercent,
                                            onModifySubtitleZPercent = viewModel::modifySubtitleZPercent,
                                            onModifyTitleStyle = viewModel::modifyTitleStyle,
                                            onModifySubtitleStyle = viewModel::modifySubtitleStyle,
                                            onModifyCredits = viewModel::modifyCredits,
                                            onModifyCreditsZPercent = viewModel::modifyCreditsZPercent,
                                            onModifyCreditsStyle = viewModel::modifyCreditsStyle,
                                            onModifyCreditsPlacement = viewModel::modifyCreditsPlacement,
                                            onModifyIsCommentTts = viewModel::modifyIsCommentTts,
                                            onModifyTtsLanguage = viewModel::modifyTtsLanguage,
                                            onModifyEmbedFonts = viewModel::modifyEmbedFonts,
                                            onReorderPhotos = viewModel::applyPhotosReorder,
                                            onDelete = viewModel::deletePlaylist,
                                            onOpenPlaylistItem = { index -> viewModel.openPlaylistItem(index) },
                                            indexRecovery = viewModel.playlistEditor.indexRecovery,
                                            onRestoreIndex = viewModel.playlistEditor::restoreIndex,
                                            onDismissIndexRecovery = viewModel.playlistEditor::dismissIndexRecovery,
                                            writeError = viewModel.playlistEditor.writeError,
                                            onWriteErrorShown = viewModel.playlistEditor::consumeWriteError,
                                            indexCreatedNotice = viewModel.playlistEditor.indexCreatedNotice,
                                            onIndexCreatedNoticeShown = viewModel.playlistEditor::consumeIndexCreatedNotice,
                                        )
                                    }

                                    Screen.PlaylistItem -> {
                                        val playlist = viewModel.playlistEditor.editing
                                        val index = viewModel.playlistEditor.editingItemIndex
                                        val photo = if (playlist != null && index != null) playlist.photos.getOrNull(index) else null
                                        photo?.let {
                                            PlaylistItemScreen(
                                                photo = it,
                                                isPlaylistManual = playlist != null && !playlist.isAutomated,
                                                onBack = { viewModel.closePlaylistItem() },
                                                onModifyComment = viewModel::modifyItemComment,
                                                onModifyCommentZPercent = viewModel::modifyItemCommentZPercent,
                                                onModifyCommentStyle = viewModel::modifyItemCommentStyle,
                                                onModifyDuration = viewModel::modifyItemDuration,
                                                onModifyHalfWidth = viewModel::modifyItemHalfWidth,
                                                onModifyMuted = viewModel::modifyItemMuted,
                                                onModifyFullscreenScroll = viewModel::modifyItemFullscreenScroll,
                                                onDelete = viewModel::deletePlaylistItem,
                                                writeError = viewModel.playlistEditor.writeError,
                                                onWriteErrorShown = viewModel.playlistEditor::consumeWriteError,
                                            )
                                        }
                                    }

                                    Screen.ImageView -> {
                                    viewModel.playingPlaylist?.let {
                                        PlaylistSoundtrack(
                                            playlist = it,
                                            // keeps playing over the end slide, fading out during its animation
                                            // (so only once its credits, if any, have rolled)
                                            playing = viewModel.playlistSlideKind == PlaylistSlideKind.PHOTO ||
                                                viewModel.playlistSlideKind == PlaylistSlideKind.END,
                                            fadingOut = viewModel.playlistSlideKind == PlaylistSlideKind.END && !viewModel.isCreditsRolling,
                                            mutedForVideo = viewModel.currentPlaylistItem?.let { item -> item.isVideo && !item.isMuted } == true,
                                            audioOutputDeviceId = viewModel.audioOutputDeviceId,
                                            ducked = viewModel.commentSpeech.isSpeaking,
                                        )
                                        // Comment read aloud (Playlist.isCommentTts) while its photo is shown, the next one
                                        // prepared meanwhile; a slide change cancels this effect, which stops the reading.
                                        val speechItem = viewModel.currentPlaylistItem.takeIf { viewModel.playlistSlideKind == PlaylistSlideKind.PHOTO }
                                        LaunchedEffect(it, viewModel.currentImageIndex, speechItem) {
                                            if (!it.isCommentTts) return@LaunchedEffect
                                            it.photos.getOrNull(viewModel.currentImageIndex + 1)?.takeIf { next -> next.isCommentSpoken() }?.let { next ->
                                                viewModel.commentSpeech.prefetch(next.comment, it.ttsLanguage)
                                            }
                                            if (speechItem != null && speechItem.isCommentSpoken()) {
                                                viewModel.commentSpeech.speak(speechItem.comment, it.ttsLanguage, viewModel.audioOutputDeviceId,
                                                    // the music fades down before the voice starts
                                                    leadInMs = if (it.soundtrack.isNotEmpty()) SoundtrackDuckFadeDownMs.toLong() else 0L)
                                            }
                                        }
                                    }
                                    when (viewModel.playlistSlideKind) {
                                        PlaylistSlideKind.TITLE -> if (viewModel.awaitingPlaylistStart) {
                                            // Automated playlist just opened: black + Play until the user starts it
                                            // (the remote control window holds the Play button when it's shown).
                                            PlaylistStartScreen(
                                                showPlayButton = remoteControlBounds == null,
                                                mode3D = viewModel.mode3D,
                                                onPlay = viewModel::startPlaylist,
                                            )
                                        } else viewModel.playingPlaylist?.let {
                                            if (viewModel.isAutomatedPlaylist) {
                                                LaunchedEffect(viewModel.currentImageIndex) {
                                                    delay(viewModel.slideshowIntervalMs.milliseconds)
                                                    viewModel.advanceSlideshow()
                                                }
                                            }
                                            PlaylistTitleScreen(it, mode3D = viewModel.mode3D)
                                        }
                                        PlaylistSlideKind.END -> PlaylistEndScreen(
                                            mode3D = viewModel.mode3D,
                                            creditsPlaylist = viewModel.playingPlaylist.takeIf { viewModel.isCreditsRolling },
                                            onCreditsEnded = viewModel::onCreditsEnded,
                                        )
                                        PlaylistSlideKind.PHOTO, null -> Box(Modifier.fillMaxSize()) { if (viewModel.currentPlaylistItem?.isVideo == true) {
                                            // A video slide auto-advances on natural playback end
                                            // (or stays on its last frame in a manual playlist) instead of the
                                            // fixed-duration timer below - see PlaylistVideoSlide's doc.
                                            viewModel.currentImage?.let { file ->
                                                PlaylistVideoSlide(
                                                    file = file,
                                                    pauseAtEnd = !viewModel.isAutomatedPlaylist,
                                                    isHalfWidth = viewModel.currentPlaylistItem?.isHalfWidth == true,
                                                    isMuted = viewModel.currentPlaylistItem?.isMuted == true,
                                                    mode3D = viewModel.mode3D,
                                                    audioOutputDeviceId = viewModel.audioOutputDeviceId,
                                                    onAudioOutputDeviceChosen = viewModel::onAudioOutputDeviceChosen,
                                                    onEnded = {
                                                        val endedIndex = viewModel.currentImageIndex
                                                        coroutineScope.launch {
                                                            viewModel.awaitCommentSpeechEnd()
                                                            // unless the user moved on while the comment was still read
                                                            if (viewModel.currentImageIndex == endedIndex) viewModel.advanceSlideshow()
                                                        }
                                                    },
                                                    onExitFullscreen = exitFullscreen,
                                                    onNextImage = viewModel::showNextImage,
                                                    onPreviousImage = viewModel::showPreviousImage,
                                                    showSettingsMenu = remoteControlBounds == null,
                                                    onAudioDevicesKnown = { videoAudioDevices = it },
                                                )
                                            }
                                        } else {
                                            // "force fullscreen by scrolling" photo: the slide lasts its actual scrolling
                                            // duration, only known once its images are loaded (possibly extended by the
                                            // playlist's scroll speed limit) - see FullscreenScrollStereoImage.
                                            val fullscreenScrollDurationMs = viewModel.playingPlaylist?.fullscreenScrollDurationMs(viewModel.currentPlaylistItem)
                                            var actualScrollDurationMs by remember(viewModel.currentImageIndex, viewModel.imageFiles) { mutableStateOf<Long?>(null) }
                                            if (viewModel.isAutomatedPlaylist) {
                                                LaunchedEffect(viewModel.currentImageIndex, viewModel.imageFiles, actualScrollDurationMs) {
                                                    val slideMs = if (fullscreenScrollDurationMs != null) actualScrollDurationMs ?: return@LaunchedEffect
                                                        else viewModel.slideshowIntervalMs
                                                    delay(slideMs.milliseconds)
                                                    viewModel.awaitCommentSpeechEnd()
                                                    viewModel.advanceSlideshow()
                                                }
                                            }
                                            viewModel.currentImage?.let { file ->
                                                ImageScreen(
                                                    file,
                                                    overrideBitmap = viewModel.photoTools.alignedPreview,
                                                    overrideStereoWindowZPercent = viewModel.photoTools.alignedStereoWindowPercent,
                                                    // In remote-control mode the info panel lives in the 2D remote window instead.
                                                    showInfoPanel = showImageInfoPanel && remoteControlBounds == null,
                                                    showInfoPanelItem = remoteControlBounds == null,
                                                    depthMapShown = depthMapShown,
                                                    onToggleDepthMap = toggleDepthMap,
                                                    showSettingsMenu = remoteControlBounds == null,
                                                    onPhotoUnreadableChanged = { photoUnreadable = it },
                                                    hasAlignedPreview = viewModel.photoTools.alignedPreview != null,
                                                    isAligning = viewModel.isAligning,
                                                    alignToast = viewModel.alignToast,
                                                    saveToast = viewModel.saveToast,
                                                    shareToast = viewModel.share.toast,
                                                    videoAlignToast = viewModel.videoAlignToast,
                                                    videoAlignProgress = viewModel.videoAlignProgress,
                                                    videoAlignOptions = viewModel.videoAlignOptions,
                                                    keepBestOfEachOnly = viewModel.keepBestOfEachOnly,
                                                    favoritesOnly = viewModel.favoritesOnly,
                                                    excludeStereoIssues = viewModel.excludeStereoIssues,
                                                    showPhotoFilters = viewModel.playingPlaylist == null,
                                                    showEditTools = viewModel.playingPlaylist == null,
                                                    checkLikelySideBySide = viewModel.playingPlaylist == null,
                                                    halveLeftRightImages = viewModel.halveLeftRightImages,
                                                    fullscreenScrollPhoto = viewModel.currentPlaylistItem.takeIf { fullscreenScrollDurationMs != null },
                                                    fullscreenScrollDurationMs = fullscreenScrollDurationMs,
                                                    scrollSpeedLimitPercent = viewModel.playingPlaylist?.scrollSpeedLimitPercent ?: 0f,
                                                    onFullscreenScrollDurationMs = { actualScrollDurationMs = it },
                                                    // the comment is hidden while the credits roll over the last photo
                                                    playlistComment = viewModel.currentPlaylistItem.takeIf { !viewModel.isCreditsRolling },
                                                    mode3D = viewModel.mode3D,
                                                    manualAlignMode = viewModel.photoTools.manualAlignMode,
                                                    manualAlignOffsetX = viewModel.photoTools.manualAlignOffsetX,
                                                    manualAlignOffsetY = viewModel.photoTools.manualAlignOffsetY,
                                                    manualAlignStepPercent = viewModel.manualAlignStepPercent,
                                                    cropMode = viewModel.photoTools.cropMode,
                                                    cropRect = viewModel.photoTools.cropRect,
                                                    cropRatio = viewModel.photoTools.cropRatio,
                                                    cropPreview = viewModel.photoTools.cropPreview,
                                                    spotIssuesMode = viewModel.photoTools.spotIssuesMode,
                                                    spotIssueRects = viewModel.photoTools.spotIssueRects,
                                                    clickAlignMode = viewModel.photoTools.clickAlignMode,
                                                    clickAlignLeftPoint = viewModel.photoTools.clickAlignLeftPoint,
                                                    clickAlignRightPoint = viewModel.photoTools.clickAlignRightPoint,
                                                    clickAlignPreviewActive = viewModel.photoTools.clickAlignPreviewActive,
                                                    clickAlignPreview = viewModel.photoTools.clickAlignPreview,
                                                    copyDirection = viewModel.photoTools.copyDirection,
                                                    copyAlignLeftPoint = viewModel.photoTools.copyAlignLeftPoint,
                                                    copyAlignRightPoint = viewModel.photoTools.copyAlignRightPoint,
                                                    copyMask = viewModel.photoTools.copyMask,
                                                    copyLayers = viewModel.photoTools.copyLayers,
                                                    copyRealignPrompt = viewModel.photoTools.copyRealignPrompt,
                                                    copyExitPrompt = viewModel.photoTools.copyExitPrompt,
                                                    copyUnalignedPreview = viewModel.photoTools.copyUnalignedPreview,
                                                    copyBrushRadius = viewModel.photoTools.copyBrushRadius,
                                                    copyBrush = viewModel.photoTools.copyBrush,
                                                    showCopy3DButton = viewModel.mode3D,
                                                    copy3DOff = viewModel.photoTools.copy3DOff,
                                                    // Operated from the 2D remote window instead (see RemoteCopyEditor).
                                                    copyDisplayOnly = remoteControlBounds != null,
                                                    pendingNavigation = viewModel.pendingNavigation,
                                                    onConfirmSaveAlignedAndNavigate = {
                                                        coroutineScope.launch { viewModel.confirmSaveAlignedAndNavigate() }
                                                    },
                                                    onDiscardAlignedPreviewAndNavigate = viewModel::discardAlignedPreviewAndNavigate,
                                                    onCancelPendingNavigation = viewModel::cancelPendingNavigation,
                                                    onKeepBestOfEachOnlyChosen = viewModel::onKeepBestOfEachOnlyChosen,
                                                    onFavoritesOnlyChosen = viewModel::onFavoritesOnlyChosen,
                                                    onExcludeStereoIssuesChosen = viewModel::onExcludeStereoIssuesChosen,
                                                    onHalveLeftRightImagesChosen = viewModel::onHalveLeftRightImagesChosen,
                                                    onMode3DChosen = viewModel::onMode3DChosen,
                                                    // Hidden while a playlist plays, like the align tools it applies to.
                                                    autoAlignMenu = if (viewModel.playingPlaylist == null) {
                                                        AutoAlignOptionsMenu(viewModel.autoAlignOptions, viewModel::onAutoAlignOptionsChosen)
                                                    } else null,
                                                    onManualAlignStepPercentChosen = viewModel::onManualAlignStepPercentChosen,
                                                    onExitFullscreen = exitFullscreen,
                                                    onNextImage = viewModel::showNextImage,
                                                    onPreviousImage = viewModel::showPreviousImage,
                                                    onToggleInfoPanel = { showImageInfoPanel = !showImageInfoPanel },
                                                    onCtrlZoomed = { ctrlUsedForZoom[0] = true },
                                                    lastShareType = viewModel.share.lastType,
                                                    lastShareDestination = viewModel.share.lastDestination,
                                                    onShareChosen = { type, destination ->
                                                        coroutineScope.launch { viewModel.performShare(type, destination) }
                                                    },
                                                    photoToolActions = photoToolActionsFor(file),
                                                    // In the 2D remote window instead when there is one, like the info panel.
                                                    deletePromptShown = deletePromptShown && remoteControlBounds == null,
                                                    onDeletePromptDismissed = { deletePromptFile = null },
                                                    onImageLoaded = finishEnteringFullscreen,
                                                    onRequestKeyboardFocus = { focusRequester.requestFocus() },
                                                    onDialogShownChanged = { imageDialogShown = it },
                                                )
                                            }
                                        }
                                        // credits rolling over the last photo, after its normal duration (see AppViewModel.isCreditsRolling)
                                        if (viewModel.isCreditsRolling) viewModel.playingPlaylist?.let {
                                            PlaylistCreditsRoll(it, viewModel.mode3D, viewModel::onCreditsEnded)
                                        }
                                        }
                                    }
                                    }

                                    Screen.VideoView -> viewModel.currentImage?.let { file ->
                                        VideoScreen(
                                            file,
                                            contentFullWidth = viewModel.halveLeftRightImages,
                                            mode3D = viewModel.mode3D,
                                            audioOutputDeviceId = viewModel.audioOutputDeviceId,
                                            onAudioOutputDeviceChosen = viewModel::onAudioOutputDeviceChosen,
                                            onExitFullscreen = exitFullscreen,
                                            // Only when there is something else to browse.
                                            onNextImage = viewModel::showNextImage.takeIf { viewModel.imageFiles.size > 1 },
                                            onPreviousImage = viewModel::showPreviousImage.takeIf { viewModel.imageFiles.size > 1 },
                                            photoFilters = PhotoFilterMenu(
                                                viewModel.keepBestOfEachOnly, viewModel.favoritesOnly, viewModel.excludeStereoIssues,
                                                viewModel::onKeepBestOfEachOnlyChosen, viewModel::onFavoritesOnlyChosen, viewModel::onExcludeStereoIssuesChosen,
                                            ),
                                            showSettingsMenu = remoteControlBounds == null,
                                            onAudioDevicesKnown = { videoAudioDevices = it },
                                            onExtractPicture = { currentFrame ->
                                                coroutineScope.launch { viewModel.performExtractPicture(file, currentFrame) }
                                            },
                                            saveToast = viewModel.saveToast,
                                            // In remote-control mode, both are in the 2D remote window instead.
                                            infoPanel = if (isAlignedVideo(file) && remoteControlBounds == null) VideoInfoPanel(
                                                visible = showImageInfoPanel,
                                                onToggle = { showImageInfoPanel = !showImageInfoPanel },
                                                isBusy = viewModel.isAligning,
                                                actions = photoToolActionsFor(file),
                                                deletePromptShown = deletePromptShown,
                                                onDeletePromptDismissed = { deletePromptFile = null },
                                                onDialogShownChanged = { imageDialogShown = it },
                                                onRequestKeyboardFocus = { focusRequester.requestFocus() },
                                            ) else null,
                                        )
                                    }
                                }

                                // "New screen connected" toast: 3D in the viewers, 2D elsewhere. Only
                                // a fresh plug event is shown, so switching screens (which recomposes
                                // the toast from scratch) doesn't re-flash an old one. Inside the
                                // content box so the 2D one stays above the Samsung 3D warning band.
                                val newScreenEvent = viewModel.screenWatcher.newlyConnected
                                    ?.takeIf { System.currentTimeMillis() - it.atMs < 3000 }
                                if (inViewer) {
                                    ScreenConnectedStereoToast(newScreenEvent)
                                    // Only when the viewer itself is on the Samsung 3D monitor.
                                    OdysseyHubStereoToast(
                                        visible = viewModel.screenWatcher.showOdysseyHubWarning &&
                                            viewModel.screenWatcher.currentScreens.any { it.isSamsung3D },
                                    )
                                } else {
                                    ScreenConnectedToast(newScreenEvent)
                                }
                                // Demo mode's copy of the remote control, over the viewer (see mirrorRemoteControl).
                                if (inViewer && mirrorRemoteControl) {
                                    DemoMirrorScreen(source = { remoteAwtWindow[0] }, active = true) {
                                        Box(Modifier.fillMaxSize().background(Color.Black))
                                    }
                                }
                                }
                                if (showOdysseyHubWarning) {
                                    OdysseyHubWarningPanel(onClose = viewModel.screenWatcher::dismissOdysseyHubWarning)
                                }
                                if (showSamsung3DWarning) {
                                    Samsung3DNotAloneWarningPanel(onClose = viewModel.screenWatcher::dismissSamsung3DNotAloneWarning)
                                } else if (showDuplicateWarning) {
                                    LaunchedEffect(viewModel.screenWatcher.screenSetKey) {
                                        viewModel.screenWatcher.onDuplicateModeWarningShown()
                                    }
                                    DuplicateModeWarningPanel(onClose = viewModel.screenWatcher::dismissDuplicateModeWarning)
                                }
                                }

                                if (isEnteringFullscreen && inViewer) {
                                    if (enteringOverIdle) IdleScreen(viewModel.mode3D, idleMedia, viewModel.idleMediaHalfWidth) else FullscreenLoadingOverlay()
                                }

                                if (viewModel.playlistEditor.isCopying) {
                                    CopyingFilesOverlay()
                                }

                                if (viewModel.showVlcMissingSheet) {
                                    VlcMissingSheet(onDismiss = viewModel::dismissVlcMissingSheet)
                                }

                                whatsNewRelease?.let { release ->
                                    WhatsNewDialog(release, onDismiss = {
                                        whatsNewRelease = null
                                        Analytics.logEvent("whats_new_dismissed")
                                    })
                                }

                                // After the consent dialog, so a launch needing both doesn't stack them.
                                val pendingOpen = pendingFullscreenOpen
                                if (pendingOpen != null && analyticsConsentAnswered) {
                                    FullscreenDisplayDialog(
                                        screens = viewModel.screenWatcher.screens,
                                        currentGdiDeviceName = viewModel.screenWatcher.currentGdiDeviceName,
                                        onChosen = { screen, rememberChoice ->
                                            pendingFullscreenOpen = null
                                            val other = screen.gdiDeviceName != viewModel.screenWatcher.currentGdiDeviceName
                                            if (rememberChoice) viewModel.fullscreenDisplay.setRemembered(screen.id)
                                            Analytics.logEvent(
                                                "fullscreen_display_chosen",
                                                mapOf("choice" to if (other) "other" else "current", "remembered" to rememberChoice),
                                            )
                                            if (pendingOpen()) enterFullscreen(screen)
                                        },
                                        onDismiss = {
                                            pendingFullscreenOpen = null
                                            Analytics.logEvent("fullscreen_display_chosen", mapOf("choice" to "dismissed", "remembered" to false))
                                        },
                                    )
                                }

                                if (!analyticsConsentAnswered) {
                                    AnalyticsConsentDialog(onAnswered = { granted ->
                                        Analytics.setConsent(granted)
                                        analyticsConsentAnswered = true
                                        if (granted) Analytics.logEvent("app_launch", appLaunchParams)
                                    })
                                }

                                if (showCrashRecoveredDialog) {
                                    CrashRecoveredDialog(
                                        onDismiss = { showCrashRecoveredDialog = false },
                                        onReport = {
                                            showCrashRecoveredDialog = false
                                            Analytics.logEvent("crash_report_opened")
                                            viewModel.openFeedback(lastCrashTrace)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // The idle screen (IdleScreen.kt) on the viewer's display (see viewerDisplay above) while
        // the app is on the Welcome/Gallery screens of another display (Extend mode) - or, with demo
        // mode's "Duplicate on 3D screen", the mirror of any 2D screen (DemoMirror.kt).
        // Kept alive (and, once shown, visible) UNDER the fullscreen viewer when the viewer runs on
        // that display, so leaving the viewer uncovers it at once instead of flashing black while a
        // new window is created.
        val idleScreen: java.awt.Rectangle? = viewerDisplay?.let { (bounds, appWindowThere) ->
            when {
                viewerOnOtherDisplay && (inViewer || onIdleScreens) -> bounds
                (onIdleScreens || mirroring) && !appWindowThere -> bounds
                else -> null
            }
        }
        if (idleMedia != null) {
            IdleMediaEffects(
                media = idleMedia,
                windowExists = idleScreen != null,
                // Until the viewer uncovers itself, the idle screen is still what's on that display.
                playing = idleWindowShown && (onIdleScreens || isEnteringFullscreen) && !mirroring,
            )
        }
        if (idleScreen != null) {
            key(idleScreen) {
                // Maximized on that screen, exactly like the viewer (see enterFullscreen): a window
                // sized by hand from the AWT bounds can end up a few pixels off when the screens'
                // DPI scaling differ, moving its midline off the screen's center - so both eye-halves
                // no longer line up, very visibly on a half-width display that stretches each half 2x.
                val idleWindowState = rememberWindowState(
                    placement = WindowPlacement.Maximized,
                    position = centeredIn(idleScreen, DpSize.Unspecified).first,
                    size = centeredIn(idleScreen, DpSize.Unspecified).second,
                )
                // Created hidden, then shown once autoRequestFocus is off (like the remote control
                // window), so it never takes the keyboard focus away from the app window. First shown
                // on Welcome/Gallery (or while mirroring) only - a window first shown while the viewer
                // is up would pop up over it - then it stays visible under the viewer.
                var idleReady by remember { mutableStateOf(false) }
                var idleShown by remember { mutableStateOf(false) }
                val idleVisible = idleReady && (onIdleScreens || mirroring || idleShown)
                LaunchedEffect(idleVisible) {
                    if (idleVisible) idleShown = true
                    idleWindowShown = idleVisible
                }
                DisposableEffect(Unit) { onDispose { idleWindowShown = false } }
                Window(
                    onCloseRequest = {},
                    state = idleWindowState,
                    visible = idleVisible,
                    title = "SBS 3D Viewer",
                    undecorated = true,
                    focusable = false,
                    icon = painterResource(Res.drawable.icon),
                ) {
                    LaunchedEffect(Unit) {
                        window.isAutoRequestFocus = false
                        idleReady = true
                    }
                    DisposableEffect(window) {
                        idleAwtWindow[0] = window
                        onDispose { if (idleAwtWindow[0] === window) idleAwtWindow[0] = null }
                    }
                    if (mirroring || (viewModel.duplicateOn3DScreen && canDuplicateOn3DScreen)) {
                        // Paused under the viewer (inViewer), keeping its last frame, so leaving the
                        // viewer uncovers the mirror rather than the idle screen.
                        DemoMirrorScreen(source = { appAwtWindow[0] }, active = mirroring) {
                            IdleScreen(viewModel.mode3D, idleMedia, viewModel.idleMediaHalfWidth)
                        }
                    } else {
                        IdleScreen(viewModel.mode3D, idleMedia, viewModel.idleMediaHalfWidth)
                    }
                }
            }
        }

        // The 2D "remote control" on the original display while the viewer runs fullscreen on
        // another one (see remoteControlBounds / RemoteControlWindow.kt). Outside key(undecorated),
        // so the viewer Window's recreations don't recreate it.
        val remote = remoteControlBounds
        if (remote != null && (viewModel.screen == Screen.ImageView || viewModel.screen == Screen.VideoView)) {
            val remoteWindowState = rememberWindowState(position = remote.position, size = remote.size)
            // Created hidden, then shown once autoRequestFocus is off, so it doesn't take the
            // keyboard focus away from the viewer window that is opening at the same time.
            var remoteVisible by remember { mutableStateOf(false) }
            val remoteFocusRequester = remember { FocusRequester() }
            Window(
                onCloseRequest = exitFullscreen,
                state = remoteWindowState,
                visible = remoteVisible,
                title = stringResource(Res.string.remote_control_window_title),
                icon = painterResource(Res.drawable.icon),
            ) {
                LaunchedEffect(Unit) {
                    window.isAutoRequestFocus = false
                    remoteVisible = true
                }
                DisposableEffect(window) {
                    remoteAwtWindow[0] = window
                    onDispose { if (remoteAwtWindow[0] === window) remoteAwtWindow[0] = null }
                }
                CompositionLocalProvider(LocalAppLocale provides viewModel.language) {
                    key(viewModel.language) {
                        AppTheme {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .focusRequester(remoteFocusRequester)
                                    .focusable()
                                    .onPreviewKeyEvent(handleAppKey),
                            ) {
                                // Also when the copy tool's editor replaces the controls and back: the button
                                // that had the focus is then gone, and the keys would no longer get here.
                                LaunchedEffect(viewModel.photoTools.copyFromImageMode) { remoteFocusRequester.requestFocus() }
                                val file = viewModel.currentImage
                                RemoteControlContent(
                                    viewModel = viewModel,
                                    photoToolActions = remember(file) { file?.let { photoToolActionsFor(it) } ?: PhotoToolActions() },
                                    deletePromptShown = deletePromptShown,
                                    onDeletePromptDismissed = { deletePromptFile = null },
                                    photoUnreadable = photoUnreadable,
                                    onCtrlZoomed = { ctrlUsedForZoom[0] = true },
                                    onRequestKeyboardFocus = { remoteFocusRequester.requestFocus() },
                                    onExitFullscreen = exitFullscreen,
                                    onToggleDepthMap = toggleDepthMap,
                                    onDialogOpenChanged = { imageDialogShown = it },
                                    videoAudioDevices = videoAudioDevices,
                                    onShareChosen = { type, destination ->
                                        coroutineScope.launch { viewModel.performShare(type, destination) }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
