import fr.camera3d.camera.shared.EyeSide
import fr.camera3d.camera.shared.StereoDeleteKind
import fr.camera3d.camera.feature_edit.colormatch.ColorMatchReference
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import fr.camera3d.camera.feature_edit.autoalign.NearFarDisparity
import fr.camera3d.camera.feature_edit.autoalign.AutoAlignOptions
import fr.camera3d.camera.feature_playlists.domain.CreditsPlacement
import fr.camera3d.camera.feature_playlists.domain.FullscreenScroll
import fr.camera3d.camera.feature_playlists.domain.Playlist
import fr.camera3d.camera.feature_playlists.domain.PlaylistItem
import fr.camera3d.camera.feature_playlists.domain.TextStyleConfig
import fr.camera3d.camera.feature_playlists.domain.isVideoFilename
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import fr.camera3d.camera.feature_edit.videoalign.VideoAlignAspect
import fr.camera3d.camera.feature_edit.videoalign.VideoAlignHeight
import fr.camera3d.camera.feature_edit.videoalign.VideoAlignMode
import fr.camera3d.camera.feature_edit.videoalign.VideoAlignOptions
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

enum class Screen { Welcome, About, Feedback, Gallery, PlaylistList, PlaylistEdit, PlaylistItem, ImageView, VideoView }

/**
 * Mirrors CameraSync3D's SlideshowViewModel.UiType: a playlist slideshow is a title slide,
 * then its photos, then an end slide - not just a bare loop over image files.
 */
enum class PlaylistSlideKind { TITLE, PHOTO, END }

// The file extensions the viewer opens (lowercase) - shared by WelcomeScreen's file chooser, the
// file-association launch below and ImageDecodeCache. Keep build.gradle.kts' fileAssociation(...)
// list and packaging/msix/AppxManifest.xml in sync when adding a photo format.
internal val PhotoExtensions = setOf("jpg", "jpeg", "mpo")
internal val VideoExtensions = setOf("mp4", "mov", "mkv", "avi")

/**
 * One auto-align/correct-zoom attempt's outcome - see AppViewModel.alignToast. [zoomScale]/
 * [rotationDegrees] are only populated for a successful [AlignKind.AFFINE] ("Correct Zoom") run -
 * see AutoAlign.AutoAlignResult - so AlignResultToast can report what was actually detected.
 * [readFailed] marks a failure where the photo itself couldn't be read/decoded (see
 * AppViewModel.tryReadPhoto), so the toast doesn't misreport it as "not enough matching features".
 * [nearFar]: both kinds' near/infinity disparities after alignment (pixels of an aligned eye-half), shown as % of
 * [displayWidth], the width on a 16:9 display if [target16x9] - see AutoAlign.AutoAlignResult.
 */
data class AlignToast(
    val success: Boolean,
    val token: Int,
    val zoomScale: Float? = null,
    val rotationDegrees: Float? = null,
    val readFailed: Boolean = false,
    val nearFar: NearFarDisparity? = null,
    val displayWidth: Double = 0.0,
    val target16x9: Boolean = false,
    // From the "Match colors" tool rather than an alignment - see AppViewModel.performColorMatch.
    val colorMatch: Boolean = false,
)

/**
 * One "Save" button attempt's outcome - see AppViewModel.saveToast. [exifError] is only
 * meaningful when [success] is true: an align/crop/spot-issues/keep-half save can write valid
 * pixels while still failing to carry the original's EXIF (in particular the Exif3d "3D
 * characteristics") across - see SavedFile/Exif.copyExif, whose failure message this carries
 * verbatim for display. Defaults to null so callers that save without going through that
 * pipeline (e.g. nothing currently) don't need to pass it. [readFailed]: same meaning as
 * [AlignToast.readFailed]. [deleteFailed]: a delete, not a save, failed.
 * [fileName]: tells the name of the saved file, for a picture extracted from a video.
 */
data class SaveToast(val success: Boolean, val token: Int, val exifError: String? = null, val readFailed: Boolean = false, val deleteFailed: Boolean = false, val fileName: String? = null)

enum class VideoAlignResult { SAVED, NO_MATCH, VLC_MISSING, FAILED }

/** Outcome of AppViewModel.performVideoAlign; [fileName] only when saved. */
data class VideoAlignToast(val result: VideoAlignResult, val token: Int, val fileName: String = "")

/** Outcome of AppViewModel.importPlaylistFolder - the two failures get distinct WelcomeScreen dialogs. */
enum class ImportPlaylistResult { IMPORTED, ALREADY_EXISTS, READ_FAILED }

/**
 * A Next/Previous navigation blocked by an unsaved auto-align/correct-zoom preview (see
 * AppViewModel.pendingNavigation) - ImageScreen shows a Save/Discard/Cancel dialog for it instead
 * of navigating straight away, so the preview (visible only in memory - see
 * PhotoToolsState.alignedPreview) isn't silently lost.
 */
enum class PendingNavigationDirection { NEXT, PREVIOUS }

// Every persisted setting AppViewModel owns directly (Gallery/Share/PlaylistEditor each keep their
// own, in their own files) - see Preferences.kt's BooleanPref/FloatPref/StringPref.
private val halveLeftRightImagesPref = BooleanPref("halveLeftRightImages", true)
private val keepBestOfEachOnlyPref = BooleanPref("keepBestOfEachOnly", false)
private val favoritesOnlyPref = BooleanPref("favoritesOnly", false)
private val excludeStereoIssuesPref = BooleanPref("excludeStereoIssues", false)
private val mode3DPref = BooleanPref("mode3D", true)
// AutoAlignOptions.toText(). The key dates from when there was only a window mode, whose names parse() still reads.
private val autoAlignOptionsPref = StringPref("alignWindowMode", "")
private val videoAlignModePref = EnumPref("videoAlignMode", VideoAlignOptions().mode, VideoAlignMode::valueOf)
private val videoAlignAspectPref = EnumPref("videoAlignAspect", VideoAlignOptions().aspect, VideoAlignAspect::valueOf)
private val videoAlignHeightPref = EnumPref("videoAlignHeight", VideoAlignOptions().height, VideoAlignHeight::valueOf)
private val videoAlignHalfWidthPref = BooleanPref("videoAlignHalfWidth", VideoAlignOptions().halfWidth)
private val demoModePref = BooleanPref("demoMode", false)
private val idleMediaPathPref = StringPref("idleMediaPath", "")
private val idleMediaHalfWidthPref = BooleanPref("idleMediaHalfWidth", false)
private val audioOutputDeviceIdPref = StringPref("audioOutputDeviceId", "")

/** Pause between the end of a comment reading and the next slide, when the reading extended the slide (same as CameraSync3D). */
private const val SpeechEndGapMs = 1000L

// Range for AppViewModel.manualAlignStepPercent/onManualAlignStepPercentChosen - the settings
// dialog's stepper row only offers ManualAlignStepIncrement-sized steps within this range.
// Defaults to the minimum (0.5%), fine enough to still allow precise nudges.
private const val MinManualAlignStepPercent = 0.5f
private const val MaxManualAlignStepPercent = 10f
private val manualAlignStepPercentPref = FloatPref("manualAlignStepPercent", MinManualAlignStepPercent)

/**
 * Holds the app's screen/navigation state and the logic to mutate it, decoupled from the
 * `Window`/`WindowState` concerns (undecorated, placement) that stay in Main.kt since those
 * are tied directly to the Window composable's lifecycle.
 *
 * Gallery/Share/PlaylistEditor-specific state lives in their own sibling holders ([gallery]/
 * [share]/[playlistEditor], mirroring [photoTools]) rather than as more mutableStateOf properties
 * here - each is a large, self-contained cluster of fields/methods used from exactly one screen,
 * so grouping them keeps this class down to the state genuinely shared across screens (current
 * screen/file selection, filters, per-photo edit tools, pending navigation).
 */
class AppViewModel(
    initialFile: File?,
    // Connected monitors + the one the window is on, polled from Main.kt - see ScreenWatcher's doc.
    // A parameter so Main.kt can seed it at launch, before deciding where a double-clicked file opens.
    val screenWatcher: ScreenWatcher = ScreenWatcher(),
) {
    var screen by mutableStateOf(
        when {
            initialFile == null -> Screen.Welcome
            // Without VLC a launched video can't play: land on Welcome, where the missing-VLC sheet is raised (see init)
            initialFile.extension.lowercase() in VideoExtensions -> if (Vlc.isInstalled()) Screen.VideoView else Screen.Welcome
            else -> Screen.ImageView
        }
    )
        private set
    var imageFiles by mutableStateOf(initialFile?.let { listOf(it) } ?: emptyList())
        private set
    var currentImageIndex by mutableStateOf(0)
        private set
    var language by mutableStateOf<String?>(null)
        private set
    // Where Correct Zoom / Vertical / Homography auto align put the stereo window (Welcome settings):
    // infinity at 1/30 of the width, the nearest point at the window, or not moved - see AutoAlign.placeWindow.
    var autoAlignOptions by mutableStateOf(AutoAlignOptions.parse(autoAlignOptionsPref.load()))
        private set
    // Toggled from ImageScreen's settings menu: when true, showNextImage/showPreviousImage/
    // advanceSlideshow skip over any photo that isn't the highest raw/edited version in its group
    // (see GalleryScreen.kt's bestVersionsOnly). Persisted (keepBestOfEachOnlyPref below)
    // since it's a durable viewing preference, not tied to the current session.
    var keepBestOfEachOnly by mutableStateOf(keepBestOfEachOnlyPref.load())
        private set
    // Toggled from ImageScreen's settings menu: when true, showNextImage/showPreviousImage/
    // advanceSlideshow skip over any photo whose EXIF3D "favorite" flag isn't set (see
    // Exif3d.getFavoriteFromExif). Combines with keepBestOfEachOnly/excludeStereoIssues (see
    // visiblePhotos). Persisted (favoritesOnlyPref above) for the same reason as
    // keepBestOfEachOnly: it's a durable viewing preference, not tied to the current session.
    var favoritesOnly by mutableStateOf(favoritesOnlyPref.load())
        private set
    // Toggled from ImageScreen's settings menu: when true, showNextImage/showPreviousImage/
    // advanceSlideshow skip over any photo whose EXIF3D "warning" (stereo issue) flag is set (see
    // Exif3d.getWarningFromExif). Combines with keepBestOfEachOnly/favoritesOnly (see
    // visiblePhotos). Persisted (excludeStereoIssuesPref above) for the same reason as
    // keepBestOfEachOnly: it's a durable viewing preference, not tied to the current session.
    var excludeStereoIssues by mutableStateOf(excludeStereoIssuesPref.load())
        private set
    // "My content is in full-width images" (settings menus): true = each eye-half of the user's
    // photos/videos is stored at its real proportions (Full-SBS); false = half-width (squeezed)
    // content. Combined with mode3D (3D mode, the display side) by ImageScreen.kt's
    // imageScaleX into the horizontal scale actually applied: in 3D mode full-width content is
    // squeezed 2x, in 2D half-width content is stretched 2x. Persisted
    // (halveLeftRightImagesPref above) and defaults to on, the common case.
    var halveLeftRightImages by mutableStateOf(halveLeftRightImagesPref.load())
        private set
    // Toggled from ImageScreen's settings menu: when true, every UI control overlay (the settings
    // menu icon/panel, the raw/edited label, the info panel, and every confirmation dialog) is
    // squeezed horizontally by 2 and, for dialogs, duplicated per half - the same treatment
    // full-width photos get. A Half-SBS 3D monitor's hardware unsqueezes the
    // whole frame per eye, so without this, controls that aren't part of the photo would read
    // stretched 2x wide - see Mode3D.kt. Persisted (mode3DPref above) for the
    // same reason as halveLeftRightImages: it depends on the user's monitor, not the current
    // viewing session. Defaults on, like halveLeftRightImages, to match the common Half-SBS setup.
    var mode3D by mutableStateOf(mode3DPref.load())
        private set
    // Welcome settings' "Demo mode" (persisted, off by default): offers the "Duplicate on 3D
    // screen" switch on the Welcome screen when the viewer's 3D display is another screen.
    var demoMode by mutableStateOf(demoModePref.load())
        private set
    // Welcome settings' "3D idle screen": the SBS photo or video shown by IdleScreen.kt instead of the
    // title and logo (null = those), and whether its eye-halves are half-width (squeezed) - its own
    // flag rather than halveLeftRightImages, like PlaylistItem.isHalfWidth. Persisted.
    var idleMediaFile by mutableStateOf(idleMediaPathPref.load().takeIf { it.isNotEmpty() }?.let(::File))
        private set
    var idleMediaHalfWidth by mutableStateOf(idleMediaHalfWidthPref.load())
        private set
    // Demo mode's switch: while on, the idle window on the 3D display (see Main.kt / DemoMirror.kt)
    // mirrors the 2D app window, flat, once per eye-half. Session-only, never persisted, so a
    // demo setup doesn't keep mirroring the next time the app starts.
    var duplicateOn3DScreen by mutableStateOf(false)
        private set
    // Set from ImageScreen's settings dialog (opened via the settings menu's "Settings" row): how
    // far one continuous arrow-key hold nudges the pending manual-align offset per second, as a
    // percentage of the eye-half's width (horizontal)/image height (vertical) instead of a fixed
    // pixel count - see
    // PhotoToolsState.manualAlignOffsetX/Y and Main.kt's tick loop, which multiplies this rate by
    // 10 once a direction key has been held 5s continuously (unchanged acceleration behavior).
    // Persisted (manualAlignStepPercentPref above) for the same reason as
    // halveLeftRightImages: it's a durable editing preference, not tied to the current session.
    var manualAlignStepPercent by mutableStateOf(manualAlignStepPercentPref.load())
        private set
    // Set from VideoScreen's settings menu ("Audio output" row): the libVLC mmdevice device id
    // video playback sends its audio to, or "" to follow the Windows default playback device.
    // Exists because libVLC follows the Windows default, and on the user's 3D setup (laptop with
    // its own screen disabled, the 3D monitor as sole display - required for 3D mode) Windows
    // makes the monitor's display-audio output the default, which has no audible speakers -
    // so a pinned device is the only way to get sound out of the laptop speakers there.
    // Persisted (audioOutputDeviceIdPref above) for the same reason as halveLeftRightImages:
    // it depends on the user's hardware, not the current viewing session.
    var audioOutputDeviceId by mutableStateOf(audioOutputDeviceIdPref.load())
        private set
    // Only set when imageFiles came from a playlist with isAutomated=true; drives the
    // auto-advance timer in Main.kt. Plain file selections never auto-advance.
    var isAutomatedPlaylist by mutableStateOf(false)
        private set
    var slideshowIntervalMs by mutableStateOf(10_000L)
        private set
    // True from the moment an automated playlist is opened until the user presses Play (or Space/
    // Right): ImageView then shows PlaylistStartScreen (a black screen + Play button) instead of the
    // title slide, whose timer doesn't run yet - leaves the 3D monitor time to switch into 3D
    // before the slideshow starts. See startPlaylist.
    var awaitingPlaylistStart by mutableStateOf(false)
        private set
    // True while an auto-align/correct-zoom/save task is running on a background thread - drives
    // the disabled state of AlignButtonsRow's three buttons so a task can't be re-triggered (or
    // overlap with another one) before it finishes.
    var isAligning by mutableStateOf(false)
        private set

    // Set by showNextImage/showPreviousImage instead of navigating immediately when an
    // auto-align/correct-zoom preview is pending (see photoTools.alignedPreview) - drives
    // ImageScreen's Save/Discard/Cancel dialog. Cleared by confirmSaveAndNavigate/
    // discardAlignedPreviewAndNavigate/cancelPendingNavigation.
    var pendingNavigation by mutableStateOf<PendingNavigationDirection?>(null)
        private set

    // The three mutually-exclusive per-photo edit tools (manual align, crop, spot stereo issues)
    // plus the pending auto-align/correct-zoom preview - see PhotoToolsState's own doc comment for
    // why this is a single object rather than nine separate mutableStateOf properties here.
    val photoTools = PhotoToolsState()

    // GalleryScreen's state - see GalleryState's own doc comment.
    val gallery = GalleryState()

    // The settings-menu "Share" dialog's state - see ShareState's own doc comment.
    val share = ShareState()

    // Which display the fullscreen viewer opens on, remembered per screen set - see FullscreenDisplayState.
    val fullscreenDisplay = FullscreenDisplayState(screenWatcher)

    // The PlaylistList/PlaylistEdit/PlaylistItem screens' state - see PlaylistEditorState's own doc comment.
    val playlistEditor = PlaylistEditorState()

    // Bumped on every auto-align/correct-zoom attempt (success or failure) so ImageScreen's toast
    // can (re)trigger even when the same outcome repeats back-to-back - see applyAlignedPreview.
    var alignToast by mutableStateOf<AlignToast?>(null)
        private set
    private var alignToastCounter = 0
    // Bumped on every "Save" attempt (success or failure) so ImageScreen's toast can (re)trigger
    // even when the same outcome repeats back-to-back - see performSaveAligned.
    var saveToast by mutableStateOf<SaveToast?>(null)
        private set
    private var saveToastCounter = 0

    val currentImage: File? get() = imageFiles.getOrNull(currentImageIndex)

    // imageFiles is built 1:1 from playingPlaylist.photos (see onPlaylistChosen/playPlaylist), so
    // currentImageIndex indexes directly into it while a playlist is playing; null for a plain
    // file selection or while on the title/end slide.
    val currentPlaylistItem: PlaylistItem? get() = playingPlaylist?.photos?.getOrNull(currentImageIndex)

    // The playlist currently playing in ImageView (title/photos/end slides), null when ImageView
    // shows a plain file selection instead - mirrors CameraSync3D's SlideshowViewModel.playlist.
    var playingPlaylist by mutableStateOf<Playlist?>(null)
        private set

    /** Reads the playlist photo comments aloud when Playlist.isCommentTts is on - driven from Main.kt's ImageView. */
    val commentSpeech = CommentSpeech()

    /**
     * The end of an automated slide (its duration elapsed or its video ended) while its comment is still
     * read aloud: waits for the reading to end, plus a short gap, before the caller moves on - like
     * CameraSync3D's SlideshowViewModel.continueSlideshowAfterSpeech. Returns at once otherwise.
     */
    suspend fun awaitCommentSpeechEnd() {
        if (!commentSpeech.isSpeaking) return
        snapshotFlow { commentSpeech.isSpeaking }.first { !it }
        delay(SpeechEndGapMs)
    }

    // currentImageIndex ranges over -1 (title slide) .. imageFiles.size (end slide) while a
    // playlist is playing, and 0..imageFiles.lastIndex for a plain file selection.
    val playlistSlideKind: PlaylistSlideKind?
        get() = playingPlaylist?.let {
            when {
                currentImageIndex < 0 -> PlaylistSlideKind.TITLE
                currentImageIndex >= imageFiles.size -> PlaylistSlideKind.END
                else -> PlaylistSlideKind.PHOTO
            }
        }

    // Index of the slide the playlist credits roll on (the last photo, or the end slide = imageFiles.size),
    // see isCreditsRolling - mirrors CameraSync3D's SlideshowViewModel.isCreditsRolling.
    private var creditsSlideIndex by mutableStateOf<Int?>(null)

    /** True while the playlist credits roll, over the last photo or on the end slide (see Playlist.creditsPlacement). */
    val isCreditsRolling: Boolean
        get() = playingPlaylist != null && creditsSlideIndex == currentImageIndex

    fun onLanguageChosen(languageTag: String?) {
        language = languageTag
    }

    fun onAutoAlignOptionsChosen(value: AutoAlignOptions) {
        autoAlignOptions = value
        autoAlignOptionsPref.save(value.toText())
    }

    fun onKeepBestOfEachOnlyChosen(value: Boolean) {
        keepBestOfEachOnly = value
        keepBestOfEachOnlyPref.save(value)
        if (value) snapToVisiblePhoto()
    }

    fun onFavoritesOnlyChosen(value: Boolean) {
        favoritesOnly = value
        favoritesOnlyPref.save(value)
        if (value) snapToVisiblePhoto()
    }

    fun onExcludeStereoIssuesChosen(value: Boolean) {
        excludeStereoIssues = value
        excludeStereoIssuesPref.save(value)
        if (value) snapToVisiblePhoto()
    }

    fun onHalveLeftRightImagesChosen(value: Boolean) {
        halveLeftRightImages = value
        halveLeftRightImagesPref.save(value)
    }

    fun onMode3DChosen(value: Boolean) {
        photoTools.chooseCopy3DOff(false)
        mode3D = value
        mode3DPref.save(value)
    }

    fun onDemoModeChosen(value: Boolean) {
        demoMode = value
        demoModePref.save(value)
        if (!value) duplicateOn3DScreen = false
    }

    /** Null goes back to the default title and logo. A video is refused (missing-VLC sheet) without VLC. */
    fun onIdleMediaChosen(file: File?) {
        if (file != null && file.extension.lowercase() in VideoExtensions && !requireVlc()) return
        idleMediaFile = file
        idleMediaPathPref.save(file?.absolutePath ?: "")
    }

    fun onIdleMediaHalfWidthChosen(value: Boolean) {
        idleMediaHalfWidth = value
        idleMediaHalfWidthPref.save(value)
    }

    fun onDuplicateOn3DScreenChosen(value: Boolean) {
        duplicateOn3DScreen = value
        Analytics.logEvent("duplicate_on_3d_screen", mapOf("enabled" to value))
    }

    fun onManualAlignStepPercentChosen(value: Float) {
        val clamped = value.coerceIn(MinManualAlignStepPercent, MaxManualAlignStepPercent)
        manualAlignStepPercent = clamped
        manualAlignStepPercentPref.save(clamped)
    }

    fun onAudioOutputDeviceChosen(deviceId: String) {
        audioOutputDeviceId = deviceId
        audioOutputDeviceIdPref.save(deviceId)
    }

    /**
     * Whether any of keepBestOfEachOnly/favoritesOnly/excludeStereoIssues is currently on - always
     * false while a playlist plays, since a playlist is a curated list whose items must all be shown
     * (the filters only narrow down a plain folder/file selection).
     */
    private val anyPhotoFilterActive: Boolean
        get() = playingPlaylist == null && (keepBestOfEachOnly || favoritesOnly || excludeStereoIssues)

    /**
     * The subset of [files] that passes every currently-active filter (keepBestOfEachOnly/
     * favoritesOnly/excludeStereoIssues combined with AND) - used by showNextImage/
     * showPreviousImage/advanceSlideshow/snapToVisiblePhoto to skip filtered-out photos.
     */
    private fun visiblePhotos(files: List<File>): Set<File> {
        var visible: Set<File> = files.toSet()
        if (keepBestOfEachOnly) visible = visible intersect bestVersionsOnly(files)
        if (favoritesOnly) visible = visible.filterTo(mutableSetOf()) { Exif3dFlagsCache.get(it).favorite }
        if (excludeStereoIssues) visible = visible.filterTo(mutableSetOf()) {
            !Exif3dFlagsCache.get(it).warning && !rawEditedLabel(it).startsWith("stereo_issues")
        }
        // Last: if the other filters hide the aligned video (e.g. it is not a favorite), its first frames stay.
        if (keepBestOfEachOnly) visible = visible - firstFramesWithAlignedVideo(visible)
        return visible
    }

    /**
     * The current photo's 1-based position and the total count among the photos that pass the
     * active filters (keepBestOfEachOnly/favoritesOnly/excludeStereoIssues) - i.e. what Next/
     * Previous actually browse. Null while the current photo itself is filtered out (no visible
     * photo left to snap to). Without any filter active, simply index + 1 / imageFiles.size.
     */
    fun visiblePosition(): Pair<Int, Int>? {
        val index = currentImageIndex
        if (index !in imageFiles.indices) return null
        if (!anyPhotoFilterActive) return (index + 1) to imageFiles.size
        val visible = visiblePhotos(imageFiles)
        if (imageFiles[index] !in visible) return null
        val position = (0 until index).count { imageFiles[it] in visible } + 1
        return position to visible.size
    }

    /**
     * If the currently shown photo doesn't pass every active filter, jumps to its best version that
     * does, else to the nearest photo that does (forward first, then backward; not if
     * [sameItemOnly]) so turning a filter on never leaves a filtered-out photo on screen.
     */
    private fun snapToVisiblePhoto(sameItemOnly: Boolean = false) {
        val index = currentImageIndex
        if (index !in imageFiles.indices || !anyPhotoFilterActive) return
        val visible = visiblePhotos(imageFiles)
        if (imageFiles[index] in visible) return
        val target = bestOtherVersion(imageFiles[index], visible)?.let(imageFiles::indexOf)
            ?: if (sameItemOnly) null else (index + 1..imageFiles.lastIndex).firstOrNull { imageFiles[it] in visible }
                ?: (index - 1 downTo 0).firstOrNull { imageFiles[it] in visible }
        if (target != null) {
            currentImageIndex = target
            photoTools.resetAll()
            updateViewerScreen()
        }
    }

    /**
     * Opens [chosenFiles] in the viewer, without the left/right videos whose first frames photo is chosen too (see
     * [hideEyeVideos]); returns false (raising the VLC-missing sheet) if the first is a video and VLC is absent.
     */
    fun onFilesChosen(chosenFiles: List<File>): Boolean {
        val files = browsableFiles(hideEyeVideos(chosenFiles))
        if (files.firstOrNull()?.extension?.lowercase() in VideoExtensions && !requireVlc()) return false
        playingPlaylist = null
        imageFiles = files
        currentImageIndex = 0
        isAutomatedPlaylist = false
        awaitingPlaylistStart = false
        photoTools.resetAll()
        if (anyPhotoFilterActive) snapToVisiblePhoto()
        screen = viewerScreenOf(currentImage)
        return true
    }

    private fun isVideo(file: File?) = file?.extension?.lowercase() in VideoExtensions

    private fun viewerScreenOf(file: File?) = if (isVideo(file)) Screen.VideoView else Screen.ImageView

    /** [files] without the videos if VLC isn't there to play them, so that Next/Previous never lands on one. */
    private fun browsableFiles(files: List<File>): List<File> =
        if (files.none(::isVideo) || Vlc.isInstalled()) files else files.filterNot(::isVideo)

    /**
     * Outside a playlist (which always stays on Screen.ImageView), switches between ImageView and VideoView after
     * [currentImageIndex] moved, since photos and videos are browsed together.
     */
    private fun updateViewerScreen() {
        if (playingPlaylist != null || (screen != Screen.ImageView && screen != Screen.VideoView)) return
        val newScreen = viewerScreenOf(currentImage)
        if (newScreen == screen) return
        // Leaving ImageScreen: its past toasts would flash again when coming back to a photo.
        if (newScreen == Screen.VideoView) clearViewerToasts()
        screen = newScreen
    }

    private fun clearViewerToasts() {
        alignToast = null
        saveToast = null
        share.clearToast()
        videoAlignToast = null
    }

    /**
     * The screen name sent with Analytics.logScreen's `page_view` event: [screen]'s name, refined where one
     * [Screen] serves several distinct flows (a playlist slideshow vs. browsing photos, Gallery
     * browsing vs. picking photos for a playlist). Read when [screen] changes - every caller sets
     * [playingPlaylist]/[gallery] state before switching [screen], so this is already up to date then.
     */
    val analyticsScreenName: String
        get() = when (screen) {
            Screen.ImageView -> when {
                playingPlaylist != null -> if (isAutomatedPlaylist) "PlaylistSlideshowAuto" else "PlaylistSlideshow"
                gallery.enteredFromGallery -> "ImageViewFromGallery"
                else -> "ImageView"
            }
            Screen.VideoView -> if (gallery.enteredFromGallery) "VideoViewFromGallery" else "VideoView"
            Screen.Gallery -> if (gallery.pickerMode) "GalleryPicker" else "Gallery"
            else -> screen.name
        }

    /** Recursively scans [folder] for images and switches to the Gallery screen. */
    fun openGallery(folder: File) {
        gallery.open(folder)
        screen = Screen.Gallery
        requireVlcIfGalleryHasVideo()
    }

    /**
     * Whether the VLC-missing bottom sheet is showing. VLC isn't bundled: videos and playlist music
     * play through the user's own install (see Vlc.kt), so we warn when one of those is about to be used.
     */
    var showVlcMissingSheet by mutableStateOf(false)
        private set

    /** Checks for VLC and, if absent, raises [showVlcMissingSheet]. Returns whether VLC is installed. */
    fun requireVlc(): Boolean {
        val installed = Vlc.isInstalled()
        if (!installed && !showVlcMissingSheet) {
            showVlcMissingSheet = true
            Analytics.logEvent("app_error", mapOf("type" to "vlc_missing"))
        }
        return installed
    }

    fun dismissVlcMissingSheet() {
        showVlcMissingSheet = false
    }

    init {
        // A video launched via file association without VLC starts on Welcome (see [screen]'s initializer).
        if (initialFile != null && initialFile.extension.lowercase() in VideoExtensions) requireVlc()
    }

    private fun requireVlcIfGalleryHasVideo() {
        if (gallery.groups.any { group -> group.files.any { isVideoFilename(it.name) } }) requireVlc()
    }

    fun closeGallery() {
        gallery.close()
        screen = Screen.Welcome
    }

    /** Opens the Gallery in multi-select picker mode, for PlaylistEdit's "+" button. */
    fun openGalleryForPicking(folder: File) {
        gallery.open(folder, pickerMode = true)
        screen = Screen.Gallery
        requireVlcIfGalleryHasVideo()
    }

    /** Switches the Gallery picker to another [folder], keeping the photos already selected. */
    fun changeGalleryPickerFolder(folder: File) {
        gallery.changeFolder(folder)
        requireVlcIfGalleryHasVideo()
    }

    fun toggleGallerySelection(file: File) {
        gallery.toggleSelection(file)
    }

    /** Cancels the Gallery picker without adding anything, returning to the playlist being edited. */
    fun cancelGalleryPicker() {
        gallery.close()
        screen = Screen.PlaylistEdit
    }

    /** Confirms the Gallery picker's selection: back on PlaylistEdit, copies the picked photos into the playlist being edited. */
    suspend fun confirmGalleryPicker() {
        val files = gallery.selectedFiles.toList()
        gallery.close()
        screen = Screen.PlaylistEdit
        if (files.isNotEmpty()) addPhotosToEditingPlaylist(files)
    }

    fun openAbout() {
        screen = Screen.About
    }

    fun closeAbout() {
        screen = Screen.Welcome
    }

    /** Scrubbed stack trace the Feedback screen is opened with, from CrashRecoveredDialog's "Report" button. */
    var feedbackCrashReport by mutableStateOf<String?>(null)
        private set

    fun openFeedback(crashReport: String? = null) {
        feedbackCrashReport = crashReport
        screen = Screen.Feedback
    }

    fun closeFeedback() {
        feedbackCrashReport = null
        screen = Screen.Welcome
    }

    fun consumeGalleryScrollTarget() {
        gallery.consumeScrollTarget()
    }

    fun toggleGalleryGroup(relativePath: String) {
        gallery.toggleGroup(relativePath)
    }

    /**
     * Opens [group]'s file at [index] fullscreen; Left/Right then navigate the photos and videos of
     * that group only, switching between ImageView and VideoView (see [updateViewerScreen]). If an
     * active filter hides that file, its best version is opened instead (see [snapToVisiblePhoto]).
     */
    fun openGalleryImage(group: GalleryGroup, index: Int): Boolean {
        val tapped = group.files.getOrNull(index) ?: return false
        val isVideo = isVideoFilename(tapped.name)
        if (isVideo && !requireVlc()) return false
        val files = browsableFiles(group.files)
        playingPlaylist = null
        imageFiles = files
        currentImageIndex = files.indexOf(tapped)
        isAutomatedPlaylist = false
        awaitingPlaylistStart = false
        photoTools.resetAll()
        // A clicked video that no filter lets through (e.g. favorites only) is still opened.
        if (anyPhotoFilterActive) snapToVisiblePhoto(sameItemOnly = isVideo)
        gallery.markEntered()
        screen = viewerScreenOf(currentImage)
        return true
    }

    fun onPlaylistChosen(playlist: Playlist, files: List<File>, isAutomated: Boolean, intervalMs: Long) {
        playingPlaylist = playlist
        imageFiles = files
        currentImageIndex = -1 // start on the title slide
        creditsSlideIndex = null
        isAutomatedPlaylist = isAutomated
        awaitingPlaylistStart = isAutomated
        slideshowIntervalMs = intervalMs
        photoTools.resetAll()
        screen = Screen.ImageView
    }

    /** Leaves PlaylistStartScreen for the title slide, starting the automated slideshow's timer. */
    fun startPlaylist() {
        if (!awaitingPlaylistStart) return
        awaitingPlaylistStart = false
        Analytics.logEvent("playlist_started")
    }

    /** Discards the pending auto-align/correct-zoom preview without touching disk - same shape as
     *  [cancelManualAlign]/[cancelCrop]/[cancelSpotIssues]/[cancelClickAlign]. */
    fun cancelAligned() {
        photoTools.cancelAlignedPreview()
    }

    /** Applies a finished auto-align/correct-zoom attempt's result and (re)triggers [alignToast]. */
    fun applyAlignedPreview(result: AutoAlign.AutoAlignResult?, kind: AlignKind? = null, readFailed: Boolean = false) {
        photoTools.applyAlignedPreview(result, kind)
        alignToastCounter++
        alignToast = AlignToast(
            success = result != null,
            token = alignToastCounter,
            zoomScale = result?.zoomScale,
            rotationDegrees = result?.rotationDegrees,
            readFailed = readFailed,
            nearFar = result?.nearFar,
            displayWidth = result?.displayWidth ?: 0.0,
            target16x9 = result?.target16x9 ?: false,
        )
    }

    /**
     * Whether the per-photo edit tools (align/crop/spot issues/delete) may run: not while a
     * playlist plays, since each of them inserts into or removes from [imageFiles], which would
     * desync it from playingPlaylist.photos (and a delete would leave the playlist's index
     * pointing at a missing file) - see ImageScreen's showEditTools.
     */
    private val canEditPhotos: Boolean get() = !isAligning && playingPlaylist == null

    /** Enters manual-align mode for the currently shown photo - see Main.kt's arrow-key handling. */
    fun startManualAlign() {
        if (!canEditPhotos) return
        photoTools.startManualAlign()
    }

    /** Enters crop mode for the currently shown photo - see Exif3dInfoPanel's Crop button. */
    fun startCrop() {
        if (!canEditPhotos) return
        photoTools.startCrop()
    }

    /** Records the rectangle drawn, resized or moved in ImageScreen's onRectDragEnd. */
    fun finalizeCropRect(rect: CropRectFraction) {
        if (isAligning) return
        photoTools.finalizeCropRect(rect)
    }

    /** Preview button/Enter key of the crop tool - see PhotoToolsState.cropPreview. */
    fun toggleCropPreview() {
        if (isAligning) return
        photoTools.toggleCropPreview()
    }

    /** Form factor picked in CropRatioPicker. */
    fun chooseCropRatio(ratio: CropRatio, eyeAspect: Float) {
        if (isAligning) return
        photoTools.chooseCropRatio(ratio, eyeAspect)
    }

    /** Discards the crop tool (drawn rectangle or not) without touching disk. */
    fun cancelCrop() {
        photoTools.cancelCrop()
    }

    /**
     * Writes the pending crop rectangle to disk via [Crop.saveCrop] (which reuses
     * [AutoAlign.writeAlignedResult], the same file-naming/EXIF-copy step every save path uses)
     * and, on success, inserts the new file right after the current one and jumps to it -
     * identical treatment to [performSaveManualAlign].
     */
    suspend fun performSaveCrop() {
        if (isAligning || !photoTools.cropMode) return
        val rect = photoTools.cropRect ?: return
        runSave("crop_save", afterAttempt = photoTools::cancelCrop) { Crop.saveCrop(it, rect) }
    }

    /** Flashes [saveToast] for one save attempt - shared by every "Save" path, share and keep-half delete. */
    private fun reportSaveResult(success: Boolean, exifError: String? = null, readFailed: Boolean = false, fileName: String? = null) {
        saveToastCounter++
        saveToast = SaveToast(success = success, exifError = exifError, token = saveToastCounter, readFailed = readFailed, fileName = fileName)
    }

    /**
     * The steps every edit tool's "Save" shares: runs [save] on the current photo off the UI thread
     * with [isAligning] held for the duration, reports the result via [saveToast], calls
     * [afterAttempt] (typically the tool's cancel, closing it whatever the outcome), and on success
     * logs [analyticsEvent] then inserts the new file right after the current one and jumps to it.
     */
    /**
     * Runs a photo-edit [block] that reads the photo through AutoAlign.fileToMat, turning a
     * [AutoAlign.PhotoReadException] (unreadable/undecodable file, e.g. corrupt, 0-byte or an
     * offline OneDrive placeholder) into a null [PhotoReadAttempt.value] with
     * [PhotoReadAttempt.readFailed] set, so the failure toast says the photo couldn't be read
     * instead of crashing. Any other [IOException] (e.g. the result can't be written next to the
     * photo) is a plain failure, so it shows the generic "failed" toast.
     */
    private inline fun <T> tryReadPhoto(block: () -> T?): PhotoReadAttempt<T> =
        try {
            PhotoReadAttempt(block(), readFailed = false)
        } catch (e: AutoAlign.PhotoReadException) {
            System.err.println("Photo edit could not read the file: ${e.message}")
            PhotoReadAttempt(null, readFailed = true)
        } catch (e: IOException) {
            System.err.println("Photo edit failed: ${e.message}")
            PhotoReadAttempt(null, readFailed = false)
        }

    private data class PhotoReadAttempt<T>(val value: T?, val readFailed: Boolean)

    private suspend fun runSave(
        analyticsEvent: String,
        analyticsParams: Map<String, Any?> = emptyMap(),
        afterAttempt: () -> Unit = {},
        save: (File) -> SavedFile?,
    ) {
        val file = currentImage
        isAligning = true
        try {
            val attempt = file?.let { withContext(Dispatchers.IO) { tryReadPhoto { save(it) } } }
            val saved = attempt?.value
            reportSaveResult(saved != null, saved?.exifError, readFailed = attempt?.readFailed == true)
            afterAttempt()
            if (saved == null) return
            Analytics.logEvent(analyticsEvent, analyticsParams)
            val insertAt = currentImageIndex + 1
            imageFiles = imageFiles.toMutableList().apply { add(insertAt, saved.file) }
            currentImageIndex = insertAt
        } finally {
            isAligning = false
        }
    }

    /** Enters "spot stereo issues" mode for the currently shown photo - see Exif3dInfoPanel's button. */
    fun startSpotIssues() {
        if (!canEditPhotos) return
        photoTools.startSpotIssues()
    }

    /** Appends one rectangle drawn in ImageScreen's onSpotIssueDragEnd - the tool stays active so
     *  further rectangles can be drawn, unlike [finalizeCropRect]'s single rectangle. */
    fun addSpotIssueRect(rect: IssueRectFraction) {
        photoTools.addSpotIssueRect(rect)
    }

    /** Discards the "spot stereo issues" tool (drawn rectangles or not) without touching disk. */
    fun cancelSpotIssues() {
        photoTools.cancelSpotIssues()
    }

    /**
     * Writes the pending rectangles to disk via [SpotStereoIssues.saveSpotIssues] (which reuses
     * [AutoAlign.writeAlignedResult], the same file-naming/EXIF-copy step every save path uses)
     * and, on success, inserts the new file right after the current one and jumps to it -
     * identical treatment to [performSaveCrop].
     */
    suspend fun performSaveSpotIssues() {
        if (isAligning || !photoTools.spotIssuesMode) return
        val rects = photoTools.spotIssueRects
        if (rects.isEmpty()) return
        runSave("spot_issues_save", afterAttempt = photoTools::cancelSpotIssues) { SpotStereoIssues.saveSpotIssues(it, rects) }
    }

    /** Adds a fractional delta to the pending manual-align offset - see Main.kt's tick loop. */
    fun nudgeManualAlign(dx: Float, dy: Float) {
        photoTools.nudgeManualAlign(dx, dy)
    }

    /** Discards the pending manual-align offset without touching disk. */
    fun cancelManualAlign() {
        photoTools.cancelManualAlign()
    }

    /**
     * Writes the pending manual-align offset to disk via [ManualAlign.saveManualAlign] (which
     * reuses [AutoAlign.writeAlignedResult], the same file-naming/EXIF-copy step performSaveAligned
     * uses) and, on success, inserts the new file right after the current one and jumps to it -
     * identical treatment to [performSaveAligned].
     */
    suspend fun performSaveManualAlign() {
        if (isAligning || !photoTools.manualAlignMode) return
        val dx = photoTools.manualAlignOffsetX
        val dy = photoTools.manualAlignOffsetY
        runSave("manual_align_save", afterAttempt = photoTools::cancelManualAlign) { ManualAlign.saveManualAlign(it, dx, dy) }
    }

    /** Enters "click matching points" mode for the currently shown photo - see AlignButtonsRow's "Manual Align" submenu. */
    fun startClickAlign() {
        if (!canEditPhotos) return
        photoTools.startClickAlign()
    }

    /** Records/moves the point for whichever eye-half was clicked - see ImageScreen's onRawClick wiring. */
    fun setClickAlignPoint(isLeft: Boolean, point: PointFraction) {
        photoTools.setClickAlignPoint(isLeft, point)
    }

    /** Discards the click-align tool (points placed or not) without touching disk. */
    fun cancelClickAlign() {
        photoTools.cancelClickAlign()
    }

    /** Toggled by Main.kt's onPreviewKeyEvent while Shift is held during clickAlignMode. */
    fun setClickAlignPreviewActive(active: Boolean) {
        photoTools.updateClickAlignPreviewActive(active)
    }

    /**
     * (Re)computes the Shift-held preview (see ClickAlign.Preview and ImageScreen's LaunchedEffect
     * that calls this) - run off the UI thread since it re-decodes the full-resolution file, same as
     * every other align/crop/save call.
     */
    suspend fun refreshClickAlignPreview() {
        val file = currentImage
        val left = photoTools.clickAlignLeftPoint
        val right = photoTools.clickAlignRightPoint
        if (file == null || left == null || right == null) return
        val attempt = withContext(Dispatchers.IO) { tryReadPhoto { ClickAlign.computePreview(file, left, right, splitPreview = mode3D) } }
        photoTools.applyClickAlignPreview(attempt.value)
        if (attempt.readFailed) {
            // Ends the Shift-held state so ClickAlignPreviewHintToast ("computing preview...")
            // doesn't keep showing over this toast for a preview that will never come.
            photoTools.updateClickAlignPreviewActive(false)
            alignToastCounter++
            alignToast = AlignToast(success = false, token = alignToastCounter, readFailed = true)
        }
    }

    /**
     * Writes the two clicked points to disk via [ClickAlign.saveClickAlign] (which delegates to
     * [ManualAlign.saveManualAlign], the same file-naming/EXIF-copy step every save path uses) and,
     * on success, inserts the new file right after the current one and jumps to it - identical
     * treatment to [performSaveManualAlign].
     */
    suspend fun performSaveClickAlign() {
        if (isAligning || !photoTools.clickAlignMode) return
        val left = photoTools.clickAlignLeftPoint
        val right = photoTools.clickAlignRightPoint
        if (left == null || right == null) return
        runSave("click_align_save", afterAttempt = photoTools::cancelClickAlign) { ClickAlign.saveClickAlign(it, left, right) }
    }

    /** Enters the "Copy from image" tool for the currently shown photo - see AlignButtonsRow's "Copy from image" submenu. */
    fun startCopyFromImage(direction: CopyDirection) {
        if (!canEditPhotos) return
        photoTools.startCopyFromImage(direction)
    }

    /** Records/moves an alignment point during the tool's first phase - see ImageScreen's onRawClick wiring. */
    fun setCopyAlignPoint(isLeft: Boolean, point: PointFraction) {
        photoTools.setCopyAlignPoint(isLeft, point)
    }

    /** One brush segment during the painting phase - see ImageScreen's onRectDragChange wiring. */
    fun paintCopyStroke(eyeWidth: Int, eyeHeight: Int, from: PointFraction?, to: PointFraction) {
        photoTools.paintCopyStroke(eyeWidth, eyeHeight, from, to)
    }

    /** Brush picked in CopyBrushPicker during the painting phase. */
    fun chooseCopyBrush(brush: CopyBrush) {
        photoTools.chooseCopyBrush(brush)
    }

    /** CopyBrushPicker's size slider. */
    fun chooseCopyBrushRadius(radius: Float, eyeHeight: Int) {
        photoTools.chooseCopyBrushRadius(radius, eyeHeight)
    }

    /** CopyBrushPicker's side button - see PhotoToolsState.switchCopyDirection. */
    fun switchCopyDirection() {
        if (isAligning) return
        val before = photoTools.copyDirection
        photoTools.switchCopyDirection()
        val after = photoTools.copyDirection
        if (after == null || after == before) return
        Analytics.logEvent(
            "copy_from_image_switch_side",
            mapOf("direction" to after.name.lowercase(), "had_painting" to photoTools.copyLayers.isNotEmpty()),
        )
    }

    /** "New alignment" button of the "Copy from image" tool - may ask first, see PhotoToolsState.copyRealignPrompt. */
    fun requestNewCopyAlignment() {
        if (isAligning) return
        photoTools.requestNewCopyAlignment()
    }

    /** The user's answer to that question: confirm (saves a restore point) or discard what was painted. */
    fun startNewCopyAlignment(keepPainting: Boolean) {
        photoTools.startNewCopyAlignment(keepPainting)
    }

    fun dismissCopyRealignPrompt() {
        photoTools.dismissCopyRealignPrompt()
    }

    /** "Undo" button of the "Copy from image" tool - one restore point back. */
    fun undoCopy() {
        if (isAligning) return
        photoTools.undoCopy()
    }

    /** CopyBrushPicker's 3D button - see PhotoToolsState.copy3DOff. */
    fun chooseCopy3DOff(off: Boolean) {
        photoTools.chooseCopy3DOff(off)
    }

    /** Mouse-wheel brush resizing - see ImageScreen's onScroll wiring. */
    fun scaleCopyBrush(factor: Float, eyeHeight: Int) {
        photoTools.scaleCopyBrush(factor, eyeHeight)
    }

    /** Toggled by Main.kt's onPreviewKeyEvent while Shift is held during the painting phase. */
    fun setCopyUnalignedPreview(active: Boolean) {
        photoTools.updateCopyUnalignedPreview(active)
    }

    /** Escape or Backspace - may ask first, see PhotoToolsState.copyExitPrompt. Ignored while saving. */
    fun requestExitCopyFromImage() {
        if (isAligning) return
        photoTools.requestExitCopyFromImage()
    }

    fun dismissCopyExitPrompt() {
        photoTools.dismissCopyExitPrompt()
    }

    /** Discards the "Copy from image" tool without touching disk. */
    fun cancelCopyFromImage() {
        photoTools.cancelCopyFromImage()
    }

    /**
     * Writes the painted pixels to disk via [CopyFromImage.saveCopyFromImage] - the alignment used
     * while painting is dropped, so both eye-halves keep their original framing - then inserts the
     * new file right after the current one and jumps to it, same treatment as [performSaveClickAlign].
     */
    suspend fun performSaveCopyFromImage() {
        if (isAligning) return
        val layers = photoTools.allCopyLayers
        if (layers.isEmpty()) return
        val directions = layers.map { it.direction }.distinct()
        val params = mapOf("direction" to (directions.singleOrNull()?.name?.lowercase() ?: "both"))
        runSave("copy_from_image_save", params, afterAttempt = photoTools::cancelCopyFromImage) {
            CopyFromImage.saveCopyFromImage(it, layers)
        }
    }

    /**
     * Runs auto-align/correct-zoom for [file] on a background thread (rather than blocking the UI
     * thread like the old synchronous call did) and applies the result when done. [isAligning]
     * is true for the whole duration so AlignButtonsRow's buttons can disable themselves and avoid
     * a second task overlapping this one.
     */
    suspend fun performAutoAlign(file: File, kind: AlignKind) {
        if (!canEditPhotos) return
        isAligning = true
        try {
            val attempt = withContext(Dispatchers.IO) { tryReadPhoto { AutoAlign.autoAlign(file, kind, autoAlignOptions) } }
            applyAlignedPreview(attempt.value, kind, readFailed = attempt.readFailed)
        } finally {
            isAligning = false
        }
    }

    /** 0..1 while a stereo video is being aligned, null otherwise - see [performVideoAlign]. */
    var videoAlignProgress by mutableStateOf<Float?>(null)
        private set
    var videoAlignToast by mutableStateOf<VideoAlignToast?>(null)
        private set
    private var videoAlignToastCounter = 0
    @Volatile private var videoAlignCancelled = false

    /** Options of [performVideoAlign], persisted as soon as they change in the options panel, even if it is then cancelled. */
    var videoAlignOptions by mutableStateOf(
        VideoAlignOptions(videoAlignModePref.load(), videoAlignAspectPref.load(), videoAlignHeightPref.load(), videoAlignHalfWidthPref.load()),
    )
        private set

    fun onVideoAlignOptionsChosen(options: VideoAlignOptions) {
        videoAlignOptions = options
        videoAlignModePref.save(options.mode)
        videoAlignAspectPref.save(options.aspect)
        videoAlignHeightPref.save(options.height)
        videoAlignHalfWidthPref.save(options.halfWidth)
    }

    /**
     * "Merge and align videos" tool: makes a side-by-side video from the left and right ones of the first frames photo [file], with
     * [videoAlignOptions].
     * It can last minutes, so unlike the photo tools it doesn't hold [isAligning]: the user can keep browsing, or leave
     * the viewer, meanwhile. One video at a time.
     */
    suspend fun performVideoAlign(file: File) {
        if (videoAlignProgress != null) return
        val options = videoAlignOptions
        // Tells whether users wait for the slow frame-by-frame mode, and which formats they need. Never the file name.
        fun logOutcome(outcome: String) =
            Analytics.logEvent("video_align", mapOf(
                "mode" to options.mode.name.lowercase(),
                "aspect" to options.aspect.name.lowercase(),
                "max_height" to options.height.name.lowercase(),
                "half_width" to options.halfWidth.toString(),
                "result" to outcome,
            ))
        fun report(result: VideoAlignResult, fileName: String = "") {
            logOutcome(if (result == VideoAlignResult.SAVED) "saved" else "failed")
            videoAlignToast = VideoAlignToast(result, ++videoAlignToastCounter, fileName)
        }
        if (!Vlc.isInstalled()) {
            report(VideoAlignResult.VLC_MISSING)
            return
        }
        videoAlignCancelled = false
        videoAlignProgress = 0f
        try {
            val alignOptions = autoAlignOptions
            val aligned = withContext(Dispatchers.IO) {
                try {
                    val video = StereoVideoAlign.align(file, options, alignOptions, onProgress = { videoAlignProgress = it }, isCancelled = { videoAlignCancelled })
                    if (video == null) report(VideoAlignResult.NO_MATCH) else report(VideoAlignResult.SAVED, video.name)
                    video
                } catch (_: CancellationException) {
                    logOutcome("cancelled") // by the user: nothing to tell them
                    null
                } catch (e: IOException) {
                    System.err.println("Video alignment failed: ${e.message}")
                    report(VideoAlignResult.FAILED)
                    null
                }
            }
            if (aligned != null) insertAlignedVideo(file, aligned)
            if (screen == Screen.Gallery) gallery.refresh()
        } finally {
            videoAlignProgress = null
        }
    }

    /**
     * Makes [video], just aligned from the first frames [photo], reachable with Next/Previous: after [photo] and its
     * previous versions, as in the gallery. Does nothing if [photo] isn't among the browsed files anymore.
     */
    internal fun insertAlignedVideo(photo: File, video: File) {
        val photoIndex = imageFiles.indexOf(photo)
        if (photoIndex == -1) return
        val baseName = photo.name.substringBefore("__") + "_"
        var index = photoIndex + 1
        while (index < imageFiles.size && imageFiles[index].name.let { it.startsWith(baseName) && it.lowercase() < video.name.lowercase() }) index++
        insertNewFile(index, video)
    }

    /** Adds [file], just created, to the browsed files at [index], without changing the current one. */
    private fun insertNewFile(index: Int, file: File) {
        if (playingPlaylist != null || file in imageFiles) return
        val current = currentImageIndex
        imageFiles = imageFiles.toMutableList().apply { add(index, file) }
        if (current >= index) currentImageIndex = current + 1 // the user may have moved on meanwhile
    }

    private var isExtractingPicture = false

    /**
     * "Extract 3D picture" of a paused [video]: saves the frame given by [currentFrame] with its time in ms (null if
     * it can't be shown), see [FrameExtract]. The video stays on screen; the picture is reachable with Next/Previous.
     */
    suspend fun performExtractPicture(video: File, currentFrame: suspend () -> Pair<ImageBitmap, Long>?) {
        if (isExtractingPicture || playingPlaylist != null) return
        fun report(saved: SavedFile?) {
            // Never the file name.
            Analytics.logEvent("video_extract_picture", mapOf("result" to if (saved != null) "saved" else "failed"))
            reportSaveResult(saved != null, saved?.exifError, fileName = saved?.file?.name)
        }
        isExtractingPicture = true
        try {
            val (frame, timeMs) = currentFrame() ?: return report(null)
            val saved = withContext(Dispatchers.IO) {
                try {
                    FrameExtract.save(video, frame, timeMs)
                } catch (e: IOException) {
                    System.err.println("Picture extraction failed: ${e.message}")
                    null
                }
            }
            report(saved)
            if (saved == null) return
            insertExtractedPicture(video, saved.file)
            if (screen == Screen.Gallery) gallery.refresh()
        } finally {
            isExtractingPicture = false
        }
    }

    /** After [video], and the files of its folder that come before [picture] by name, as in the gallery. */
    internal fun insertExtractedPicture(video: File, picture: File) {
        val videoIndex = imageFiles.indexOf(video)
        if (videoIndex == -1) return
        var index = videoIndex + 1
        while (index < imageFiles.size && imageFiles[index].let {
                it.absoluteFile.parentFile == picture.absoluteFile.parentFile && it.name.lowercase() < picture.name.lowercase()
            }) index++
        insertNewFile(index, picture)
    }

    fun cancelVideoAlign() {
        videoAlignCancelled = true
    }

    /**
     * "Match colors" tool: computes, on a background thread, the preview of [file] with the other
     * eye's colors matched on [reference]'s - pending until Save/Cancel, like an auto-align preview
     * (same alignedPreview, so the same Cancel/Save pair and the same "save before leaving?" dialog).
     */
    suspend fun performColorMatch(file: File, reference: ColorMatchReference) {
        if (!canEditPhotos) return
        isAligning = true
        try {
            val attempt = withContext(Dispatchers.IO) { tryReadPhoto { ColorMatch.preview(file, reference) } }
            photoTools.applyColorMatchPreview(attempt.value, reference)
            alignToastCounter++
            alignToast = AlignToast(
                success = attempt.value != null,
                token = alignToastCounter,
                readFailed = attempt.readFailed,
                colorMatch = true,
            )
        } finally {
            isAligning = false
        }
    }

    /**
     * Redoes the pending align against the original file (not the in-memory preview, to avoid
     * re-compressing an already-lossy preview - mirrors CameraSync3D's save flow, which reapplies
     * the pending align to the original at save time instead of re-encoding the cached preview)
     * and writes it to disk under a new filename, then inserts the new file right after the
     * current one and jumps to it. Runs on a background thread and keeps [isAligning] true for the
     * duration, same treatment as [performAutoAlign].
     */
    suspend fun performSaveAligned() {
        if (isAligning) return
        // A "Match colors" preview: redone against the original file too.
        photoTools.pendingColorMatch?.let { reference ->
            runSave("color_match_save", mapOf("reference" to reference.name.lowercase()), afterAttempt = {
                if (saveToast?.success == true) photoTools.resetAll()
            }) { file -> ColorMatch.save(file, reference) }
            return
        }
        val kind = photoTools.pendingAlignKind
        // "auto_align" kept for the homography kind so its history stays comparable.
        val mode = when (kind) {
            AlignKind.HOMOGRAPHY -> "auto_align"
            AlignKind.VERTICAL -> "vertical_auto_align"
            AlignKind.AFFINE, null -> "correct_zoom_issues"
        }
        // The preview is only dropped on success: confirmSaveAlignedAndNavigate relies on it still
        // being there to detect a failed save (and the user can retry).
        runSave("align_save", mapOf("mode" to mode), afterAttempt = {
            if (saveToast?.success == true) photoTools.resetAll()
        }) { file -> kind?.let { AutoAlign.saveAligned(file, it, autoAlignOptions) } }
    }

    /** What asked for a delete: the info panel's button or the Del key (analytics only). */
    enum class DeleteSource { BUTTON, KEY }

    /** Replaced in the tests, which must not fill the real Recycle Bin. */
    internal var recycle: (File) -> Boolean = ::moveToRecycleBin

    /**
     * Deletes the currently shown photo by moving it to the Windows Recycle Bin (see [moveToRecycleBin]), so a
     * mistaken delete can be restored. The first frames photo of a stereo video takes its left and right videos with
     * it: [StereoDelete] tells which files go. [keep] keeps one eye:
     *  - of a stereo video: its video simply stays in the folder;
     *  - of an unedited photo: it is first saved as a standalone 2D JPEG via [KeepHalf.saveHalf] and swapped into the
     *    current slot, triggering [saveToast] like the other saves.
     * Otherwise the photo is removed from [imageFiles], landing on whichever photo is now at the same index (the
     * previous one if the deletion emptied the tail), or closing the viewer if the list becomes empty. No toast then:
     * the photo disappearing is its own feedback. A failed delete (e.g. a locked file) leaves the photo in place,
     * with an error toast.
     */
    suspend fun performDeleteCurrentImage(source: DeleteSource, keep: EyeSide? = null) {
        if (!canEditPhotos) return
        val file = currentImage ?: return
        isAligning = true
        try {
            val delete = withContext(Dispatchers.IO) { stereoDeleteOf(file) }
            // The video to keep may have disappeared since the dialog; the alignment in progress may be reading the videos.
            if ((keep != null && keep !in delete.keepableEyes) ||
                (delete.kind == StereoDeleteKind.VIDEO && videoAlignProgress != null)
            ) {
                reportDeleteFailed()
                return
            }
            var savedEye: File? = null
            if (keep != null && delete.kind == StereoDeleteKind.RAW_PHOTO) {
                val attempt = withContext(Dispatchers.IO) { tryReadPhoto { KeepHalf.saveHalf(file, keep == EyeSide.LEFT) } }
                val saved = attempt.value
                reportSaveResult(saved != null, saved?.exifError, readFailed = attempt.readFailed)
                savedEye = saved?.file ?: return
            }
            val deleted = withContext(Dispatchers.IO) {
                delete.filesToDelete(keep).all { recycle(File(file.absoluteFile.parentFile, it)) }
            }
            if (savedEye != null) {
                imageFiles = imageFiles.toMutableList().apply { this[currentImageIndex] = savedEye }
                photoTools.resetAll()
            } else {
                if (!deleted) {
                    reportDeleteFailed()
                    return
                }
                val newFiles = imageFiles.toMutableList().apply { removeAt(currentImageIndex) }
                imageFiles = newFiles
                if (newFiles.isEmpty()) {
                    closeImageView()
                } else {
                    currentImageIndex = currentImageIndex.coerceAtMost(newFiles.lastIndex)
                    photoTools.resetAll()
                    updateViewerScreen()
                }
            }
            Analytics.logEvent(
                "photo_delete",
                mapOf(
                    "keep_half" to (keep?.name?.lowercase() ?: "none"),
                    "source" to source.name.lowercase(),
                    "type" to when {
                        delete.kind == StereoDeleteKind.VIDEO -> "video"
                        isAlignedVideo(file) -> "aligned_video"
                        else -> "photo"
                    },
                ),
            )
        } finally {
            isAligning = false
        }
    }

    private fun reportDeleteFailed() {
        saveToast = SaveToast(success = false, token = ++saveToastCounter, deleteFailed = true)
    }

    /**
     * Prepares the currently shown photo and hands it off per [type]/[destination] via
     * [ShareState.perform] - see that class's doc. A Downloads save reuses [saveToast]
     * (the same success/failure flash as every other "Save" action in this app), so it's reported
     * back here rather than owned by ShareState.
     */
    suspend fun performShare(type: Share.ShareType, destination: Share.Destination) {
        val file = currentImage ?: return
        share.perform(file, type, destination) { success -> reportSaveResult(success) }
    }

    /** Scans playlistsRoot for playlist folders and switches to the PlaylistList screen. */
    fun openPlaylistList() {
        playlistEditor.openList()
        screen = Screen.PlaylistList
    }

    /** Re-scans playlistsRoot without leaving the PlaylistList screen. */
    fun refreshPlaylistList() {
        playlistEditor.refreshList()
    }

    fun closePlaylistList() {
        screen = Screen.Welcome
    }

    /** Opens the given playlist (picked from the list screen) in the editor. */
    fun openPlaylistForEdit(playlist: Playlist) {
        playlistEditor.openForEdit(playlist)
        screen = Screen.PlaylistEdit
        requireVlcIfPlaylistHasVideo(playlist)
    }

    private fun requireVlcIfPlaylistHasVideo(playlist: Playlist) {
        if (playlist.soundtrack.isNotEmpty() || playlist.photos.any { it.isVideo }) requireVlc()
    }

    /** Starts the slideshow directly for the given playlist (picked from the list screen). */
    fun playPlaylist(playlist: Playlist): Boolean {
        if (!canPlayPlaylist(playlist)) return false
        playlistEditor.closeEdit()
        playlistEditor.markEnteredFromList()
        val files = playlist.photos.map { playlistItemFile(it.imageUriString) }
        onPlaylistChosen(playlist, files, playlist.isAutomated, playlist.defaultDurationS * 1000)
        return true
    }

    /**
     * Whether [playlist] can start: false (and logged) if it holds a video or a soundtrack while VLC
     * is missing, in which case the calling screen toasts instead of starting the slideshow.
     */
    fun canPlayPlaylist(playlist: Playlist): Boolean {
        val needsVlc = playlist.soundtrack.isNotEmpty() || playlist.photos.any { it.isVideo }
        if (!needsVlc || Vlc.isInstalled()) return true
        Analytics.logEvent("app_error", mapOf("type" to "vlc_missing"))
        return false
    }

    /**
     * Copies an externally-selected playlist folder into playlistsRoot and opens it for editing -
     * see PlaylistEditorState.importFolder. Returns ALREADY_EXISTS without copying anything if a
     * playlist with the same folder name already exists in the root, READ_FAILED if a source file
     * couldn't be read (nothing is left behind in that case either).
     */
    suspend fun importPlaylistFolder(folder: File): ImportPlaylistResult {
        val imported = try {
            playlistEditor.importFolder(folder) ?: return ImportPlaylistResult.ALREADY_EXISTS
        } catch (e: IOException) {
            Analytics.logEvent("app_error", mapOf("type" to "import_playlist"))
            return ImportPlaylistResult.READ_FAILED
        }
        screen = Screen.PlaylistEdit
        requireVlcIfPlaylistHasVideo(imported)
        return ImportPlaylistResult.IMPORTED
    }

    /** Whether a new playlist named [name] wouldn't collide with an existing one already on disk. */
    fun canCreatePlaylist(name: String): Boolean = playlistEditor.canCreate(name)

    /** Creates a playlist folder under Pictures/SBS 3D Viewer/{name} and switches to the
     *  PlaylistEdit screen for it - see PlaylistEditorState.startCreate. No-ops on a blank name. */
    fun startCreatePlaylist(name: String) {
        if (!playlistEditor.startCreate(name)) return
        screen = Screen.PlaylistEdit
    }

    /** Copies the given files (chosen directly via a multi-select file dialog) into the playlist being edited and appends them to its index. */
    suspend fun addPhotosToEditingPlaylist(files: List<File>) {
        if (files.any { isVideoFilename(it.name) }) requireVlc()
        playlistEditor.addPhotos(files)
    }

    /** Starts the slideshow for the playlist currently open in the PlaylistEdit screen. */
    fun playEditingPlaylist(): Boolean {
        val playlist = playlistEditor.editing ?: return false
        if (!canPlayPlaylist(playlist)) return false
        onPlaylistChosen(playlist, playlistEditor.editingPhotoFiles(), playlist.isAutomated, playlist.defaultDurationS * 1000)
        return true
    }

    /** Whether newName's folder doesn't collide with another playlist already on disk. */
    fun canRenamePlaylist(newName: String): Boolean = playlistEditor.canRename(newName)

    /** Renames the playlist being edited: moves its folder on disk and updates the index. */
    fun modifyPlaylistName(newName: String): Boolean = playlistEditor.rename(newName)

    /** Updates the slideshow default duration between slides, in seconds (1..60, like CameraSync3D). */
    fun modifyDefaultDuration(newDurationS: Long): Boolean = playlistEditor.modifyDefaultDuration(newDurationS)

    fun modifyIsAutomated(newValue: Boolean): Boolean = playlistEditor.modifyIsAutomated(newValue)

    fun modifyScrollSpeedLimitPercent(newValue: Float): Boolean = playlistEditor.modifyScrollSpeedLimitPercent(newValue)

    fun modifySubtitle(newValue: String): Boolean = playlistEditor.modifySubtitle(newValue)

    fun modifyTitleZPercent(newValue: Float): Boolean = playlistEditor.modifyTitleZPercent(newValue)

    fun modifySubtitleZPercent(newValue: Float): Boolean = playlistEditor.modifySubtitleZPercent(newValue)

    fun modifyTitleStyle(newValue: TextStyleConfig): Boolean = playlistEditor.modifyTitleStyle(newValue)

    fun modifySubtitleStyle(newValue: TextStyleConfig): Boolean = playlistEditor.modifySubtitleStyle(newValue)

    fun modifyCredits(newValue: String): Boolean = playlistEditor.modifyCredits(newValue)

    fun modifyCreditsZPercent(newValue: Float): Boolean = playlistEditor.modifyCreditsZPercent(newValue)

    fun modifyCreditsStyle(newValue: TextStyleConfig): Boolean = playlistEditor.modifyCreditsStyle(newValue)

    fun modifyCreditsPlacement(newValue: CreditsPlacement): Boolean = playlistEditor.modifyCreditsPlacement(newValue)

    fun modifyIsCommentTts(newValue: Boolean): Boolean = playlistEditor.modifyIsCommentTts(newValue)

    fun modifyTtsLanguage(newValue: String): Boolean = playlistEditor.modifyTtsLanguage(newValue)
    fun modifyEmbedFonts(newValue: Boolean): Boolean = playlistEditor.modifyEmbedFonts(newValue)

    /** Applies a fully-reordered photo list (e.g. after drag-and-drop) and saves to disk. */
    fun applyPhotosReorder(newPhotos: List<PlaylistItem>) {
        playlistEditor.applyPhotosReorder(newPhotos)
    }

    /** Copies the chosen audio files into the playlist being edited as its soundtrack - returns how many were added. */
    suspend fun addSoundtrackToEditingPlaylist(files: List<File>): Int {
        if (files.isNotEmpty()) requireVlc()
        return playlistEditor.addSoundtrack(files)
    }

    fun removeSoundtrackItem(index: Int) {
        playlistEditor.removeSoundtrackItem(index)
    }

    /** Opens the given photo (picked from the PlaylistEdit screen's list) in the PlaylistItem screen. */
    fun openPlaylistItem(index: Int) {
        playlistEditor.openItem(index)
        screen = Screen.PlaylistItem
    }

    fun closePlaylistItem() {
        playlistEditor.closeItem()
        screen = Screen.PlaylistEdit
    }

    fun modifyItemComment(newValue: String): Boolean = playlistEditor.modifyItemComment(newValue)

    fun modifyItemCommentZPercent(newValue: Float): Boolean = playlistEditor.modifyItemCommentZPercent(newValue)

    fun modifyItemCommentStyle(newValue: TextStyleConfig): Boolean = playlistEditor.modifyItemCommentStyle(newValue)

    fun modifyItemDuration(newValue: Int): Boolean = playlistEditor.modifyItemDuration(newValue)

    fun modifyItemHalfWidth(newValue: Boolean) {
        playlistEditor.modifyItemHalfWidth(newValue)
    }

    fun modifyItemMuted(newValue: Boolean) {
        playlistEditor.modifyItemMuted(newValue)
    }

    fun modifyItemFullscreenScroll(newValue: FullscreenScroll) {
        playlistEditor.modifyItemFullscreenScroll(newValue)
    }

    /** Deletes the photo open in the PlaylistItem screen: removes it from the playlist and from disk. */
    fun deletePlaylistItem(): Boolean = playlistEditor.deleteItem()

    /** Deletes the playlist being edited (folder and all) from disk. */
    fun deletePlaylist(): Boolean = playlistEditor.delete()

    fun closePlaylistEdit() {
        playlistEditor.closeEdit()
        screen = playlistEditor.returnFromChildScreen()
    }

    /**
     * Drops every in-progress screen/tool state and lands back on Welcome - called by Main.kt's
     * window exception handler after a UI crash, since whatever state was being rendered when it
     * threw may well throw again if re-shown as-is.
     */
    fun resetAfterCrash() {
        playingPlaylist = null
        awaitingPlaylistStart = false
        pendingNavigation = null
        alignToast = null
        saveToast = null
        share.clearToast()
        videoAlignToast = null
        photoTools.resetAll()
        gallery.close()
        playlistEditor.closeItem()
        playlistEditor.closeEdit()
        screen = Screen.Welcome
    }

    fun closeImageView() {
        // A slideshow started from PlaylistEdit's "Play" button returns there instead of Welcome/PlaylistList.
        playingPlaylist = null
        awaitingPlaylistStart = false
        // Otherwise the stale toast re-flashes on next open: leaving ImageView recreates the whole
        // Window (see Main.kt's key(undecorated)), which resets StereoToast's remembered visibility
        // but not this still-non-null trigger, so its LaunchedEffect fires again on first composition.
        clearViewerToasts()
        screen = when {
            playlistEditor.editing != null -> Screen.PlaylistEdit
            gallery.enteredFromGallery -> {
                // Picks up files saved/deleted while in ImageView - see GalleryState.refresh.
                gallery.refresh()
                gallery.markReturnedTo(currentImage)
                Screen.Gallery
            }
            else -> playlistEditor.returnFromChildScreen()
        }
    }

    /**
     * Advances to the next photo, or - while playing a playlist - into/out of the title and end
     * slides: TITLE -> first photo -> ... -> last photo -> END -> (wraps back to) TITLE, mirroring
     * CameraSync3D's SlideshowViewModel.nextPhoto()/play() "relaunch" behavior.
     */
    /** Navigates forward, or asks first (see [pendingNavigation]) if an auto-align/correct-zoom
     *  preview is pending for the current photo - it would otherwise be silently discarded by
     *  [navigateNext]'s [PhotoToolsState.resetAll] call. */
    fun showNextImage() {
        if (photoTools.alignedPreview != null) {
            pendingNavigation = PendingNavigationDirection.NEXT
            return
        }
        navigateNext()
    }

    /** Same guard as [showNextImage], for the Previous direction. */
    fun showPreviousImage() {
        if (photoTools.alignedPreview != null) {
            pendingNavigation = PendingNavigationDirection.PREVIOUS
            return
        }
        navigatePrevious()
    }

    /** Logs one "picture viewed" event per photo landed on while a playlist is playing (title/end
     *  slides don't count) - shared by navigateNext/navigatePrevious/advanceSlideshow so manual
     *  navigation and the automated timer are counted the same way. */
    private fun trackPlaylistPhotoViewedIfApplicable() {
        if (playingPlaylist != null && playlistSlideKind == PlaylistSlideKind.PHOTO) {
            Analytics.logEvent("playlist_photo_viewed")
        }
    }

    private fun navigateNext() {
        // Space/Right (or the remote's Next) on PlaylistStartScreen starts the slideshow
        if (awaitingPlaylistStart) {
            startPlaylist()
            return
        }
        // Space/Right while the credits roll skips them (like a tap on CameraSync3D)
        if (isCreditsRolling) {
            onCreditsEnded()
            return
        }
        val upperBound = if (playingPlaylist != null) imageFiles.size else imageFiles.lastIndex
        if (currentImageIndex >= upperBound) {
            if (playingPlaylist != null && currentImageIndex == imageFiles.size) {
                currentImageIndex = -1 // replay: END -> TITLE
                photoTools.resetAll()
            }
            return
        }
        var nextIndex = currentImageIndex + 1
        if (anyPhotoFilterActive) {
            val visible = visiblePhotos(imageFiles)
            while (nextIndex < upperBound && imageFiles[nextIndex] !in visible) nextIndex++
            // Nothing further to skip to before the boundary (last photo / end slide) - stay put
            // rather than land on a filtered-out photo, which is what let raw/edited pairs both
            // stay browsable at the end of a list.
            if (nextIndex < imageFiles.size && imageFiles[nextIndex] !in visible) return
        }
        if (startLastImageCredits(nextIndex)) return
        currentImageIndex = nextIndex
        startEndSlideCreditsIfPlaced()
        photoTools.resetAll()
        updateViewerScreen()
        trackPlaylistPhotoViewedIfApplicable()
    }

    private fun navigatePrevious() {
        val lowerBound = if (playingPlaylist != null) -1 else 0
        if (currentImageIndex <= lowerBound) return
        var previousIndex = currentImageIndex - 1
        if (anyPhotoFilterActive) {
            val visible = visiblePhotos(imageFiles)
            while (previousIndex > lowerBound && imageFiles[previousIndex] !in visible) previousIndex--
            if (previousIndex >= 0 && imageFiles[previousIndex] !in visible) return
        }
        currentImageIndex = previousIndex
        creditsSlideIndex = null
        photoTools.resetAll()
        updateViewerScreen()
        trackPlaylistPhotoViewedIfApplicable()
    }

    /** Dismisses [pendingNavigation]'s dialog without navigating or touching the pending preview. */
    fun cancelPendingNavigation() {
        pendingNavigation = null
    }

    /** Discards the pending auto-align/correct-zoom preview (without writing it to disk) and
     *  carries out the navigation that was waiting on [pendingNavigation]. */
    fun discardAlignedPreviewAndNavigate() {
        val direction = pendingNavigation ?: return
        pendingNavigation = null
        photoTools.resetAll()
        when (direction) {
            PendingNavigationDirection.NEXT -> navigateNext()
            PendingNavigationDirection.PREVIOUS -> navigatePrevious()
        }
    }

    /** Writes the pending auto-align/correct-zoom preview to disk (see [performSaveAligned]) and,
     *  only if that succeeds, carries out the navigation that was waiting on [pendingNavigation] -
     *  a failed save leaves the preview and the dialog's trigger in place so the user can retry. */
    suspend fun confirmSaveAlignedAndNavigate() {
        val direction = pendingNavigation ?: return
        performSaveAligned()
        if (photoTools.alignedPreview != null) return // save failed - stay put, let saveToast report it
        pendingNavigation = null
        when (direction) {
            PendingNavigationDirection.NEXT -> navigateNext()
            PendingNavigationDirection.PREVIOUS -> navigatePrevious()
        }
    }

    /** Advances to the next photo (or the end slide) - used by the playlist auto-advance timer only. */
    fun advanceSlideshow() {
        if (imageFiles.isEmpty() || currentImageIndex >= imageFiles.size) return
        var nextIndex = currentImageIndex + 1
        if (anyPhotoFilterActive) {
            val visible = visiblePhotos(imageFiles)
            while (nextIndex < imageFiles.size && imageFiles[nextIndex] !in visible) nextIndex++
        }
        // on the last photo, the credits roll before going to the end slide; onCreditsEnded() moves on
        if (isCreditsRolling || startLastImageCredits(nextIndex)) return
        currentImageIndex = nextIndex
        startEndSlideCreditsIfPlaced()
        photoTools.resetAll()
        trackPlaylistPhotoViewedIfApplicable()
    }

    /**
     * Starts rolling the credits over the current photo instead of moving on to [nextIndex], if that's the end
     * slide and the credits are placed over the last image.
     * @return true if the credits started rolling
     */
    private fun startLastImageCredits(nextIndex: Int): Boolean {
        val playlist = playingPlaylist ?: return false
        if (nextIndex < imageFiles.size || playlistSlideKind != PlaylistSlideKind.PHOTO || !playlist.hasCreditsOnLastImage()) return false
        creditsSlideIndex = currentImageIndex
        return true
    }

    /** Called once a slide is reached going forward: on the end slide, its credits (if placed there) roll before its "the end" animation. */
    private fun startEndSlideCreditsIfPlaced() {
        creditsSlideIndex = currentImageIndex.takeIf {
            playlistSlideKind == PlaylistSlideKind.END && playingPlaylist?.hasCreditsOnEndSlide() == true
        }
    }

    /**
     * Called once the credits have completely rolled, or are skipped: over the last photo, moves on to the end
     * slide; on the end slide, lets its "the end" animation (and the soundtrack fade-out) start.
     */
    fun onCreditsEnded() {
        if (!isCreditsRolling) return
        creditsSlideIndex = null
        if (playlistSlideKind == PlaylistSlideKind.PHOTO) {
            currentImageIndex = imageFiles.size
            photoTools.resetAll()
        }
    }
}
