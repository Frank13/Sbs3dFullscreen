import androidx.compose.foundation.verticalScroll
import fr.camera3d.camera.feature_edit.autoalign.AutoAlignOptions
import fr.camera3d.camera.feature_edit.autoalign.EyeDisparityMode
import fr.camera3d.camera.feature_edit.autoalign.InfinityDisparity
import fr.camera3d.camera.feature_edit.autoalign.StereoWindowMode
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import sbs3dViewer.resources.menu_spm_window_title
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.camera3d.camera.feature_edit.videoalign.VideoAlignOptions
import fr.camera3d.camera.feature_playlists.domain.PlaylistItem
import fr.camera3d.camera.shared.SideBySideLikeliness
import fr.camera3d.camera.shared.RawEditedLabel
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.stringResource
import sbs3dViewer.resources.Res
import sbs3dViewer.resources.align_save_button
import sbs3dViewer.resources.cancel
import sbs3dViewer.resources.copy_from_image_exit_dialog_message
import sbs3dViewer.resources.copy_from_image_exit_ignore_button
import sbs3dViewer.resources.copy_from_image_realign_confirm_button
import sbs3dViewer.resources.copy_from_image_realign_dialog_message
import sbs3dViewer.resources.copy_from_image_realign_dialog_title
import sbs3dViewer.resources.discard_button
import sbs3dViewer.resources.image_settings_manual_align_step_label
import sbs3dViewer.resources.image_settings_settings_label
import sbs3dViewer.resources.ok
import sbs3dViewer.resources.share_destination_downloads
import sbs3dViewer.resources.share_destination_email
import sbs3dViewer.resources.share_dialog_title
import sbs3dViewer.resources.share_option_anaglyph
import sbs3dViewer.resources.share_option_left
import sbs3dViewer.resources.share_option_right
import sbs3dViewer.resources.share_option_sbs
import sbs3dViewer.resources.share_section_action
import sbs3dViewer.resources.share_section_image_type
import sbs3dViewer.resources.unsaved_align_changes_dialog_message
import sbs3dViewer.resources.unsaved_align_changes_dialog_title
import java.io.File

// Unlike Exif3dInfoPanel's InfoPanelShiftPercent, this label is meant to read as pinned to the
// screen glass rather than floating, so it's duplicated per half (for the same reason every other
// overlay is - a single copy would only appear in one eye) but not shifted apart.
private const val RawEditedLabelShiftPercent = 0f

// Same reasoning as RawEditedLabelShiftPercent: this is UI chrome, not a photo annotation, so it
// reads as pinned to the screen glass rather than floating.
private const val SettingsMenuShiftPercent = 0f

// Same sign convention as Exif3dInfoPanel's InfoPanelShiftPercent - the crop rectangle/blackout
// mask drawn while dragging is an overlay on top of the photo, so it gets the same per-half
// duplication + depth shift as everything else, per the user's spec ("draw a rectangle in 3D").
private const val CropOverlayShiftPercent = -0.01f

// The crop area's resize handles, and how far from its edges a press still grabs them.
private val CropHandleRadius = 9.dp
private val CropHandleReach = 18.dp

// Same rationale as CropOverlayShiftPercent, for the "Spot stereo issues" tool's pink rectangles.
private const val SpotIssueOverlayShiftPercent = -0.01f

// Hot pink - matches SpotStereoIssues.kt's PinkBgra (the color baked into the saved photo), so the
// live preview while drawing/reviewing looks the same as the result after Save.
private val SpotIssuePinkColor = Color(0xFFFF1493)

// Below this (screen px, in one eye-half's local space), a press-release is treated as an
// accidental click rather than a deliberate rectangle drag, so the tool stays in drawing mode
// instead of committing a near-zero-size rectangle. Shared by the crop tool and "Spot stereo
// issues" - both draw a rectangle by drag (see computeDragFraction).
private const val MinRectDragPx = 20f

// Case-insensitive-compared against File.extension (already lowercased at the call site) - see
// notLikely3DToken's doc for why .mpo is excluded.
private val JpegExtensions = setOf("jpg", "jpeg")

@Composable
fun ImageScreen(
    file: File,
    overrideBitmap: ImageBitmap? = null,
    // Depth [overrideBitmap] is to be shown at (see Desc3d.stereoWindowZPercent), null for the one of [file].
    overrideStereoWindowZPercent: Double? = null,
    showInfoPanel: Boolean = false,
    hasAlignedPreview: Boolean = false,
    isAligning: Boolean = false,
    alignToast: AlignToast? = null,
    saveToast: SaveToast? = null,
    shareToast: ShareToast? = null,
    videoAlignToast: VideoAlignToast? = null,
    videoAlignProgress: Float? = null,
    videoAlignOptions: VideoAlignOptions = VideoAlignOptions(),
    keepBestOfEachOnly: Boolean = false,
    favoritesOnly: Boolean = false,
    excludeStereoIssues: Boolean = false,
    showPhotoFilters: Boolean = true,
    // False while playing a playlist - see InfoPanel's showEditTools.
    showEditTools: Boolean = true,
    checkLikelySideBySide: Boolean = true,
    halveLeftRightImages: Boolean = true,
    // Set only while playing a playlist photo with "force fullscreen by scrolling" on (see
    // FullscreenScrollStereoImage): the photo, its scrolling duration and the playlist's speed limit.
    fullscreenScrollPhoto: PlaylistItem? = null,
    fullscreenScrollDurationMs: Long? = null,
    scrollSpeedLimitPercent: Float = 0f,
    onFullscreenScrollDurationMs: (Long) -> Unit = {},
    // Set only while playing a playlist photo: its comment is drawn over the photo (see PlaylistCommentOverlay).
    playlistComment: PlaylistItem? = null,
    mode3D: Boolean = false,
    initialMenuExpanded: Boolean = false,
    manualAlignMode: Boolean = false,
    manualAlignOffsetX: Float = 0f,
    manualAlignOffsetY: Float = 0f,
    manualAlignStepPercent: Float = 0.5f,
    cropMode: Boolean = false,
    cropRect: CropRectFraction? = null,
    cropRatio: CropRatio = CropRatio.FREE,
    cropPreview: Boolean = false,
    spotIssuesMode: Boolean = false,
    spotIssueRects: List<IssueRectFraction> = emptyList(),
    clickAlignMode: Boolean = false,
    clickAlignLeftPoint: PointFraction? = null,
    clickAlignRightPoint: PointFraction? = null,
    clickAlignPreviewActive: Boolean = false,
    clickAlignPreview: ClickAlign.Preview? = null,
    copyDirection: CopyDirection? = null,
    copyAlignLeftPoint: PointFraction? = null,
    copyAlignRightPoint: PointFraction? = null,
    copyMask: CopyFromImageMask? = null,
    copyLayers: List<CopyLayer> = emptyList(),
    copyRealignPrompt: Boolean = false,
    copyExitPrompt: Boolean = false,
    copyUnalignedPreview: Boolean = false,
    copyBrushRadius: Float = 0.04f,
    copyBrush: CopyBrush = CopyBrush.SOFT,
    // Offers the brush picker's 3D on/off button (see PhotoToolsState.copy3DOff).
    showCopy3DButton: Boolean = false,
    copy3DOff: Boolean = false,
    // True when "Copy from image" is operated from the 2D remote control window (see
    // RemoteControlWindow.kt's RemoteCopyEditor): this screen then only shows the photo with the
    // painting applied live, at its original framing, i.e. as it will be saved.
    copyDisplayOnly: Boolean = false,
    pendingNavigation: PendingNavigationDirection? = null,
    onConfirmSaveAlignedAndNavigate: () -> Unit = {},
    onDiscardAlignedPreviewAndNavigate: () -> Unit = {},
    onCancelPendingNavigation: () -> Unit = {},
    photoToolActions: PhotoToolActions = PhotoToolActions(),
    // Shows DeletePhotoDialog, whether or not the info panel is open (see Main.kt's deletePromptShown).
    deletePromptShown: Boolean = false,
    onDeletePromptDismissed: () -> Unit = {},
    onKeepBestOfEachOnlyChosen: (Boolean) -> Unit = {},
    onFavoritesOnlyChosen: (Boolean) -> Unit = {},
    onExcludeStereoIssuesChosen: (Boolean) -> Unit = {},
    onHalveLeftRightImagesChosen: (Boolean) -> Unit = {},
    onMode3DChosen: (Boolean) -> Unit = {},
    // The Settings popup's stereo-window tile (null = not offered, e.g. while a playlist plays).
    autoAlignMenu: AutoAlignOptionsMenu? = null,
    onManualAlignStepPercentChosen: (Float) -> Unit = {},
    onExitFullscreen: () -> Unit = {},
    onNextImage: () -> Unit = {},
    onPreviousImage: () -> Unit = {},
    onToggleInfoPanel: () -> Unit = {},
    // Shows the depth map (see DepthMap) in place of the photo. Main.kt turns it off where it isn't available.
    depthMapShown: Boolean = false,
    onToggleDepthMap: (() -> Unit)? = null,
    onCtrlZoomed: () -> Unit = {},
    lastShareType: Share.ShareType = Share.ShareType.SBS,
    lastShareDestination: Share.Destination = Share.Destination.EMAIL,
    onShareChosen: (Share.ShareType, Share.Destination) -> Unit = { _, _ -> },
    onImageLoaded: () -> Unit = {},
    onRequestKeyboardFocus: () -> Unit = {},
    onDialogShownChanged: (Boolean) -> Unit = {},
    // Reports InfoPanel's PhotoToolsUiState.photoUnreadable input, for the 2D remote control
    // window's copy of the panel (see RemoteControlWindow.kt), which lives outside this screen.
    onPhotoUnreadableChanged: (Boolean) -> Unit = {},
    // False in remote-control mode: the info panel lives in the 2D remote window, so the settings
    // menu's "Info panel" row would toggle nothing.
    showInfoPanelItem: Boolean = true,
    // False in remote-control mode: the settings menu lives in the 2D remote window instead (see
    // RemoteControlWindow.kt's RemoteMenuPanel), next to its info panel.
    showSettingsMenu: Boolean = true,
) {
    // Decoded off the UI thread (large side-by-side 3D JPEGs can take a while) through
    // ImageDecodeCache - which also prefetches Next/Previous neighbors (see Main.kt) so most
    // navigation lands here with the bitmap already decoded - so a loading overlay drawn by the
    // caller (see Main.kt's isEnteringFullscreen/FullscreenLoadingOverlay) actually gets a chance
    // to render on a cold decode instead of the whole composition blocking until it finishes.
    var fileBitmap by remember(file) { mutableStateOf<ImageBitmap?>(null) }
    // True once decode finishes and failed (corrupt/truncated/not-actually-an-image file) - shown
    // as an error placeholder instead of crashing the whole app, which double-clicking an
    // arbitrary file via Windows' file association could otherwise trigger. See
    // ImageDecodeCache.Result.Failed.
    var decodeFailed by remember(file) { mutableStateOf(false) }
    // Online-only OneDrive file (see CloudFiles): DOWNLOADING while the first read blocks on the
    // download, WAITING once it failed (OneDrive not running, offline, timeout) - then retried
    // every CloudRetryDelayMillis for as long as this photo is shown, so it opens by itself as
    // soon as OneDrive is back, without the user having to navigate away and back.
    var cloudState by remember(file) { mutableStateOf(CloudPhotoState.NONE) }
    LaunchedEffect(file) {
        decodeFailed = false
        if (ImageDecodeCache.peek(file) == null && withContext(Dispatchers.IO) { CloudFiles.isNotDownloaded(file) }) {
            cloudState = CloudPhotoState.DOWNLOADING
        }
        while (true) {
            when (val result = ImageDecodeCache.load(file)) {
                is ImageDecodeCache.Result.Loaded -> {
                    fileBitmap = result.bitmap
                    cloudState = CloudPhotoState.NONE
                    break
                }
                ImageDecodeCache.Result.Failed -> {
                    decodeFailed = true
                    cloudState = CloudPhotoState.NONE
                    break
                }
                ImageDecodeCache.Result.CloudUnavailable -> {
                    cloudState = CloudPhotoState.WAITING
                    delay(CloudRetryDelayMillis)
                }
            }
        }
    }
    val imageBitmap = overrideBitmap ?: fileBitmap
    val photoUnreadable = (decodeFailed || cloudState != CloudPhotoState.NONE) && imageBitmap == null
    LaunchedEffect(photoUnreadable) { onPhotoUnreadableChanged(photoUnreadable) }
    LaunchedEffect(fileBitmap, decodeFailed, cloudState) {
        // A pending OneDrive download/wait also ends the fullscreen loading overlay, so its 3D
        // toast is visible instead of an endless spinner.
        if (fileBitmap != null || decodeFailed || cloudState != CloudPhotoState.NONE) onImageLoaded()
    }

    // Bumped (never reset) whenever a freshly-loaded JPEG's color profile across its vertical
    // midline reads as visually continuous rather than a stereo seam (see SideBySideLikeliness,
    // synced from the Camera 3D Android app's ShareFragment import-check) - i.e. the file probably
    // isn't a side-by-side 3D photo. A token rather than a Boolean so NotLikely3DToast re-flashes
    // even when navigating back to a photo already flagged once (see StereoToast's trigger-identity
    // doc). Limited to .jpg/.jpeg (not .mpo, whose composed-in-memory bitmap this check was never
    // measured against - see the LaunchedEffect(file) above). Skipped entirely when
    // [checkLikelySideBySide] is false (playing a playlist, whose photos may legitimately be
    // half-width or otherwise not match the heuristic).
    var notLikely3DToken by remember { mutableStateOf(0) }
    LaunchedEffect(fileBitmap) {
        val bitmap = fileBitmap
        if (checkLikelySideBySide && bitmap != null && file.extension.lowercase() in JpegExtensions) {
            val notLikely3D = withContext(Dispatchers.Default) {
                // SideBySideLikeliness only ever samples the two columns straddling the vertical
                // midline (x = width/2-1 and width/2, every row) - reading just that 2px-wide
                // strip via toPixelMap's startX/width instead of the whole bitmap avoids copying
                // an entire full-resolution stereo photo (tens of MB) into an IntArray just to
                // look at two columns of it. Matches isLikelySideBySide's own width<2 guard so a
                // 1px-wide (or narrower) bitmap never reaches the negative startX below.
                if (bitmap.width < 2) {
                    false
                } else {
                    val midX = bitmap.width / 2 - 1
                    val pixelMap = bitmap.toPixelMap(startX = midX, startY = 0, width = 2, height = bitmap.height)
                    !SideBySideLikeliness.isLikelySideBySide(bitmap.width, bitmap.height) { x, y -> pixelMap[x - midX, y].toArgb() }
                }
            }
            if (notLikely3D) notLikely3DToken++
        }
    }

    // Hosted here rather than inside Exif3dInfoPanel so the toast survives the panel being
    // toggled closed (pressing Shift/Ctrl again), which removes Exif3dInfoPanel (and any state
    // it holds) from composition.
    var exifUpdateToken by remember(file) { mutableStateOf(0) }
    var exifUpdateFailedToken by remember(file) { mutableStateOf(0) }

    // Opened by the settings menu's "Share" row (see SettingsMenuHalf) - which ShareType the
    // dialog offers is fixed, so this is just a visibility flag, closed as soon as a choice (or
    // Cancel) is made.
    var showShareDialog by remember(file) { mutableStateOf(false) }

    // Opened by the settings menu's "Settings" row (see SettingsMenuHalf) - a small dialog holding
    // every app-wide setting that isn't a plain on/off toggle simple enough for its own menu row
    // (today just manualAlignStepPercent). Not remember(file)-scoped like showShareDialog: it's an
    // app-wide panel unrelated to the current photo, so it should stay open across Next/Previous.
    var showSettingsDialog by remember { mutableStateOf(false) }

    // Reported by InfoPanel (see its onDialogOpenChanged) so this can be folded into
    // anyDialogShown below. showInfoPanel-gated too, in case InfoPanel's own reset (its
    // DisposableEffect) races with a later recomposition.
    var infoPanelDialogOpen by remember(file) { mutableStateOf(false) }

    // Under "3D mode" every dialog below renders in-scene (see Mode3D.kt's
    // Stereo3DAlertDialog) rather than as a separate native window, so its TextButtons/TextFields
    // are real, focusable Compose nodes in the SAME window as Main.kt's root Box - reported up via
    // onDialogShownChanged so Main.kt's onPreviewKeyEvent stops hijacking Escape/Space/arrow
    // keys/"A" as app-wide shortcuts while one is open, letting them reach the dialog instead (see
    // Stereo3DAlertDialogHalf's own Escape handling and its TextField's auto-focus). Once the
    // dialog closes, that focused node is disposed and Compose is left with no current focus owner
    // at all, so onPreviewKeyEvent would otherwise silently stop firing even though the root Box
    // modifier chain hasn't changed - re-requesting focus once every dialog here has closed
    // restores that path.
    // Closed as soon as Save is chosen, while copyExitPrompt lasts until the tool ends.
    val copyExitDialogShown = copyExitPrompt && !isAligning && !copyDisplayOnly
    val anyDialogShown = infoPanelDialogOpen || showShareDialog || showSettingsDialog || pendingNavigation != null ||
        (copyRealignPrompt && !copyDisplayOnly) || copyExitDialogShown || deletePromptShown
    LaunchedEffect(anyDialogShown) {
        onDialogShownChanged(anyDialogShown)
        if (!anyDialogShown) onRequestKeyboardFocus()
    }

    // The crop rectangle as the current drag (drawing, resizing or moving it) leaves it, in left-half-local
    // screen px (same space Stereo3DCursorHost's cursor uses), null between drags - purely ephemeral UI
    // state, reset whenever cropMode goes false (Cancel/Save/Escape) so it never survives past that.
    var cropDragRectPx by remember(file) { mutableStateOf<Rect?>(null) }
    // Where the user dragged the ratio picker - not remember(file)-scoped, so it stays put across photos.
    val cropRatioPickerPosition = remember { mutableStateOf(ToolPanelDefaultPosition) }
    LaunchedEffect(cropMode) {
        if (!cropMode) {
            cropDragRectPx = null
        }
    }

    // Live drag corners while a "Spot stereo issues" rectangle is being drawn - same treatment as
    // cropDragRectPx, but reset per spotIssuesMode rather than per rectangle
    // (see AppViewModel.addSpotIssueRect): the tool stays active after each release so another
    // rectangle can be drawn immediately.
    var spotIssueDragStartPx by remember(file) { mutableStateOf<Offset?>(null) }
    var spotIssueDragCurrentPx by remember(file) { mutableStateOf<Offset?>(null) }
    LaunchedEffect(spotIssuesMode) {
        if (!spotIssuesMode) {
            spotIssueDragStartPx = null
            spotIssueDragCurrentPx = null
        }
    }

    // Recomputes the Shift-held preview (see ClickAlign.Preview) whenever it's actually needed:
    // Shift just got pressed, or either point moved while Shift is already held. Left stale (not
    // cleared) once Shift releases - onRequestClickAlignPreview only kicks off a fresh Dispatchers.IO
    // computation, and re-showing the same preview instantly next time Shift is pressed again (before
    // either point moves) is preferable to a blank frame while it's recomputed for no reason.
    LaunchedEffect(clickAlignPreviewActive, clickAlignLeftPoint, clickAlignRightPoint) {
        if (clickAlignPreviewActive && clickAlignLeftPoint != null && clickAlignRightPoint != null) {
            photoToolActions.onRequestClickAlignPreview()
        }
    }

    // "Copy from image" phases: first pick one matching point per eye (exactly like click align),
    // then - once both are set - paint with the brush. See PhotoToolsState.copyPaintingPhase.
    val copyMode = copyDirection != null
    val copyPointsSet = copyMode && copyAlignLeftPoint != null && copyAlignRightPoint != null
    // Leaving the tool: back to the plain 3D photo with the painting applied, behind the Save/Ignore dialog.
    val copyResultOnly = copyDisplayOnly || copyExitPrompt
    val copyPainting = copyPointsSet && !copyResultOnly
    val copyPickingPoints = copyMode && !copyPointsSet && !copyResultOnly
    // 3D turned off with the brush picker's button, on a display that is still fusing both halves:
    // paint on the same layout the points are picked on, an identical [left | right] pair in each half.
    val copyPaintComparison = copyPainting && mode3D && copy3DOff
    // On a 2D screen, both halves are looked at side by side: the cursor roams over the whole window, and painting works from either half (see Stereo3DCursorHost's flat).
    val copyFlat = copyMode && !mode3D && !copyResultOnly
    // Whether the painting view crops the eyes to align them on the two clicked points: only where the
    // two eyes are seen side by side, where it helps match what's painted to where it's read from.
    // Fused in 3D, that alignment would move the whole scene in depth: show the photo's own alignment
    // there, as it will be saved. Shift-held drops it everywhere (see PhotoToolsState.copyUnalignedPreview).
    fun copyAlignedFor(comparison: Boolean) = !copyUnalignedPreview && (copyFlat || comparison)
    val copyAligned = copyAlignedFor(copyPaintComparison)
    // Previous brush position (eye-half fraction) within the current stroke, so consecutive mouse
    // moves are joined by a continuous line of dabs - null between strokes. Only read from pointer
    // callbacks, never during composition.
    val lastCopyPaint = remember(file) { mutableStateOf<PointFraction?>(null) }
    // Clamped left-half-local cursor position for the brush outline - only read inside
    // CopyBrushOutline's draw lambda, so moving the mouse doesn't recompose this whole screen.
    val copyBrushPos = remember { mutableStateOf<Offset?>(null) }
    // Window x of the half the current stroke started in, null between strokes: a stroke straying over
    // the midline goes on relative to that half instead of jumping to the other side of the photo.
    val copyStrokeHalfX = remember { mutableStateOf<Float?>(null) }
    // A stroke interrupted by a dialog or by leaving the tool ends there: the mouse release may then
    // never be reported as a stroke's, and the next one must not be joined to it.
    val copyStrokesAllowed = copyPainting && !anyDialogShown
    LaunchedEffect(copyStrokesAllowed) {
        if (!copyStrokesAllowed) {
            lastCopyPaint.value = null
            copyStrokeHalfX.value = null
        }
    }
    // The cursor is over the brush picker: with the two eyes side by side, inactive preview brushes
    // then show what its buttons and slider do (see CopyBrushOutline's call below).
    var copyCursorOverPicker by remember { mutableStateOf(false) }
    // Where the user dragged the brush picker - not remember(file)-scoped, so it stays put across photos.
    val copyBrushPickerPosition = remember { mutableStateOf(ToolPanelDefaultPosition) }
    // derivedStateOf so this screen only recomposes when Save becomes enabled, not on every stroke
    // (each one bumps the mask's version).
    val hasCopyPainting by remember(copyMask, copyLayers) { derivedStateOf { copyLayers.isNotEmpty() || (copyMask != null && !copyMask.isEmpty) } }

    // Ctrl+wheel zoom (see StereoImage's zoom/zoomPan): one scale + translation (half-local px,
    // top-left origin) applied identically to both eye-halves, so the pair stays fused. Only while
    // plainly viewing, in manual align (arrow-key driven, no click mapping), in click align and in
    // "Copy from image" (their clicks/crosshairs/brush go through zoomToBox/boxToZoom) - the other
    // photo tools map clicks/drags from screen px assuming an unzoomed image, so zooming is disabled
    // (and reset) while any of them is active. Reset per photo too, when switching to or from the
    // comparison layout (which zooms each quarter-window sub-box, not each half), and when copy's
    // painting phase starts or ends (its aligned crop frames the photo differently).
    val zoomAllowed = !cropMode && !spotIssuesMode &&
        fullscreenScrollPhoto == null && !anyDialogShown
    // What the photo says of itself wins over the global setting, which stays the one shown in the menu.
    val contentFullWidth = rememberRecordedHalfWidth(file)?.not() ?: halveLeftRightImages
    val imageScaleX = imageScaleX(mode3D, contentFullWidth)
    // Stereoscopic window chosen for this photo. Not while drawing or picking points on it: these tools map the mouse to an
    // unshifted photo. Nor in the views which don't apply it, where the overlays must not move either.
    val clickAlignPicking = clickAlignMode && !(clickAlignPreviewActive && clickAlignPreview != null)
    val fileStereoWindowZPercent = rememberStereoWindowZPercent(file)
    val stereoWindowZPercent = (overrideStereoWindowZPercent?.toFloat()?.takeIf { overrideBitmap != null } ?: fileStereoWindowZPercent)
        .takeUnless { cropMode || spotIssuesMode || copyMode || clickAlignPicking } ?: 0f
    val zoomPerSubBox = ((clickAlignMode || copyPickingPoints) && mode3D) || copyPaintComparison
    // Turning 3D off/on while painting keeps the zoom, converted to the other layout (see CopyBrushPicker below).
    val zoomResetKey = zoomPerSubBox && !copyPainting
    var zoom by remember(file, zoomResetKey, copyPainting) { mutableStateOf(1f) }
    var zoomPan by remember(file, zoomResetKey, copyPainting) { mutableStateOf(Offset.Zero) }
    // While zoomed, a click-drag on the photo pans it (riding on Stereo3DCursorHost's rect drag,
    // like the crop tool). Previous drag position, null between drags - only read from pointer callbacks.
    // Not while painting, where a drag is a brush stroke: zooming out then in elsewhere moves around.
    val zoomPanning = zoomAllowed && zoom > 1f && !copyPainting
    val lastPanPos = remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(zoomAllowed) {
        if (!zoomAllowed) {
            zoom = 1f
            zoomPan = Offset.Zero
        }
    }

    var depthMap by remember(file, imageBitmap, contentFullWidth) { mutableStateOf<DepthMap.Result?>(null) }
    // Cursor position for HoveredDisparityLabel, only read there. Null over a control or out of the window.
    val depthMapCursor = remember { mutableStateOf<Offset?>(null) }
    // New at each failure, for the toast to show again.
    var depthMapFailure by remember(file, imageBitmap) { mutableStateOf<Any?>(null) }
    // For DepthMapEdgesToast.
    var depthMapEdges by remember(file, imageBitmap, contentFullWidth) { mutableStateOf<DepthMap.EdgeDisparities?>(null) }
    LaunchedEffect(imageBitmap, contentFullWidth, depthMapShown) {
        val bitmap = imageBitmap
        if (!depthMapShown || bitmap == null) {
            depthMap = null
            depthMapEdges = null
            depthMapFailure = null
            return@LaunchedEffect
        }
        val result = withContext(DepthMapDispatcher) {
            try {
                DepthMap.compute(bitmap, halfWidth = !contentFullWidth) { ensureActive() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) { // also an OutOfMemoryError, on a huge photo
                null
            }
        }
        Analytics.logEvent("depth_map", mapOf("success" to (result?.reliable == true)))
        depthMap = result
        if (result?.reliable == true) depthMapEdges = result.edges else depthMapFailure = Any()
    }

    // Alt+click: disparity of the point under the cursor (see PointDisparity). Only on the plain photo, and not during a
    // task, which may be using OpenCV.
    val disparityAllowed = showEditTools && fullscreenScrollPhoto == null && !manualAlignMode && !cropMode && !spotIssuesMode &&
        !clickAlignMode && !copyMode && !anyDialogShown && !isAligning
    // An array, so that clicking the same point again is a new request.
    var disparityRequest by remember(file, imageBitmap, disparityAllowed) { mutableStateOf<Array<PointFraction>?>(null) }
    var disparityResult by remember(file, imageBitmap, disparityAllowed) { mutableStateOf<DisparityResult?>(null) }
    LaunchedEffect(disparityRequest) {
        val point = disparityRequest?.first() ?: return@LaunchedEffect
        val bitmap = imageBitmap ?: return@LaunchedEffect
        depthMapEdges = null // its toast is at the same place
        val result = withContext(Dispatchers.Default) {
            runCatching { PointDisparity.measure(bitmap, point, halfWidth = !contentFullWidth, stereoWindowZPercent.toDouble()) }
                .getOrElse { DisparityResult.NotFound() }
        }
        Analytics.logEvent("measure_disparity", mapOf("found" to (result is DisparityResult.Found)))
        disparityResult = result
        delay(DisparityToastDuration)
        disparityResult = null
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val halfWidthPx = with(density) { (maxWidth / 2).toPx() }
        val boxHeightPx = with(density) { maxHeight.toPx() }
        // Width of the box each zoom applies to: one physical half, or one comparison sub-box.
        val zoomBoxWidthPx = if (zoomPerSubBox) halfWidthPx / 2f else halfWidthPx
        // x of the left edge of the eye photo [pos] is over: a whole half when copyFlat, a sub-box in the
        // comparison layout, and always 0 for a fused 3D photo.
        fun eyeBoxX(pos: Offset) = if ((copyFlat || zoomPerSubBox) && pos.x >= zoomBoxWidthPx) zoomBoxWidthPx else 0f

        fun eyePhotoLayout(bitmap: ImageBitmap) =
            EyePhotoLayout(halfWidthPx, boxHeightPx, bitmap.width / 2, bitmap.height, imageScaleX, stereoWindowZPercent / 100, zoom, zoomPan)

        /** [imagePercent]: see SeenDisparity.of. */
        fun seenDisparity(imagePercent: Double) = imageBitmap?.let {
            SeenDisparity.of(imagePercent, it.width / 2, it.height, halfWidth = !contentFullWidth, stereoWindowZPercent.toDouble())
        }

        // Where one eye's whole photo is drawn while cropping (never zoomed then), in left-half-local px.
        fun cropPhotoBounds(bitmap: ImageBitmap): Rect {
            val (offset, size) = fitCrop(IntSize(bitmap.width / 2, bitmap.height), halfWidthPx, boxHeightPx, imageScaleX)
            return Rect(offset, size)
        }
        // The crop rectangle resulting from a drag: the current one resized or moved if the drag started on
        // it, else a new one, null if that one is too small yet. cropRect itself only changes on release, so
        // the whole drag is always applied to what it started on.
        fun cropRectAfterDrag(bitmap: ImageBitmap, start: Offset, end: Offset): Rect? {
            val bounds = cropPhotoBounds(bitmap)
            // The 3D display stretches what's on screen 2x horizontally: halved there, the ratio looks right.
            val screenRatio = cropRatio.value?.let { if (mode3D) it * Mode3DScaleX else it }
            val current = cropRect?.toPx(bounds)
            val reach = with(density) { CropHandleReach.toPx() }
            val grab = current?.let { cropGrabAt(it, start, if (mode3D) reach * Mode3DScaleX else reach, reach) }
            if (grab != null) return dragCropRect(current, grab, end - start, screenRatio, bounds, MinRectDragPx)
            fun Offset.insidePhoto() = Offset(x.coerceIn(bounds.left, bounds.right), y.coerceIn(bounds.top, bounds.bottom))
            val (from, to) = if (screenRatio != null) constrainDragToRatio(start, end, screenRatio, bounds)
                else start.insidePhoto() to end.insidePhoto()
            return Rect(minOf(from.x, to.x), minOf(from.y, to.y), maxOf(from.x, to.x), maxOf(from.y, to.y))
                .takeIf { it.width >= MinRectDragPx && it.height >= MinRectDragPx }
        }

        Stereo3DCursorHost(
            // In click align and copy's point picking, zoomPanning + rawClickActive together: a drag pans, a click still
            // places a point (see Stereo3DCursorHost's rawClickActive doc).
            rectDragActive = (cropMode && !cropPreview && !anyDialogShown) || spotIssuesMode || (copyPainting && !anyDialogShown) || zoomPanning,
            rawClickActive = clickAlignMode || copyPickingPoints,
            onRawClick = { halfLocal, isRightHalf ->
                val bitmap = imageBitmap
                val onPointSet = if (copyPickingPoints) photoToolActions.onCopyAlignPointSet else photoToolActions.onClickAlignPointSet
                if (bitmap != null) {
                    val halfWidthSrc = bitmap.width / 2
                    if (mode3D) {
                        // Comparison layout (see ClickAlignComparisonLayout): both physical halves
                        // show an identical [left image | right image] pair, so isRightHalf is
                        // irrelevant - halfLocal is always relative to one physical half, which
                        // itself splits into two equal sub-boxes.
                        val subBoxWidthPx = halfWidthPx / 2f
                        val isLeftSub = halfLocal.x < subBoxWidthPx
                        val localX = if (isLeftSub) halfLocal.x else halfLocal.x - subBoxWidthPx
                        val unzoomed = zoomToBox(Offset(localX, halfLocal.y), zoom, zoomPan)
                        val point = pixelToImageFraction(unzoomed, subBoxWidthPx, boxHeightPx, halfWidthSrc, bitmap.height, imageScaleX)
                        onPointSet(isLeftSub, point)
                    } else {
                        // Default layout: each physical half already shows one whole eye's photo
                        // (see StereoImage's doc), so isRightHalf alone says which eye was clicked.
                        val unzoomed = zoomToBox(halfLocal, zoom, zoomPan)
                        val point = pixelToImageFraction(unzoomed, halfWidthPx, boxHeightPx, halfWidthSrc, bitmap.height, imageScaleX)
                        onPointSet(!isRightHalf, point)
                    }
                }
            },
            onAltClick = if (!disparityAllowed) null else { leftDot ->
                imageBitmap?.let { eyePhotoLayout(it).toFraction(leftDot, rightEye = false) }?.let { disparityRequest = arrayOf(it) }
            },
            mode3D = mode3D,
            // Normally the cursor's depth registry is only consulted under "3D mode" (see
            // Stereo3DCursorHost's doc) - overridden on here too while the click-align tool is
            // active, so the cursor matches the 0%-depth image/crosshairs it's hovering (see the
            // .cursor3DDepthTarget(0f) below) instead of always floating at the default -1%.
            useDepthRegistry = mode3D || clickAlignMode || copyMode,
            outlineOnly = manualAlignMode || clickAlignMode || copyPickingPoints,
            // The brush outline (see CopyBrushOutline) stands in for the cursor over the photo.
            hideDotOffTargets = copyPainting && !anyDialogShown,
            flat = copyFlat,
            // With 3D mode off, the panels are single copies, without any depth.
            stereoWindowShift = if (mode3D) stereoWindowZPercent / 100 else 0f,
            // Aliases the mouse wheel to the Next/Previous arrow keys (see Main.kt's
            // onPreviewKeyEvent), same "backward" = forward-in-time convention as scrolling down a
            // list: scrolling backward/down (positive delta) advances to the next image, scrolling
            // forward/up (negative delta) goes back. Disabled while a photo tool is active or a
            // dialog is open, matching Main.kt's arrow-key handling, which repurposes/swallows
            // navigation during those modes (navigating would otherwise discard the pending edit,
            // e.g. click align's placed points).
            onScroll = { delta ->
                if (copyPainting) {
                    // Wheel resizes the "Copy from image" brush instead: forward/up grows it.
                    val eyeHeight = imageBitmap?.height
                    val factor = if (delta < 0) 1.15f else if (delta > 0) 1f / 1.15f else 1f
                    if (eyeHeight != null && factor != 1f) photoToolActions.onScaleCopyBrush(factor, eyeHeight)
                } else if (!manualAlignMode && !cropMode && !spotIssuesMode && !clickAlignMode && !copyMode && !anyDialogShown) {
                    if (delta > 0) onNextImage() else if (delta < 0) onPreviousImage()
                }
            },
            // Ctrl+wheel zooms around the cursor instead (forward/up zooms in), never below 1x.
            onCtrlScroll = if (!zoomAllowed) null else { delta, cursorPos ->
                val at = Offset(cursorPos.x - eyeBoxX(cursorPos), cursorPos.y)
                onCtrlZoomed()
                val newZoom = when {
                    delta < 0 -> zoom * ZoomStep
                    delta > 0 -> zoom / ZoomStep
                    else -> zoom
                }.coerceIn(1f, MaxZoom)
                // Once per zoom session (leaving 1x), not per wheel notch.
                if (zoom == 1f && newZoom > 1f) Analytics.logEvent("photo_zoom")
                zoomPan = zoomedPan(zoomPan, zoom, newZoom, at, zoomBoxWidthPx, boxHeightPx)
                zoom = newZoom
            },
            // Hidden over a control, where the cursor dot shows instead (see hideDotOffTargets).
            onCursorMove = { pos, overTarget, overPanel ->
                copyCursorOverPicker = overPanel
                depthMapCursor.value = pos.takeUnless { overTarget || overPanel }
                copyBrushPos.value = if (overTarget || pos == null) null else Offset(pos.x - (copyStrokeHalfX.value ?: eyeBoxX(pos)), pos.y)
            },
            onRectDragChange = { start, current ->
                val bitmap = imageBitmap
                if (zoomPanning) {
                    val previous = lastPanPos.value
                    if (current != null && previous != null) {
                        zoomPan = clampedPan(zoomPan + (current - previous), zoom, zoomBoxWidthPx, boxHeightPx)
                    }
                    lastPanPos.value = current
                } else if (copyPainting) {
                    if (start == null || current == null || bitmap == null || !copyStrokesAllowed) {
                        lastCopyPaint.value = null
                        copyStrokeHalfX.value = null
                    } else {
                        val strokeHalfX = eyeBoxX(start)
                        copyStrokeHalfX.value = strokeHalfX
                        val (origin, cropSize) = copyEyeCrop(bitmap, aligned = copyAligned, copyAlignLeftPoint, copyAlignRightPoint,
                            isLeftEye = !copyDirection.targetIsRight)
                        val to = logicalToEyeFraction(zoomToBox(Offset(current.x - strokeHalfX, current.y), zoom, zoomPan), zoomBoxWidthPx, boxHeightPx, origin, cropSize, bitmap, imageScaleX)
                        photoToolActions.onCopyPaintStroke(bitmap.width / 2, bitmap.height, lastCopyPaint.value, to)
                        lastCopyPaint.value = to
                    }
                } else if (spotIssuesMode) {
                    spotIssueDragStartPx = start
                    spotIssueDragCurrentPx = current
                } else if (cropMode) {
                    cropDragRectPx = if (start != null && current != null && bitmap != null) cropRectAfterDrag(bitmap, start, current) else null
                }
            },
            onRectDragEnd = onRectDragEnd@{ start, end ->
                // The brush already painted (or the pan already moved) along the drag in onRectDragChange.
                if (copyPainting || zoomPanning) return@onRectDragEnd
                val bitmap = imageBitmap
                if (bitmap != null && spotIssuesMode) {
                    val frac = computeDragFraction(bitmap, imageScaleX, halfWidthPx, boxHeightPx, start, end)
                    if (frac != null) photoToolActions.onSpotIssueRectAdded(IssueRectFraction(frac[0], frac[1], frac[2], frac[3]))
                } else if (bitmap != null && cropMode && start != end) {
                    cropRectAfterDrag(bitmap, start, end)?.let {
                        photoToolActions.onCropRectFinalized(it.toCropFraction(cropPhotoBounds(bitmap)))
                    }
                }
                if (spotIssuesMode) {
                    spotIssueDragStartPx = null
                    spotIssueDragCurrentPx = null
                }
            },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    // Only while the click-align tool is active - see the useDepthRegistry doc
                    // above and CLAUDE.md's cursor3DDepthTarget note. 0% matches the depth the
                    // comparison layout/crosshairs/preview are all drawn at (no shift - see
                    // ClickAlignComparisonLayout's doc), unlike every other registered panel here,
                    // which floats at a small negative %.
                    .then(if (clickAlignMode || copyMode) Modifier.cursor3DDepthTarget(0f) else Modifier),
                contentAlignment = Alignment.Center
            ) {
                imageBitmap?.let { bitmap ->
                    val preview = clickAlignPreview
                    if (copyMode) {
                        CopyFromImageView(bitmap, imageScaleX, copyDirection, copyAlignLeftPoint, copyAlignRightPoint,
                            aligned = copyPainting && copyAligned, copyMask, copyLayers, zoom, zoomPan,
                            comparison = zoomPerSubBox)
                        if (copyPainting && !anyDialogShown) CopyBrushOutline(bitmap, imageScaleX, copyBrushPos, copyBrushRadius, copyBrush, copyAlignLeftPoint, copyAlignRightPoint,
                            aligned = copyAligned, copyDirection, mode3D, zoom, comparison = copyPaintComparison)
                        // While hovering the brush picker (where the real outline is hidden), on a layout showing both
                        // eyes side by side: a fake brush centered in each eye's box previews the chosen side, size and
                        // shape. Only drawn - a click there still goes to the picker, never to the photo.
                        if (copyPainting && !anyDialogShown && copyCursorOverPicker && (copyFlat || copyPaintComparison)) {
                            val previewPos = rememberUpdatedState<Offset?>(Offset(zoomBoxWidthPx / 2f, boxHeightPx / 2f))
                            CopyBrushOutline(bitmap, imageScaleX, previewPos, copyBrushRadius, copyBrush, copyAlignLeftPoint, copyAlignRightPoint,
                                aligned = copyAligned, copyDirection, mode3D, zoom, comparison = copyPaintComparison)
                        }
                    } else if (clickAlignMode && clickAlignPreviewActive && preview != null) {
                        when (preview) {
                            is ClickAlign.Preview.Split -> ClickAlignSplitPreview(preview.left, preview.right, imageScaleX, stereoWindowZPercent)
                            is ClickAlign.Preview.Anaglyph -> ClickAlignAnaglyphPreview(preview.bitmap)
                        }
                    } else if (clickAlignMode && mode3D) {
                        ClickAlignComparisonLayout(bitmap, imageScaleX, zoom, zoomPan)
                    } else if (fullscreenScrollPhoto != null && fullscreenScrollDurationMs != null && !manualAlignMode && !cropMode) {
                        FullscreenScrollStereoImage(bitmap, fullscreenScrollPhoto, fullscreenScrollDurationMs, if (mode3D) 0.5f else 1f,
                            scrollSpeedLimitPercent, onFullscreenScrollDurationMs, stereoWindowZPercent.toDouble())
                    } else {
                        // The depth map has the photo's proportions, and so takes its place exactly.
                        StereoImage(depthMap?.bitmap ?: bitmap, imageScaleX, manualAlignOffsetX, manualAlignOffsetY, cropRect.takeIf { cropPreview }, zoom, zoomPan, stereoWindowZPercent)
                    }
                    if (clickAlignMode && !(clickAlignPreviewActive && preview != null)) {
                        ClickAlignPointsOverlay(bitmap, imageScaleX, mode3D, clickAlignLeftPoint, clickAlignRightPoint, zoom, zoomPan)
                    }
                    if (copyPickingPoints) {
                        ClickAlignPointsOverlay(bitmap, imageScaleX, mode3D, copyAlignLeftPoint, copyAlignRightPoint, zoom, zoomPan)
                    }
                    depthMap?.takeIf { it.reliable }?.let { map ->
                        val layout = eyePhotoLayout(bitmap)
                        val minimums = listOfNotNull(map.edges.bottom, map.edges.others)
                        Row(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize().weight(1f).clipToBounds()) {
                                for (minimum in minimums) RedDot(layout.toPixel(minimum.left, rightEye = false), mode3D)
                            }
                            Box(Modifier.fillMaxSize().weight(1f).clipToBounds()) {
                                for (minimum in minimums) RedDot(layout.toPixel(minimum.right, rightEye = true), mode3D)
                            }
                        }
                    }
                    (disparityResult as? DisparityResult.Found)?.let { found ->
                        val layout = eyePhotoLayout(bitmap)
                        Row(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize().weight(1f).clipToBounds()) { PinkCrosshair(layout.toPixel(found.left, rightEye = false), mode3D) }
                            Box(Modifier.fillMaxSize().weight(1f).clipToBounds()) { PinkCrosshair(layout.toPixel(found.right, rightEye = true), mode3D) }
                        }
                    }
                    playlistComment?.let { PlaylistCommentOverlay(it) }
                }
                imageBitmap?.let { bitmap ->
                    if (cropMode && !cropPreview) {
                        (cropDragRectPx ?: cropRect?.toPx(cropPhotoBounds(bitmap)))?.let { CropDrawOverlay(it, mode3D) }
                    }
                    SpotIssueRectsOverlayIfAny(
                        bitmap, imageScaleX, halfWidthPx, boxHeightPx,
                        spotIssueRects, spotIssueDragStartPx, spotIssueDragCurrentPx,
                    )
                }
                RawEditedLabelOverlay(file, mode3D)
                depthMap?.let { map ->
                    imageBitmap?.let { bitmap ->
                        val layout = eyePhotoLayout(bitmap)
                        HoveredDisparityLabel(mode3D) {
                            depthMapCursor.value
                                ?.let { layout.toFraction(leftCursorDot(it, halfWidthPx, if (mode3D) stereoWindowZPercent / 100 else 0f), rightEye = false) }
                                ?.let { map.disparityPercentAt(it) }
                                ?.let(::seenDisparity)
                        }
                    }
                }
                if (showSettingsMenu) SettingsMenuOverlay(
                    keepBestOfEachOnly,
                    favoritesOnly,
                    excludeStereoIssues,
                    halveLeftRightImages,
                    mode3D,
                    onKeepBestOfEachOnlyChosen,
                    onFavoritesOnlyChosen,
                    onExcludeStereoIssuesChosen,
                    onHalveLeftRightImagesChosen,
                    onMode3DChosen,
                    onExitFullscreen,
                    onNextImage,
                    onPreviousImage,
                    onToggleInfoPanel,
                    onOpenShare = { showShareDialog = true },
                    onOpenSettings = { showSettingsDialog = true },
                    initialExpanded = initialMenuExpanded,
                    showPhotoFilters = showPhotoFilters,
                    showInfoPanelItem = showInfoPanelItem,
                    onToggleDepthMap = onToggleDepthMap,
                )
                if (showInfoPanel) {
                    InfoPanel(
                        file,
                        mode3D = mode3D,
                        contentFullWidth = contentFullWidth,
                        onDialogOpenChanged = { infoPanelDialogOpen = it },
                        onExifUpdated = { exifUpdateToken++ },
                        onExifUpdateFailed = { exifUpdateFailedToken++ },
                        tools = PhotoToolsUiState(
                            hasAlignedPreview = hasAlignedPreview,
                            isAligning = isAligning,
                            manualAlignMode = manualAlignMode,
                            hasManualOffset = manualAlignOffsetX != 0f || manualAlignOffsetY != 0f,
                            cropMode = cropMode,
                            hasCropRect = cropRect != null,
                            spotIssuesMode = spotIssuesMode,
                            hasSpotIssueRects = spotIssueRects.isNotEmpty(),
                            clickAlignMode = clickAlignMode,
                            hasClickAlignPoints = clickAlignLeftPoint != null && clickAlignRightPoint != null,
                            copyFromImageMode = copyMode,
                            hasCopyPainting = hasCopyPainting,
                            photoUnreadable = photoUnreadable,
                            videoAlignProgress = videoAlignProgress,
                            videoAlignOptions = videoAlignOptions,
                        ),
                        actions = photoToolActions,
                        showEditTools = showEditTools,
                        deletePromptShown = deletePromptShown,
                    )
                }
                // After the menu and info panel: its presses win over theirs (see Stereo3DCursorHost),
                // so it must be drawn on top. For the same reason, never shown along with a dialog.
                // Also kept up while picking the points of a new alignment, for its Undo button: it goes
                // back to the last confirmed painting.
                if ((copyPainting || (copyPickingPoints && hasCopyPainting)) && imageBitmap != null && !anyDialogShown) {
                    val bitmap = imageBitmap
                    CopyBrushPicker(copyBrush, photoToolActions.onCopyBrushChosen, copyBrushPickerPosition, mode3D,
                        brushRadius = copyBrushRadius,
                        minBrushRadius = minCopyBrushRadius(bitmap.height),
                        onBrushRadiusChosen = { radius -> photoToolActions.onCopyBrushRadiusChosen(radius, bitmap.height) },
                        // Diameter in the photo's pixels: the radius is a fraction of the eye-half's height (see CopyFromImageMask.stamp).
                        brushSizePx = (copyBrushRadius * 2 * bitmap.height).roundToInt(),
                        zoom = zoom,
                        maxZoom = MaxZoom,
                        // Same as Ctrl+wheel, anchored on the center of the view rather than on the cursor.
                        onZoomChosen = { chosen ->
                            if (zoomAllowed) {
                                val newZoom = chosen.coerceIn(1f, MaxZoom)
                                if (zoom == 1f && newZoom > 1f) Analytics.logEvent("photo_zoom")
                                zoomPan = zoomedPan(zoomPan, zoom, newZoom, Offset(zoomBoxWidthPx / 2f, boxHeightPx / 2f), zoomBoxWidthPx, boxHeightPx)
                                zoom = newZoom
                            }
                        },
                        direction = copyDirection,
                        onSwitchDirection = if (isAligning) null else photoToolActions.onSwitchCopyDirection,
                        onUndo = if (hasCopyPainting && !isAligning) photoToolActions.onUndoCopy else null,
                        onNewAlignment = if (copyPainting && !isAligning) photoToolActions.onNewCopyAlignment else null,
                        is3DOn = !copy3DOff,
                        // Picking points is always done on the flat layout, with no 3D to turn off.
                        onToggle3D = if (!showCopy3DButton || !copyPainting) null else ({
                            // Each eye's photo gets a box half as wide with 3D off: keep what's at the
                            // center of the zoomed view there. The crop changes too (see copyAlignedFor):
                            // the point goes through the target eye's pixels from one to the other.
                            if (zoom > 1f) {
                                val (oldOrigin, oldCrop) = copyEyeCrop(bitmap, aligned = copyAligned, copyAlignLeftPoint, copyAlignRightPoint,
                                    isLeftEye = !copyDirection.targetIsRight)
                                val (newOrigin, newCrop) = copyEyeCrop(bitmap, aligned = copyAlignedFor(comparison = !copy3DOff),
                                    copyAlignLeftPoint, copyAlignRightPoint, isLeftEye = !copyDirection.targetIsRight)
                                val (oldOffset, oldSize) = fitCrop(oldCrop, zoomBoxWidthPx, boxHeightPx, imageScaleX)
                                val newBoxWidthPx = if (copy3DOff) halfWidthPx else halfWidthPx / 2f
                                val (newOffset, newSize) = fitCrop(newCrop, newBoxWidthPx, boxHeightPx, imageScaleX)
                                val at = zoomToBox(Offset(zoomBoxWidthPx / 2f, boxHeightPx / 2f), zoom, zoomPan)
                                val eyeX = oldOrigin.x + (at.x - oldOffset.x) / oldSize.width * oldCrop.width
                                val eyeY = oldOrigin.y + (at.y - oldOffset.y) / oldSize.height * oldCrop.height
                                val movedAt = Offset(
                                    newOffset.x + (eyeX - newOrigin.x) / newCrop.width * newSize.width,
                                    newOffset.y + (eyeY - newOrigin.y) / newCrop.height * newSize.height,
                                )
                                zoomPan = clampedPan(Offset(newBoxWidthPx / 2f, boxHeightPx / 2f) - movedAt * zoom, zoom, newBoxWidthPx, boxHeightPx)
                            }
                            photoToolActions.onCopy3DOffChosen(!copy3DOff)
                        }),
                    )
                }
                // Drawn on top for the same reason as the brush picker above.
                if (cropMode && imageBitmap != null && !anyDialogShown) {
                    val bitmap = imageBitmap
                    // imageScaleX without the 3D display's squeeze: only the stretch of half-width content.
                    val contentStretchX = if (mode3D) imageScaleX / Mode3DScaleX else imageScaleX
                    val eyeAspect = bitmap.width / 2 * contentStretchX / bitmap.height
                    // "Full-width images" switched while cropping: the photo's proportions change, so the crop area is refitted to its ratio.
                    LaunchedEffect(eyeAspect) { photoToolActions.onCropRatioChosen(cropRatio, eyeAspect) }
                    CropRatioPicker(
                        selected = cropRatio,
                        onChosen = { photoToolActions.onCropRatioChosen(it, eyeAspect) },
                        position = cropRatioPickerPosition,
                        mode3D = mode3D,
                        isPreviewing = cropPreview,
                        onTogglePreview = if (cropRect != null && !isAligning) photoToolActions.onToggleCropPreview else null,
                    )
                }
                DecodeFailedToast(visible = decodeFailed && imageBitmap == null)
                CloudPhotoToast(if (imageBitmap == null) cloudState else CloudPhotoState.NONE)
                ExifUpdatedToast(exifUpdateToken)
                ExifUpdateFailedToast(exifUpdateFailedToken)
                AlignResultToast(alignToast)
                SaveResultToast(saveToast)
                ShareResultToast(shareToast)
                VideoAlignResultToast(videoAlignToast)
                NotLikely3DToast(notLikely3DToken)
                DisparityToast(disparityResult)
                DepthMapComputingToast(visible = depthMapShown && imageBitmap != null && depthMap == null && depthMapFailure == null)
                DepthMapFailedToast(depthMapFailure)
                DepthMapEdgesToast(depthMapEdges, ::seenDisparity)
                ClickAlignPreviewHintToast(visible = clickAlignMode && clickAlignPreviewActive && clickAlignPreview == null)
                CopyFromImageGuideToast(
                    when {
                        copyPickingPoints -> CopyFromImageGuide.PICK_POINTS
                        copyPainting && copyDirection.targetIsRight -> CopyFromImageGuide.PAINT_LEFT_TO_RIGHT
                        copyPainting -> CopyFromImageGuide.PAINT_RIGHT_TO_LEFT
                        else -> null
                    }
                )
                // Rendered here rather than after Stereo3DCursorHost's closing brace (as an
                // ImageScreen-level sibling) so they stay descendants of its pointerInput Box and
                // LocalCursorHitRegistry CompositionLocalProvider - same reasoning as InfoPanel's
                // own dialogs (its showWarningCommentDialog/showWarningEraseDialog/...), which
                // is why the cursor dot stays visible and cursor3DClickTarget works over THOSE but
                // not over a dialog declared outside this Box under "3D mode" (a sibling
                // dialog escapes both).
                if (pendingNavigation != null) {
                    UnsavedAlignedChangesDialog(
                        mode3D = mode3D,
                        onSave = onConfirmSaveAlignedAndNavigate,
                        onDiscard = onDiscardAlignedPreviewAndNavigate,
                        onCancel = onCancelPendingNavigation,
                    )
                }
                if (copyExitDialogShown) {
                    CopyExitDialog(
                        mode3D = mode3D,
                        onSave = photoToolActions.onSaveCopyFromImage,
                        onIgnore = photoToolActions.onCancelCopyFromImage,
                        onDismiss = photoToolActions.onCopyExitDismissed,
                    )
                }
                if (copyRealignPrompt && !copyDisplayOnly) {
                    CopyRealignDialog(
                        mode3D = mode3D,
                        onConfirm = { photoToolActions.onNewCopyAlignmentConfirmed(true) },
                        onDiscard = { photoToolActions.onNewCopyAlignmentConfirmed(false) },
                        onCancel = photoToolActions.onNewCopyAlignmentDismissed,
                    )
                }
                if (deletePromptShown) {
                    DeletePhotoDialog(file, mode3D, photoToolActions, onDismiss = onDeletePromptDismissed)
                }
                if (showShareDialog) {
                    ShareTypeDialog(
                        mode3D = mode3D,
                        initialType = lastShareType,
                        initialDestination = lastShareDestination,
                        onConfirm = { type, destination ->
                            showShareDialog = false
                            onShareChosen(type, destination)
                        },
                        onDismiss = { showShareDialog = false },
                    )
                }
                if (showSettingsDialog) {
                    SettingsDialog(
                        mode3D = mode3D,
                        manualAlignStepPercent = manualAlignStepPercent,
                        onManualAlignStepPercentChosen = onManualAlignStepPercentChosen,
                        autoAlignMenu = autoAlignMenu,
                        onDismiss = { showSettingsDialog = false },
                    )
                }
            }
        }
    }
}

/**
 * Lets the user pick which single-image derivative of the current stereo photo to produce, and
 * whether it's attached to an outgoing email or copied to the Downloads folder (see Share.kt) -
 * goes through AdaptiveAlertDialog like every other confirmation dialog in this app (e.g.
 * InfoPanel's delete-choice dialog), so it's a plain, non-stereo-duplicated AlertDialog normally,
 * or an in-scene duplicated/shrunk one under "3D mode" (see Mode3D.kt). Unlike a
 * plain confirmation dialog this needs two independent choices before it can act, so - unlike the
 * old one-tap-per-TextButton version - both are radio-button groups and [onConfirm] only fires
 * once on the OK button. [initialType]/[initialDestination] seed the radio selection with
 * AppViewModel's lastShareType/lastShareDestination (the previous OK'd choice, persisted across
 * restarts - see Share*Preference in AppViewModel.kt) rather than a fixed default, so re-opening
 * this dialog doesn't force re-picking both options every time.
 */
@Composable
internal fun ShareTypeDialog(
    mode3D: Boolean,
    initialType: Share.ShareType,
    initialDestination: Share.Destination,
    onConfirm: (Share.ShareType, Share.Destination) -> Unit,
    onDismiss: () -> Unit,
) {
    var type by remember { mutableStateOf(initialType) }
    var destination by remember { mutableStateOf(initialDestination) }
    AdaptiveAlertDialog(
        mode3D = mode3D,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.share_dialog_title)) },
        text = {
            Column {
                Text(stringResource(Res.string.share_section_image_type), fontWeight = FontWeight.Bold)
                SettingsRadioRow(stringResource(Res.string.share_option_left), type == Share.ShareType.LEFT) { type = Share.ShareType.LEFT }
                SettingsRadioRow(stringResource(Res.string.share_option_right), type == Share.ShareType.RIGHT) { type = Share.ShareType.RIGHT }
                SettingsRadioRow(stringResource(Res.string.share_option_sbs), type == Share.ShareType.SBS) { type = Share.ShareType.SBS }
                SettingsRadioRow(stringResource(Res.string.share_option_anaglyph), type == Share.ShareType.ANAGLYPH) { type = Share.ShareType.ANAGLYPH }
                Spacer(Modifier.height(12.dp))
                Text(stringResource(Res.string.share_section_action), fontWeight = FontWeight.Bold)
                SettingsRadioRow(stringResource(Res.string.share_destination_email), destination == Share.Destination.EMAIL) { destination = Share.Destination.EMAIL }
                SettingsRadioRow(stringResource(Res.string.share_destination_downloads), destination == Share.Destination.DOWNLOADS_FOLDER) { destination = Share.Destination.DOWNLOADS_FOLDER }
            }
        },
        confirmButton = {
            val onOk = { onConfirm(type, destination) }
            TextButton(onClick = onOk, modifier = Modifier.cursor3DClickTarget(onOk)) { Text(stringResource(Res.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.cursor3DClickTarget(onDismiss)) { Text(stringResource(Res.string.cancel)) } },
    )
}

/** The text fields of [SettingsDialog]. */
private enum class SettingsField { MANUAL_ALIGN_STEP, CUSTOM_INFINITY, CUSTOM_WINDOW }

/**
 * Opened from the settings menu's "Settings" row (see SettingsMenuHalf) - holds every app-wide
 * setting that isn't a plain on/off toggle simple enough for its own menu row (today just
 * manualAlignStepPercent; future settings belong here too). Same AdaptiveAlertDialog + staged-
 * text-field-applied-on-confirm treatment as [InfoPanel]'s LegendTextDialog/StereoIssueCommentDialog
 * (edits live in [fieldValue] until "OK", not applied keystroke-by-keystroke - avoids the parsed/
 * reformatted value fighting the user mid-typing).
 */
@Composable
internal fun SettingsDialog(
    mode3D: Boolean,
    manualAlignStepPercent: Float,
    onManualAlignStepPercentChosen: (Float) -> Unit,
    autoAlignMenu: AutoAlignOptionsMenu? = null,
    onDismiss: () -> Unit,
) {
    var fieldValue by remember { mutableStateOf(TextFieldValue("%.1f".format(manualAlignStepPercent))) }
    // Applied on OK like the step field, so Cancel really cancels.
    var autoAlignOptions by remember { mutableStateOf(autoAlignMenu?.options) }
    var customInfinityText by remember { mutableStateOf(TextFieldValue(autoAlignMenu?.options?.customInfinityText.orEmpty())) }
    var customWindowText by remember { mutableStateOf(TextFieldValue(autoAlignMenu?.options?.customWindowText.orEmpty())) }
    // Which field has the keyboard in 3D, where a click doesn't give the focus.
    var focusedField by remember { mutableStateOf(SettingsField.MANUAL_ALIGN_STEP) }
    // See StereoIssueCommentDialog's matching comment.
    var caretVisible by remember { mutableStateOf(true) }
    LaunchedEffect(mode3D) {
        if (!mode3D) return@LaunchedEffect
        while (true) {
            delay(500)
            caretVisible = !caretVisible
        }
    }
    val canConfirm = autoAlignOptions?.accepts(customInfinityText.text, customWindowText.text) != false
    val onConfirm = onConfirm@{
        if (!canConfirm) return@onConfirm // the 3D cursor also clicks on a disabled button
        fieldValue.text.replace(',', '.').toFloatOrNull()?.let { trackMenuItem("manual_align_step_confirm"); onManualAlignStepPercentChosen(it) }
        val chosenOptions = autoAlignOptions
        if (autoAlignMenu != null && chosenOptions != null && chosenOptions != autoAlignMenu.options) {
            trackMenuItem("align_window_mode")
            autoAlignMenu.onChosen(chosenOptions)
        }
        onDismiss()
    }
    AdaptiveAlertDialog(
        mode3D = mode3D,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.image_settings_settings_label)) },
        text = {
            // Not in 3D: each half would scroll on its own, and the wheel doesn't reach it.
            Column(if (mode3D) Modifier else Modifier.verticalScroll(rememberScrollState())) {
                ManualAlignStepSettingRow(fieldValue, mode3D, caretVisible, focused = focusedField == SettingsField.MANUAL_ALIGN_STEP, onValueChange = { fieldValue = it }, onClick = { focusedField = SettingsField.MANUAL_ALIGN_STEP })
                autoAlignOptions?.let { options ->
                    Spacer(Modifier.height(16.dp))
                    // Same choices as the Welcome settings' tile.
                    SettingsDialogTile(stringResource(Res.string.menu_spm_window_title), mode3D) {
                        AutoAlignOptionsPanel(
                            options,
                            onOptionsChange = {
                                autoAlignOptions = it
                                if (mode3D) focusedField = fieldToFocus(options, it, focusedField)
                            },
                            customText = customInfinityText,
                            onCustomTextChange = { customInfinityText = it },
                            customWindowText = customWindowText,
                            onCustomWindowTextChange = { customWindowText = it },
                            customField = if (!mode3D) null else { onTextChange, onSelect ->
                                StereoPercentField(
                                    customInfinityText, onTextChange, caretVisible,
                                    focused = focusedField == SettingsField.CUSTOM_INFINITY,
                                    isError = AutoAlignOptions.parseCustomInfinity(customInfinityText.text) == null,
                                    onClick = { onSelect(); focusedField = SettingsField.CUSTOM_INFINITY },
                                )
                            },
                            customWindowField = if (!mode3D) null else { onTextChange, onSelect ->
                                StereoPercentField(
                                    customWindowText, onTextChange, caretVisible,
                                    focused = focusedField == SettingsField.CUSTOM_WINDOW,
                                    isError = AutoAlignOptions.parseCustomWindow(customWindowText.text) == null,
                                    onClick = { onSelect(); focusedField = SettingsField.CUSTOM_WINDOW },
                                )
                            },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, enabled = canConfirm, modifier = Modifier.cursor3DClickTarget(onConfirm)) { Text(stringResource(Res.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.cursor3DClickTarget(onDismiss)) { Text(stringResource(Res.string.cancel)) } },
    )
}

/** The field of [SettingsDialog] to focus once the options went from [old] to [new]: the one of the custom value just chosen or typed. */
private fun fieldToFocus(old: AutoAlignOptions, new: AutoAlignOptions, focused: SettingsField): SettingsField {
    // e.g. while the typed text isn't a valid number
    if (new == old && focused != SettingsField.MANUAL_ALIGN_STEP) return focused
    val usesInfinity = new.eyeDisparity == EyeDisparityMode.INFINITY && new.infinity == InfinityDisparity.CUSTOM
    val usesWindow = new.window == StereoWindowMode.CUSTOM
    val windowChanged = new.window != old.window || new.customWindowPercent != old.customWindowPercent
    return when {
        usesWindow && (windowChanged || !usesInfinity) -> SettingsField.CUSTOM_WINDOW
        usesInfinity -> SettingsField.CUSTOM_INFINITY
        else -> SettingsField.MANUAL_ALIGN_STEP
    }
}

/** Input box of a custom percentage of the auto-align options in the 3D [SettingsDialog]. */
@Composable
private fun StereoPercentField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    caretVisible: Boolean,
    focused: Boolean,
    isError: Boolean,
    onClick: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(focused) { if (focused) focusRequester.requestFocus() }
    StereoBlinkingCaretTextField(
        value = value,
        onValueChange = onValueChange,
        caretVisible = caretVisible && focused,
        modifier = Modifier.width(76.dp).focusRequester(focusRequester),
        textStyle = LocalTextStyle.current.copy(color = if (isError) Color.Red else Color.Black, fontSize = SettingsMenuShrunkFontSize),
        onClick = onClick,
    )
}

/**
 * A titled, rounded group of rows in [SettingsDialog]. Its title, border and tint all derive from the
 * dialog's own content color (LocalContentColor) rather than a fixed theme color, so it stays legible
 * both in the dark 3D popup (Stereo3DAlertDialog) and in the remote control's light 2D one.
 */
@Composable
private fun SettingsDialogTile(title: String, mode3D: Boolean, content: @Composable () -> Unit) {
    val contentColor = LocalContentColor.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, contentColor.copy(alpha = 0.35f), shape)
            .background(contentColor.copy(alpha = 0.08f))
            .padding(12.dp),
    ) {
        Text(title, color = contentColor, fontWeight = if (mode3D) FontWeight.Bold else FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        content()
    }
}

/** One row of [SettingsDialog]: AppViewModel.manualAlignStepPercent, edited as free text rather
 *  than nudged by fixed increments - same dual plain-TextField/[StereoBlinkingCaretTextField]
 *  treatment (and same auto-focus-without-a-click rationale) as StereoIssueCommentDialog's text
 *  field. */
@Composable
private fun ManualAlignStepSettingRow(fieldValue: TextFieldValue, mode3D: Boolean, caretVisible: Boolean, focused: Boolean, onValueChange: (TextFieldValue) -> Unit, onClick: () -> Unit) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(focused) { if (focused) focusRequester.requestFocus() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.image_settings_manual_align_step_label))
        Spacer(Modifier.width(12.dp))
        if (mode3D) {
            StereoBlinkingCaretTextField(
                value = fieldValue,
                onValueChange = onValueChange,
                caretVisible = caretVisible && focused,
                modifier = Modifier.width(64.dp).focusRequester(focusRequester),
                textStyle = LocalTextStyle.current.copy(color = Color.Black, fontSize = SettingsMenuShrunkFontSize),
                onClick = onClick,
            )
        } else {
            CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(color = Color.Black)) {
                TextField(
                    value = fieldValue,
                    onValueChange = onValueChange,
                    modifier = Modifier.width(90.dp).focusRequester(focusRequester),
                    colors = TextFieldDefaults.colors(focusedTextColor = Color.Black, unfocusedTextColor = Color.Black),
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        Text("%", style = TextStyle(fontSize = if (mode3D) SettingsMenuShrunkFontSize else TextUnit.Unspecified, fontWeight = if (mode3D) FontWeight.Bold else null))
    }
}

/**
 * Asks before Next/Previous (see AppViewModel.pendingNavigation) discards an unsaved auto-align/
 * correct-zoom preview - the preview only lives in memory (PhotoToolsState.alignedPreview) until
 * Save is pressed, so navigating away without asking would silently lose it. Same
 * AdaptiveAlertDialog treatment as [ShareTypeDialog].
 */
@Composable
private fun UnsavedAlignedChangesDialog(mode3D: Boolean, onSave: () -> Unit, onDiscard: () -> Unit, onCancel: () -> Unit) {
    AdaptiveAlertDialog(
        mode3D = mode3D,
        onDismissRequest = onCancel,
        title = { Text(stringResource(Res.string.unsaved_align_changes_dialog_title)) },
        text = { Text(stringResource(Res.string.unsaved_align_changes_dialog_message)) },
        confirmButton = { TextButton(onClick = onSave, modifier = Modifier.cursor3DClickTarget(onSave)) { Text(stringResource(Res.string.align_save_button)) } },
        dismissButton = {
            Row {
                TextButton(onClick = onDiscard, modifier = Modifier.cursor3DClickTarget(onDiscard)) { Text(stringResource(Res.string.discard_button)) }
                TextButton(onClick = onCancel, modifier = Modifier.cursor3DClickTarget(onCancel)) { Text(stringResource(Res.string.cancel)) }
            }
        },
    )
}

/** Asked when leaving "Copy from image" with Escape/Backspace while something is painted. The same key again ([onDismiss]) resumes painting. */
@Composable
private fun CopyExitDialog(mode3D: Boolean, onSave: () -> Unit, onIgnore: () -> Unit, onDismiss: () -> Unit) {
    AdaptiveAlertDialog(
        mode3D = mode3D,
        onDismissRequest = onDismiss,
        dismissOnBackspace = true,
        title = { Text(stringResource(Res.string.unsaved_align_changes_dialog_title)) },
        text = { Text(stringResource(Res.string.copy_from_image_exit_dialog_message)) },
        confirmButton = { TextButton(onClick = onSave, modifier = Modifier.cursor3DClickTarget(onSave)) { Text(stringResource(Res.string.align_save_button)) } },
        dismissButton = { TextButton(onClick = onIgnore, modifier = Modifier.cursor3DClickTarget(onIgnore)) { Text(stringResource(Res.string.copy_from_image_exit_ignore_button)) } },
    )
}

/**
 * Asked before making a new "Copy from image" alignment when something was painted with the current
 * one: confirm it (saves a restore point, see PhotoToolsState.copyLayers), discard it, or keep painting.
 */
@Composable
private fun CopyRealignDialog(mode3D: Boolean, onConfirm: () -> Unit, onDiscard: () -> Unit, onCancel: () -> Unit) {
    AdaptiveAlertDialog(
        mode3D = mode3D,
        onDismissRequest = onCancel,
        dismissOnBackspace = true,
        title = { Text(stringResource(Res.string.copy_from_image_realign_dialog_title)) },
        text = { Text(stringResource(Res.string.copy_from_image_realign_dialog_message)) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.cursor3DClickTarget(onConfirm)) {
                Text(stringResource(Res.string.copy_from_image_realign_confirm_button))
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDiscard, modifier = Modifier.cursor3DClickTarget(onDiscard)) { Text(stringResource(Res.string.discard_button)) }
                TextButton(onClick = onCancel, modifier = Modifier.cursor3DClickTarget(onCancel)) { Text(stringResource(Res.string.cancel)) }
            }
        },
    )
}

/**
 * The crop area while it's being drawn or adjusted (see Exif3dInfoPanel's Crop button and
 * ImageScreen's cropRectAfterDrag): everything outside [rectPx] is darkened and the rectangle itself
 * gets a white outline with round handles, duplicated per half and offset by
 * [CropOverlayShiftPercent] like every other overlay - [rectPx] is already in left-half-local
 * screen px (see Stereo3DCursorHost), so both halves draw the identical rectangle, just shifted
 * apart for the 3D read.
 */
@Composable
private fun CropDrawOverlay(rectPx: Rect, mode3D: Boolean) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val halfWidth = maxWidth / 2
        val shift = halfWidth * CropOverlayShiftPercent
        Row(Modifier.fillMaxSize()) {
            // Clipped: the handles of an area reaching the edge of a half would spill over into the other eye.
            Box(Modifier.fillMaxSize().weight(1f).clipToBounds()) { CropDrawOverlayHalf(rectPx, mode3D, offsetX = -shift / 2) }
            Box(Modifier.fillMaxSize().weight(1f).clipToBounds()) { CropDrawOverlayHalf(rectPx, mode3D, offsetX = shift / 2) }
        }
    }
}

@Composable
private fun CropDrawOverlayHalf(rectPx: Rect, mode3D: Boolean, offsetX: Dp) {
    Canvas(Modifier.fillMaxSize().offset(x = offsetX)) {
        val maskColor = Color.Black.copy(alpha = 0.7f)
        if (rectPx.top > 0f) {
            drawRect(maskColor, topLeft = Offset(0f, 0f), size = Size(size.width, rectPx.top))
        }
        if (rectPx.bottom < size.height) {
            drawRect(maskColor, topLeft = Offset(0f, rectPx.bottom), size = Size(size.width, size.height - rectPx.bottom))
        }
        if (rectPx.left > 0f) {
            drawRect(maskColor, topLeft = Offset(0f, rectPx.top), size = Size(rectPx.left, rectPx.height))
        }
        if (rectPx.right < size.width) {
            drawRect(maskColor, topLeft = Offset(rectPx.right, rectPx.top), size = Size(size.width - rectPx.right, rectPx.height))
        }
        drawRect(Color.White, topLeft = rectPx.topLeft, size = rectPx.size, style = Stroke(width = 2.dp.toPx()))
        // Half as wide under "3D mode", so that they look round once stretched by the 3D display.
        val scaleX = if (mode3D) Mode3DScaleX else 1f
        fun drawHandleDisc(center: Offset, radius: Float, color: Color) =
            drawOval(color, Offset(center.x - radius * scaleX, center.y - radius), Size(radius * 2 * scaleX, radius * 2))
        val handles = with(rectPx) {
            listOf(topLeft, topCenter, topRight, centerLeft, centerRight, bottomLeft, bottomCenter, bottomRight)
        }
        handles.forEach { center ->
            drawHandleDisc(center, CropHandleRadius.toPx(), Color.White)
            drawHandleDisc(center, CropHandleRadius.toPx() - 2.dp.toPx(), SpotIssuePinkColor)
        }
    }
}

/** This crop rectangle in screen px, [photo] being where the whole eye photo is drawn. Inverse of [toCropFraction]. */
private fun CropRectFraction.toPx(photo: Rect) = Rect(
    Offset(photo.left + x * photo.width, photo.top + y * photo.height),
    Size(width * photo.width, height * photo.height),
)

private fun Rect.toCropFraction(photo: Rect) = CropRectFraction(
    (left - photo.left) / photo.width, (top - photo.top) / photo.height, width / photo.width, height / photo.height,
)

/**
 * Converts a raw drag (left-half-local screen px, same space Stereo3DCursorHost's cursor uses)
 * into a fraction (0..1) of one eye-half's width/height, for "Spot stereo issues"'
 * onSpotIssueRectAdded (see Stereo3DCursorHost's onRectDragEnd).
 * Returns null if the drag was too small ([MinRectDragPx], an accidental click rather than a
 * deliberate rectangle) or the image hasn't been measured yet.
 */
private fun computeDragFraction(
    bitmap: ImageBitmap,
    scaleX: Float,
    halfWidthPx: Float,
    boxHeightPx: Float,
    start: Offset,
    end: Offset,
): FloatArray? {
    val left = minOf(start.x, end.x)
    val top = minOf(start.y, end.y)
    val right = maxOf(start.x, end.x)
    val bottom = maxOf(start.y, end.y)
    if (right - left < MinRectDragPx || bottom - top < MinRectDragPx) return null
    val halfWidthSrc = bitmap.width / 2
    val effectiveWidthPx = halfWidthSrc * scaleX
    val scale = minOf(halfWidthPx / effectiveWidthPx, boxHeightPx / bitmap.height)
    val dstWidth = effectiveWidthPx * scale
    val dstHeight = bitmap.height * scale
    if (dstWidth <= 0f || dstHeight <= 0f) return null
    val dstOffsetX = (halfWidthPx - dstWidth) / 2f
    val dstOffsetY = (boxHeightPx - dstHeight) / 2f
    val fx = ((left - dstOffsetX) / dstWidth).coerceIn(0f, 1f)
    val fy = ((top - dstOffsetY) / dstHeight).coerceIn(0f, 1f)
    val fRight = ((right - dstOffsetX) / dstWidth).coerceIn(0f, 1f)
    val fBottom = ((bottom - dstOffsetY) / dstHeight).coerceIn(0f, 1f)
    val fw = (fRight - fx).coerceAtLeast(0.01f)
    val fh = (fBottom - fy).coerceAtLeast(0.01f)
    return floatArrayOf(fx, fy, fw, fh)
}

/** Inverse of [computeDragFraction]'s scale/offset math: converts one already-drawn [IssueRectFraction]
 *  back into left-half-local screen px, so it can be redrawn as an overlay alongside the live drag. */
private fun issueRectToPx(rect: IssueRectFraction, bitmap: ImageBitmap, scaleX: Float, halfWidthPx: Float, boxHeightPx: Float): Rect {
    val halfWidthSrc = bitmap.width / 2
    val effectiveWidthPx = halfWidthSrc * scaleX
    val scale = minOf(halfWidthPx / effectiveWidthPx, boxHeightPx / bitmap.height)
    val dstWidth = effectiveWidthPx * scale
    val dstHeight = bitmap.height * scale
    val dstOffsetX = (halfWidthPx - dstWidth) / 2f
    val dstOffsetY = (boxHeightPx - dstHeight) / 2f
    val left = dstOffsetX + rect.x * dstWidth
    val top = dstOffsetY + rect.y * dstHeight
    return Rect(left, top, left + rect.width * dstWidth, top + rect.height * dstHeight)
}

/**
 * Single-point counterpart to [computeDragFraction]/[issueRectToPx]'s scale/offset math, generalized
 * to an arbitrary box/source size (not just "one eye-half's own box") so ClickAlign's two layouts -
 * the default full [halfWidthPx]-wide box and the comparison layout's quarter-window sub-boxes (see
 * [ClickAlignComparisonLayout]) - can both convert a single click/point through the same math a
 * dragged rectangle already uses. [scaleX] applies the same horizontal scale [StereoHalfImage]
 * does, so a point placed in the comparison layout survives round-tripping if the display mode
 * toggles - though in practice this tool is only shown in one mode at a time (see PhotoToolsState).
 */
private fun pixelToImageFraction(
    pos: Offset,
    boxWidthPx: Float,
    boxHeightPx: Float,
    srcWidth: Int,
    srcHeight: Int,
    scaleX: Float,
): PointFraction {
    val effectiveWidthPx = srcWidth * scaleX
    val scale = minOf(boxWidthPx / effectiveWidthPx, boxHeightPx / srcHeight)
    val dstWidth = effectiveWidthPx * scale
    val dstHeight = srcHeight * scale
    if (dstWidth <= 0f || dstHeight <= 0f) return PointFraction(0.5f, 0.5f)
    val dstOffsetX = (boxWidthPx - dstWidth) / 2f
    val dstOffsetY = (boxHeightPx - dstHeight) / 2f
    val fx = ((pos.x - dstOffsetX) / dstWidth).coerceIn(0f, 1f)
    val fy = ((pos.y - dstOffsetY) / dstHeight).coerceIn(0f, 1f)
    return PointFraction(fx, fy)
}

/** Inverse of [pixelToImageFraction] - converts an already-recorded [PointFraction] back into a
 *  box-local screen position, so [ClickAlignPointsOverlay] can draw a crosshair at it. */
private fun imageFractionToPixel(
    point: PointFraction,
    boxWidthPx: Float,
    boxHeightPx: Float,
    srcWidth: Int,
    srcHeight: Int,
    scaleX: Float,
): Offset {
    val effectiveWidthPx = srcWidth * scaleX
    val scale = minOf(boxWidthPx / effectiveWidthPx, boxHeightPx / srcHeight)
    val dstWidth = effectiveWidthPx * scale
    val dstHeight = srcHeight * scale
    val dstOffsetX = (boxWidthPx - dstWidth) / 2f
    val dstOffsetY = (boxHeightPx - dstHeight) / 2f
    return Offset(dstOffsetX + point.x * dstWidth, dstOffsetY + point.y * dstHeight)
}

/**
 * Renders every already-drawn "Spot stereo issues" rectangle plus the one currently being dragged
 * (if any), all in pink - see [SpotIssuePinkColor] (matches the color SpotStereoIssues.kt bakes
 * into the saved photo) and [SpotIssueOverlayShiftPercent]. No-op while nothing to show, same
 * "don't compose an empty overlay" treatment as RawEditedLabelOverlay.
 */
@Composable
private fun SpotIssueRectsOverlayIfAny(
    bitmap: ImageBitmap,
    scaleX: Float,
    halfWidthPx: Float,
    boxHeightPx: Float,
    rects: List<IssueRectFraction>,
    liveDragStartPx: Offset?,
    liveDragCurrentPx: Offset?,
) {
    val screenRects = rects.map { issueRectToPx(it, bitmap, scaleX, halfWidthPx, boxHeightPx) }
    val liveRect = if (liveDragStartPx != null && liveDragCurrentPx != null) {
        Rect(
            left = minOf(liveDragStartPx.x, liveDragCurrentPx.x),
            top = minOf(liveDragStartPx.y, liveDragCurrentPx.y),
            right = maxOf(liveDragStartPx.x, liveDragCurrentPx.x),
            bottom = maxOf(liveDragStartPx.y, liveDragCurrentPx.y),
        )
    } else null
    val allRects = if (liveRect != null) screenRects + liveRect else screenRects
    if (allRects.isEmpty()) return
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val halfWidth = maxWidth / 2
        val shift = halfWidth * SpotIssueOverlayShiftPercent
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().weight(1f)) { SpotIssueRectsOverlayHalf(allRects, offsetX = -shift / 2) }
            Box(Modifier.fillMaxSize().weight(1f)) { SpotIssueRectsOverlayHalf(allRects, offsetX = shift / 2) }
        }
    }
}

@Composable
private fun SpotIssueRectsOverlayHalf(rectsPx: List<Rect>, offsetX: Dp) {
    Canvas(Modifier.fillMaxSize().offset(x = offsetX)) {
        rectsPx.forEach { rectPx ->
            drawRect(SpotIssuePinkColor, topLeft = rectPx.topLeft, size = rectPx.size, style = Stroke(width = 3.dp.toPx()))
        }
    }
}

/**
 * Crops the combined L+R photo apart and draws each eye-half fit and centered within its own half
 * of the window, full-bleed - the source file already has each eye at full native resolution side
 * by side (see CLAUDE.md's "full-width SBS" note). Always splitting this way (rather than fitting
 * the combined bitmap as one unit) keeps the L/R split centered on each half's own midpoint: for a
 * source image taller (relative to width) than the window, fitting as one unit would only letterbox
 * the two outer edges, pushing the split off-center from each half's own midpoint.
 *
 * Each half's width is multiplied by [scaleX] before being fit - see [imageScaleX]: 0.5 squeezes
 * a full-width eye for a Half-SBS 3D display (whose hardware unsqueezes each half per eye), 2
 * stretches a half-width eye back to its real proportions on a display that doesn't unsqueeze.
 *
 * [manualAlignOffsetX]/[manualAlignOffsetY] (fractions of the eye-half's width/height, 0 unless
 * manual-align mode is active - see PhotoToolsState.manualAlignOffsetX/Y) nudge the right half
 * only, but rather than leaving a blank gap where the shift no longer overlaps the left half, both
 * halves are cropped live to their common overlapping region - the same math
 * ManualAlign.saveManualAlign applies to the actual file at save time, so this preview is WYSIWYG.
 *
 * [cropRect], passed while the crop tool's preview is on (see PhotoToolsState.cropPreview),
 * further restricts both halves to that same relative fraction - same "only show what would be
 * saved" WYSIWYG treatment, and this is literally what makes "the preview
 * shows only the crop area": no separate cropped bitmap is materialized, this just draws a smaller
 * source rect. Mutually exclusive with [manualAlignOffsetX]/[manualAlignOffsetY] in practice (the
 * crop tool can't be started while manual-align is active - see AppViewModel.startCrop), so when
 * present it simply overrides the dx/dy-derived region instead of composing with it.
 *
 * [zoom]/[zoomPan] (Ctrl+wheel, see ImageScreen) scale and translate each half's box by the very
 * same amount (top-left origin, half-local px), clipped to that half, so both eyes zoom together.
 * Applied on top of the manual-align crop above, so manual align can be judged zoomed in.
 *
 * [stereoWindowZPercent] (Desc3d.stereoWindowZPercent, -10..0) moves the two halves in opposite directions, same convention as the
 * overlays: negative makes the whole photo float in front of the screen. See [StereoHalfImage]'s shiftX.
 * Not multiplied by [zoom]: the overlays, which follow this depth, would end up behind the photo.
 */
@Composable
private fun StereoImage(
    bitmap: ImageBitmap,
    scaleX: Float,
    manualAlignOffsetX: Float = 0f,
    manualAlignOffsetY: Float = 0f,
    cropRect: CropRectFraction? = null,
    zoom: Float = 1f,
    zoomPan: Offset = Offset.Zero,
    stereoWindowZPercent: Float = 0f,
) {
    val shift = stereoWindowZPercent / 100
    val zoomModifier = Modifier.zoomed(zoom, zoomPan)
    val halfWidth = bitmap.width / 2
    val heightPx = bitmap.height
    val rawDx = (manualAlignOffsetX * halfWidth).roundToInt()
    val rawDy = (manualAlignOffsetY * heightPx).roundToInt()
    val dx = rawDx.coerceIn(-(halfWidth - 1).coerceAtLeast(0), (halfWidth - 1).coerceAtLeast(0))
    val dy = rawDy.coerceIn(-(heightPx - 1).coerceAtLeast(0), (heightPx - 1).coerceAtLeast(0))
    val cropWidth = halfWidth - abs(dx)
    val cropHeight = heightPx - abs(dy)
    var leftOffset = IntOffset(maxOf(dx, 0), maxOf(dy, 0))
    var rightOffset = IntOffset(halfWidth + maxOf(-dx, 0), maxOf(-dy, 0))
    var cropSize = IntSize(cropWidth, cropHeight)
    if (cropRect != null) {
        val rx = (cropRect.x * halfWidth).toInt().coerceIn(0, halfWidth - 1)
        val ry = (cropRect.y * heightPx).toInt().coerceIn(0, heightPx - 1)
        val rw = (cropRect.width * halfWidth).toInt().coerceIn(1, halfWidth - rx)
        val rh = (cropRect.height * heightPx).toInt().coerceIn(1, heightPx - ry)
        leftOffset = IntOffset(rx, ry)
        rightOffset = IntOffset(halfWidth + rx, ry)
        cropSize = IntSize(rw, rh)
    }
    Row(modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().weight(1f).then(zoomModifier), contentAlignment = Alignment.Center) {
            StereoHalfImage(bitmap, leftOffset, cropSize, scaleX, shiftX = -shift / 2 / zoom, marginX = abs(shift) / 2)
        }
        Box(Modifier.fillMaxSize().weight(1f).then(zoomModifier), contentAlignment = Alignment.Center) {
            StereoHalfImage(bitmap, rightOffset, cropSize, scaleX, shiftX = shift / 2 / zoom, marginX = abs(shift) / 2)
        }
    }
}

/** One depth map at a time: each takes a lot of memory, and already uses every core. */
private val DepthMapDispatcher = Dispatchers.Default.limitedParallelism(1)

private const val ZoomStep = 1.15f
private const val MaxZoom = 8f

/** Ctrl+wheel zoom (see ImageScreen) of one box: scaled by [zoom] from its top-left, translated by
 *  [pan] (box-local px) and clipped to the box. No-op at 1x. */
private fun Modifier.zoomed(zoom: Float, pan: Offset): Modifier =
    if (zoom == 1f) this else this.clipToBounds().graphicsLayer {
        scaleX = zoom
        scaleY = zoom
        translationX = pan.x
        translationY = pan.y
        transformOrigin = TransformOrigin(0f, 0f)
    }

/** Where a box-local screen position lands in that box's unzoomed content - inverse of [boxToZoom]. */
private fun zoomToBox(pos: Offset, zoom: Float, pan: Offset): Offset = (pos - pan) / zoom

/** Where an unzoomed box-local position is drawn once [Modifier.zoomed] applies - inverse of [zoomToBox]. */
private fun boxToZoom(pos: Offset, zoom: Float, pan: Offset): Offset = pos * zoom + pan

/**
 * New [StereoImage] translation after zooming from [oldZoom] to [newZoom] around [anchor] (half-local
 * px), so the photo point under it stays put - clamped so the zoomed half always covers its whole
 * [boxWidth]x[boxHeight] box (no black gap ever opens up past an edge; back to zero at 1x).
 */
private fun zoomedPan(pan: Offset, oldZoom: Float, newZoom: Float, anchor: Offset, boxWidth: Float, boxHeight: Float): Offset {
    val ratio = newZoom / oldZoom
    val x = anchor.x - ratio * (anchor.x - pan.x)
    val y = anchor.y - ratio * (anchor.y - pan.y)
    return clampedPan(Offset(x, y), newZoom, boxWidth, boxHeight)
}

/** [pan] clamped so a half zoomed by [zoom] still covers its whole [boxWidth]x[boxHeight] box. */
private fun clampedPan(pan: Offset, zoom: Float, boxWidth: Float, boxHeight: Float): Offset =
    Offset(pan.x.coerceIn(boxWidth * (1 - zoom), 0f), pan.y.coerceIn(boxHeight * (1 - zoom), 0f))

/**
 * Crops [bitmap] to the [srcOffset]/[srcSize] region and fits+centers it within this composable's
 * own box (its width multiplied by [scaleX] first, see [imageScaleX]). Plain [Image] can't
 * crop a sub-region of a bitmap (its `contentScale` always maps the whole source), so this draws
 * directly via [Canvas]'s source-rect [drawImage].
 *
 * [shiftX] moves it horizontally, as a fraction of the box's width. The region is then fitted in a box narrower by as much
 * ([marginX]) on both sides, so that nothing is cut: a photo with enough black on its sides keeps its size.
 */
@Composable
private fun StereoHalfImage(bitmap: ImageBitmap, srcOffset: IntOffset, srcSize: IntSize, scaleX: Float, shiftX: Float = 0f, marginX: Float = abs(shiftX)) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val effectiveWidthPx = srcSize.width * scaleX
        val scale = minOf(size.width * (1 - 2 * marginX) / effectiveWidthPx, size.height / srcSize.height)
        val dstWidth = effectiveWidthPx * scale
        val dstHeight = srcSize.height * scale
        // Not rounded to a pixel: the zoom would multiply the error.
        translate(left = size.width * shiftX) {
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
}

// Hot pink, matching SpotIssuePinkColor - the crosshairs marking each clicked point (see
// ClickAlignPointsOverlay) get the same "pink" treatment the user asked for.
private val ClickAlignPinkColor = SpotIssuePinkColor
/** Also [CopyBrushPicker]'s selected brush marker. */
internal val CopyTargetBrushColor = SpotIssuePinkColor
private val ClickAlignCrosshairArm = 14.dp
private val ClickAlignCrosshairStroke = 3.dp

/**
 * The "click matching points" tool's layout in 3D mode (see CLAUDE.md's Stereo/SBS
 * note and PhotoToolsState.clickAlignMode): both physical halves of the window show an *identical*
 * flat side-by-side pair - the left-eye photo, then the right-eye photo - rather than the normal
 * per-eye stereo split, so the user can see and click both images regardless of which half they're
 * looking at, without needing this to fuse as a stereo image (it isn't one). No depth shift, unlike
 * every other duplicated-per-half overlay in this app - the two copies are meant to read as
 * literally identical, not floating apart.
 */
@Composable
private fun ClickAlignComparisonLayout(bitmap: ImageBitmap, scaleX: Float, zoom: Float = 1f, zoomPan: Offset = Offset.Zero) {
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().weight(1f)) { ClickAlignComparisonHalf(bitmap, scaleX, zoom, zoomPan) }
        Box(Modifier.fillMaxSize().weight(1f)) { ClickAlignComparisonHalf(bitmap, scaleX, zoom, zoomPan) }
    }
}

/** [zoom]/[zoomPan] apply to each of the four sub-boxes alike, so both eyes' photos show the same region. */
@Composable
private fun ClickAlignComparisonHalf(bitmap: ImageBitmap, scaleX: Float, zoom: Float, zoomPan: Offset) {
    val halfWidth = bitmap.width / 2
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().weight(1f).zoomed(zoom, zoomPan), contentAlignment = Alignment.Center) {
            StereoHalfImage(bitmap, IntOffset(0, 0), IntSize(halfWidth, bitmap.height), scaleX)
        }
        Box(Modifier.fillMaxSize().weight(1f).zoomed(zoom, zoomPan), contentAlignment = Alignment.Center) {
            StereoHalfImage(bitmap, IntOffset(halfWidth, 0), IntSize(halfWidth, bitmap.height), scaleX)
        }
    }
}

/**
 * Shift-held preview in 3D mode (see ClickAlign.Preview.Split's doc): the real
 * per-eye split the saved result would actually look like, in place of [ClickAlignComparisonLayout]'s
 * flat comparison view - same layout shape as [StereoImage] but from two already-cropped/aligned
 * bitmaps instead of one combined source with an offset. [stereoWindowZPercent]: see [StereoImage].
 */
@Composable
private fun ClickAlignSplitPreview(left: ImageBitmap, right: ImageBitmap, scaleX: Float, stereoWindowZPercent: Float) {
    val shift = stereoWindowZPercent / 100
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().weight(1f), contentAlignment = Alignment.Center) {
            StereoHalfImage(left, IntOffset(0, 0), IntSize(left.width, left.height), scaleX, shiftX = -shift / 2)
        }
        Box(Modifier.fillMaxSize().weight(1f), contentAlignment = Alignment.Center) {
            StereoHalfImage(right, IntOffset(0, 0), IntSize(right.width, right.height), scaleX, shiftX = shift / 2)
        }
    }
}

/**
 * Shift-held preview on a 2D display, 3D mode off (see ClickAlign.Preview.Anaglyph's doc): the two
 * aligned crops combined into one red/cyan image, full-bleed across the *whole* window - not split,
 * not duplicated per half, since an anaglyph is meant to be viewed as one unified image.
 */
@Composable
private fun ClickAlignAnaglyphPreview(bitmap: ImageBitmap) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val scale = minOf(size.width / bitmap.width, size.height / bitmap.height)
        val dstWidth = bitmap.width * scale
        val dstHeight = bitmap.height * scale
        drawImage(
            image = bitmap,
            dstOffset = IntOffset(((size.width - dstWidth) / 2).toInt(), ((size.height - dstHeight) / 2).toInt()),
            dstSize = IntSize(dstWidth.toInt(), dstHeight.toInt()),
            filterQuality = FilterQuality.High,
        )
    }
}

/**
 * Draws a pink crosshair at [leftPoint]/[rightPoint] (see PhotoToolsState.clickAlignLeftPoint/
 * RightPoint), whichever are non-null, in the layout currently showing (see ImageScreen's
 * clickAlignMode branch) - the comparison layout's two-sub-box-per-half shape when
 * [mode3D] (3D mode) is on, or the plain per-half shape otherwise. No-op while neither point is
 * set yet, same "don't compose an empty overlay" treatment as SpotIssueRectsOverlayIfAny.
 */
@Composable
private fun ClickAlignPointsOverlay(
    bitmap: ImageBitmap,
    scaleX: Float,
    mode3D: Boolean,
    leftPoint: PointFraction?,
    rightPoint: PointFraction?,
    zoom: Float = 1f,
    zoomPan: Offset = Offset.Zero,
) {
    if (leftPoint == null && rightPoint == null) return
    if (mode3D) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().weight(1f)) { ClickAlignComparisonCrosshairs(bitmap, scaleX, mode3D, leftPoint, rightPoint, zoom, zoomPan) }
            Box(Modifier.fillMaxSize().weight(1f)) { ClickAlignComparisonCrosshairs(bitmap, scaleX, mode3D, leftPoint, rightPoint, zoom, zoomPan) }
        }
    } else {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().weight(1f)) { ClickAlignCrosshairInBox(leftPoint, bitmap, scaleX, mode3D, zoom, zoomPan) }
            Box(Modifier.fillMaxSize().weight(1f)) { ClickAlignCrosshairInBox(rightPoint, bitmap, scaleX, mode3D, zoom, zoomPan) }
        }
    }
}

@Composable
private fun ClickAlignComparisonCrosshairs(
    bitmap: ImageBitmap,
    scaleX: Float,
    mode3D: Boolean,
    leftPoint: PointFraction?,
    rightPoint: PointFraction?,
    zoom: Float,
    zoomPan: Offset,
) {
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().weight(1f)) { ClickAlignCrosshairInBox(leftPoint, bitmap, scaleX, mode3D, zoom, zoomPan) }
        Box(Modifier.fillMaxSize().weight(1f)) { ClickAlignCrosshairInBox(rightPoint, bitmap, scaleX, mode3D, zoom, zoomPan) }
    }
}

/**
 * Drawn as a small fixed-size box offset to [point]'s screen position - same idiom as Cursor3D.kt's
 * CursorDot - rather than drawing straight into a full-size Canvas, so [shrinkHorizontally] can
 * squeeze just the crosshair's own width by half around its own center (per the user's ask that it
 * "follow the same rules" as every other control under "3D mode") without moving where it
 * points, the same way the cursor dot itself already does.
 */
@Composable
private fun ClickAlignCrosshairInBox(
    point: PointFraction?,
    bitmap: ImageBitmap,
    scaleX: Float,
    mode3D: Boolean,
    zoom: Float = 1f,
    zoomPan: Offset = Offset.Zero,
) {
    if (point == null) return
    // Clipped like the zoomed photo below it, so a point panned out of view doesn't spill over.
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val density = LocalDensity.current
        val boxWidthPx = with(density) { maxWidth.toPx() }
        val boxHeightPx = with(density) { maxHeight.toPx() }
        val halfWidthSrc = bitmap.width / 2
        // Only the position follows the zoom - the crosshair itself keeps its fixed size.
        val pos = boxToZoom(imageFractionToPixel(point, boxWidthPx, boxHeightPx, halfWidthSrc, bitmap.height, scaleX), zoom, zoomPan)
        PinkCrosshair(pos, mode3D)
    }
}

private val RedDotRadius = 8.dp

/** Marks the minimum disparities of the edges on the depth map. Centered on [pos], in px of the parent box. */
@Composable
private fun RedDot(pos: Offset, mode3D: Boolean) {
    val (xDp, yDp) = with(LocalDensity.current) { pos.x.toDp() to pos.y.toDp() }
    Canvas(
        Modifier
            .offset(x = xDp - RedDotRadius, y = yDp - RedDotRadius)
            .size(RedDotRadius * 2)
            .shrinkHorizontally(mode3D, TransformOrigin.Center),
    ) { drawCircle(Color.Red) }
}

/** Centered on [pos], in px of the parent box. */
@Composable
private fun PinkCrosshair(pos: Offset, mode3D: Boolean) {
    val density = LocalDensity.current
    val xDp = with(density) { pos.x.toDp() }
    val yDp = with(density) { pos.y.toDp() }
    Box(
        Modifier
            .offset(x = xDp - ClickAlignCrosshairArm, y = yDp - ClickAlignCrosshairArm)
            .size(ClickAlignCrosshairArm * 2)
            .shrinkHorizontally(mode3D, TransformOrigin.Center),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val armPx = size.width / 2f
            val strokePx = ClickAlignCrosshairStroke.toPx()
            drawLine(ClickAlignPinkColor, Offset(0f, armPx), Offset(size.width, armPx), strokeWidth = strokePx)
            drawLine(ClickAlignPinkColor, Offset(armPx, 0f), Offset(armPx, size.height), strokeWidth = strokePx)
        }
    }
}

/**
 * Which part of one eye-half the "Copy from image" view shows: with [aligned], the same
 * common-overlap crop [StereoImage] uses for a manual-align offset of `left - right` (so the two
 * clicked points land on top of each other, see ClickAlign's doc), otherwise the whole eye-half -
 * the Shift-held "as it will be saved" preview.
 */
private fun copyEyeCrop(bitmap: ImageBitmap, aligned: Boolean, left: PointFraction?, right: PointFraction?, isLeftEye: Boolean): Pair<IntOffset, IntSize> {
    val halfWidth = bitmap.width / 2
    val heightPx = bitmap.height
    if (!aligned || left == null || right == null) return IntOffset.Zero to IntSize(halfWidth, heightPx)
    val dx = ((left.x - right.x) * halfWidth).roundToInt().coerceIn(-(halfWidth - 1).coerceAtLeast(0), (halfWidth - 1).coerceAtLeast(0))
    val dy = ((left.y - right.y) * heightPx).roundToInt().coerceIn(-(heightPx - 1).coerceAtLeast(0), (heightPx - 1).coerceAtLeast(0))
    val origin = if (isLeftEye) IntOffset(maxOf(dx, 0), maxOf(dy, 0)) else IntOffset(maxOf(-dx, 0), maxOf(-dy, 0))
    return origin to IntSize(halfWidth - abs(dx), heightPx - abs(dy))
}

/**
 * Whether [file], a photo or a video, says that each of its eyes is squeezed to half its width (see Desc3d.halfWidth); null if
 * it doesn't tell, or as long as it isn't read: Main.kt reads the browsed files beforehand.
 */
@Composable
fun rememberRecordedHalfWidth(file: File): Boolean? = rememberExif3dFlags(file)?.halfWidth

/** The depth [file] is to be shown at (see Desc3d.stereoWindowZPercent), -10..0; 0 if it doesn't tell, or as long as it isn't read. */
@Composable
private fun rememberStereoWindowZPercent(file: File): Float = rememberExif3dFlags(file)?.stereoWindowZPercent?.toFloat() ?: 0f

@Composable
private fun rememberExif3dFlags(file: File): Exif3dFlagsCache.Flags? {
    var flags by remember(file) { mutableStateOf(Exif3dFlagsCache.peek(file)) }
    LaunchedEffect(file, Exif3dFlagsCache.revision) { flags = withContext(Dispatchers.IO) { Exif3dFlagsCache.get(file) } }
    return flags
}

/**
 * Horizontal scale applied to each eye-half of a photo/video before fitting it into its half of the
 * window, from the two display settings: [mode3D] ("3D mode": the display is a Half-SBS 3D
 * monitor/projector that stretches each half 2x, so the frame must be squeezed 2x) and
 * [contentFullWidth] ("My content is in full-width images": each eye is stored at its real
 * proportions; off = half-width/squeezed content, each eye must be stretched 2x). The two multiply:
 * 3D mode + full width = 0.5, 3D mode + half width = 1 (already squeezed), 2D + full width = 1,
 * 2D + half width = 2.
 */
fun imageScaleX(mode3D: Boolean, contentFullWidth: Boolean): Float =
    (if (mode3D) 0.5f else 1f) * (if (contentFullWidth) 1f else 2f)

/** Where [StereoHalfImage]'s fit-and-center math puts a [cropSize] region inside a [boxWidth]x[boxHeight] box: (dst top-left, dst size). */
private fun fitCrop(cropSize: IntSize, boxWidth: Float, boxHeight: Float, scaleX: Float): Pair<Offset, Size> {
    val effectiveWidthPx = cropSize.width * scaleX
    val scale = minOf(boxWidth / effectiveWidthPx, boxHeight / cropSize.height)
    val dstWidth = effectiveWidthPx * scale
    val dstHeight = cropSize.height * scale
    return Offset((boxWidth - dstWidth) / 2f, (boxHeight - dstHeight) / 2f) to Size(dstWidth, dstHeight)
}

/** Converts the cursor's left-half-local position into a fraction of the whole eye-half, through the crop currently shown. */
private fun logicalToEyeFraction(
    pos: Offset,
    halfWidthPx: Float,
    boxHeightPx: Float,
    origin: IntOffset,
    cropSize: IntSize,
    bitmap: ImageBitmap,
    scaleX: Float,
): PointFraction {
    val (dstOffset, dstSize) = fitCrop(cropSize, halfWidthPx, boxHeightPx, scaleX)
    val eyeX = origin.x + (pos.x - dstOffset.x) / dstSize.width * cropSize.width
    val eyeY = origin.y + (pos.y - dstOffset.y) / dstSize.height * cropSize.height
    return PointFraction(eyeX / (bitmap.width / 2), eyeY / bitmap.height)
}

/**
 * The "Copy from image" view, while painting and while picking points: both eye-halves laid out like [StereoImage] (aligned on the
 * two clicked points unless [aligned] is off), with the target eye-half (see [CopyDirection])
 * showing the source eye's aligned pixels wherever [mask] has been painted - composited live on
 * the GPU (source drawn into a layer, then masked with DstIn) so a stroke only has to update the
 * mask tiles it touched, not the full-resolution photo. The saved result is computed the same way at
 * full resolution by CopyFromImage.saveCopyFromImage. [zoom]/[zoomPan] apply to both halves alike,
 * see [StereoImage]. [layers] are the paintings already confirmed with previous alignments, drawn under
 * [mask]'s. [comparison] shows both eyes in each half instead, see [ClickAlignComparisonLayout].
 */
@Composable
private fun CopyFromImageView(
    bitmap: ImageBitmap,
    scaleX: Float,
    direction: CopyDirection,
    left: PointFraction?,
    right: PointFraction?,
    aligned: Boolean,
    mask: CopyFromImageMask?,
    layers: List<CopyLayer>,
    zoom: Float,
    zoomPan: Offset,
    comparison: Boolean,
) {
    // The masks are only read while drawing (see CopyFromImageMask.draw), so a stroke recomposes nothing here.
    // Each layer keeps the side it was painted with (see CopyLayer.direction), so both eyes may have some.
    val confirmedAreas = remember(layers) {
        layers.map { PaintedArea(it.mask, CopyFromImage.sourceOffset(it.direction, it.left, it.right), it.direction.targetIsRight) }
    }
    val paintedAreas = if (mask == null || left == null || right == null) confirmedAreas
        else confirmedAreas + PaintedArea(mask, CopyFromImage.sourceOffset(direction, left, right), direction.targetIsRight)
    val eyePair = @Composable {
        Row(Modifier.fillMaxSize()) {
            for (isLeftEye in listOf(true, false)) {
                Box(Modifier.fillMaxSize().weight(1f).zoomed(zoom, zoomPan)) {
                    CopyFromImageHalf(bitmap, scaleX, isLeftEye, left, right, aligned, paintedAreas.filter { it.targetIsRight != isLeftEye })
                }
            }
        }
    }
    if (comparison) {
        Row(Modifier.fillMaxSize()) {
            repeat(2) { Box(Modifier.fillMaxSize().weight(1f)) { eyePair() } }
        }
    } else {
        eyePair()
    }
}

/** One painting to composite over the target eye-half: its mask, and where its pixels come from (see CopyFromImage.sourceOffset). */
private class PaintedArea(val mask: CopyFromImageMask, val sourceOffset: PointFraction, val targetIsRight: Boolean)

@Composable
private fun CopyFromImageHalf(
    bitmap: ImageBitmap,
    scaleX: Float,
    isLeftEye: Boolean,
    left: PointFraction?,
    right: PointFraction?,
    aligned: Boolean,
    paintedAreas: List<PaintedArea>,
) {
    val halfWidth = bitmap.width / 2
    val (origin, cropSize) = copyEyeCrop(bitmap, aligned, left, right, isLeftEye)
    Canvas(Modifier.fillMaxSize()) {
        val (dst, dstSize) = fitCrop(cropSize, size.width, size.height, scaleX)
        val eyeBaseX = if (isLeftEye) 0 else halfWidth
        drawImage(
            image = bitmap,
            srcOffset = IntOffset(eyeBaseX + origin.x, origin.y),
            srcSize = cropSize,
            dstOffset = IntOffset(dst.x.toInt(), dst.y.toInt()),
            dstSize = IntSize(dstSize.width.toInt(), dstSize.height.toInt()),
            filterQuality = FilterQuality.High,
        )
        if (paintedAreas.isEmpty()) return@Canvas
        // Screen px per eye px - differs between X and Y when scaleX isn't 1.
        val sx = dstSize.width / cropSize.width
        val sy = dstSize.height / cropSize.height
        val eyeDstSize = IntSize((halfWidth * sx).roundToInt(), (bitmap.height * sy).roundToInt())
        val sourceBaseX = if (isLeftEye) halfWidth else 0
        val bounds = Rect(dst, dstSize)
        for (area in paintedAreas) {
            val shiftX = area.sourceOffset.x * halfWidth
            val shiftY = area.sourceOffset.y * bitmap.height
            clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom) {
                drawContext.canvas.saveLayer(bounds, Paint())
                // Source eye placed so its pixel (t + shift) lands where the target's pixel t is drawn.
                drawImage(
                    image = bitmap,
                    srcOffset = IntOffset(sourceBaseX, 0),
                    srcSize = IntSize(halfWidth, bitmap.height),
                    dstOffset = IntOffset((dst.x - (origin.x + shiftX) * sx).roundToInt(), (dst.y - (origin.y + shiftY) * sy).roundToInt()),
                    dstSize = eyeDstSize,
                    filterQuality = FilterQuality.High,
                )
                // The tiles go through a layer of their own, so that DstIn also clears where there is none.
                drawContext.canvas.saveLayer(bounds, Paint().apply { blendMode = BlendMode.DstIn })
                area.mask.draw(
                    drawContext.canvas.skiaCanvas,
                    (dst.x - origin.x * sx).roundToInt().toFloat(), (dst.y - origin.y * sy).roundToInt().toFloat(),
                    eyeDstSize.width.toFloat(), eyeDstSize.height.toFloat(),
                )
                drawContext.canvas.restore()
                drawContext.canvas.restore()
            }
        }
    }
}

/**
 * Outline of the "Copy from image" brush under the cursor, drawn at the same position in both
 * halves (no depth shift: like the click-align crosshairs it marks a spot ON the photo, whose two
 * eye-halves are aligned at that position). An ellipse rather than a circle while
 * [scaleX] squeezes or stretches the photo, so it matches the area actually painted.
 * The brush size is relative to the photo, so its outline grows on screen with [zoom].
 *
 * With [mode3D] off or in the [comparison] layout, the two outlines are seen side by side instead of fused into one: the one over
 * the eye-half being painted (see [direction]) is pink, the other one, white, shows where the pixels
 * are read from - shifted by [sourceOffset] when the view isn't [aligned] (the Shift-held preview).
 */
@Composable
private fun CopyBrushOutline(
    bitmap: ImageBitmap,
    scaleX: Float,
    brushPos: State<Offset?>,
    radiusFraction: Float,
    brush: CopyBrush,
    left: PointFraction,
    right: PointFraction,
    aligned: Boolean,
    direction: CopyDirection,
    mode3D: Boolean,
    zoom: Float,
    comparison: Boolean,
) {
    val (_, cropSize) = copyEyeCrop(bitmap, aligned, left, right, isLeftEye = !direction.targetIsRight)
    val sourceOffset = CopyFromImage.sourceOffset(direction, left, right)
    val sideBySide = !mode3D || comparison
    val eyePair = @Composable {
        Row(Modifier.fillMaxSize()) {
            for (isLeftEye in listOf(true, false)) {
                val isTarget = isLeftEye != direction.targetIsRight
                val color = if (sideBySide && isTarget) CopyTargetBrushColor else Color.White
                // Clipped so a large zoomed-in outline doesn't spill into the other half.
                Box(Modifier.fillMaxSize().weight(1f).clipToBounds()) {
                    Canvas(Modifier.fillMaxSize()) {
                        val targetPos = brushPos.value ?: return@Canvas
                        val (_, dstSize) = fitCrop(cropSize, size.width, size.height, scaleX)
                        val pos = if (!sideBySide || aligned || isTarget) targetPos else Offset(
                            targetPos.x + sourceOffset.x * (bitmap.width / 2) * dstSize.width / cropSize.width * zoom,
                            targetPos.y + sourceOffset.y * bitmap.height * dstSize.height / cropSize.height * zoom,
                        )
                        val ry = radiusFraction * bitmap.height * dstSize.height / cropSize.height * zoom
                        val rx = radiusFraction * bitmap.height * dstSize.width / cropSize.width * zoom
                        val strokeWidth = (if (mode3D) 3.dp else 2.dp).toPx()
                        drawOval(Color.Black.copy(alpha = 0.6f), Offset(pos.x - rx, pos.y - ry), Size(rx * 2, ry * 2), style = Stroke(strokeWidth + 2f))
                        drawOval(color, Offset(pos.x - rx, pos.y - ry), Size(rx * 2, ry * 2), style = Stroke(strokeWidth))
                        // Inner ring: the brush's fully opaque core, outside of which it fades to the outer
                        // ring - none for a brush that is opaque up to its edge.
                        if (brush.hardCoreFraction >= 1f) return@Canvas
                        val crx = rx * brush.hardCoreFraction
                        val cry = ry * brush.hardCoreFraction
                        val thin = strokeWidth / 2
                        drawOval(Color.Black.copy(alpha = 0.6f), Offset(pos.x - crx, pos.y - cry), Size(crx * 2, cry * 2), style = Stroke(thin + 2f))
                        drawOval(color, Offset(pos.x - crx, pos.y - cry), Size(crx * 2, cry * 2), style = Stroke(thin))
                    }
                }
            }
        }
    }
    if (comparison) {
        Row(Modifier.fillMaxSize()) {
            repeat(2) { Box(Modifier.fillMaxSize().weight(1f)) { eyePair() } }
        }
    } else {
        eyePair()
    }
}

/**
 * "raw"/"edited"/"editedN"/"stereo issues spotting"/"L/R videos" badge derived from [file]'s name (see
 * RawEditedLabel.displayLabel, which this reuses so the fullscreen view and the
 * gallery thumbnails agree), shown at the top end of each half so it reads in 3D like every other
 * overlay - duplicated per half and offset by [RawEditedLabelShiftPercent] (0%, i.e. no depth shift
 * here) of half the screen width, same technique as Exif3dInfoPanel. Renders nothing for
 * arbitrarily-named JPEGs that don't carry the marker. Also used by VideoScreen.kt.
 */
@Composable
internal fun RawEditedLabelOverlay(file: File, mode3D: Boolean) {
    val label = remember(file) { RawEditedLabel.displayLabel(file.name) }
    if (label.isEmpty()) return
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val halfWidth = maxWidth / 2
        val windowShift = LocalStereoWindowShift.current
        val shift = halfWidth * (RawEditedLabelShiftPercent + windowShift)
        val inset = -halfWidth * windowShift / 2 // from the right edge, see InfoPanel's
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().weight(1f)) { RawEditedLabelHalf(label, offsetX = -inset - shift / 2, mode3D) }
            Box(Modifier.fillMaxSize().weight(1f)) { RawEditedLabelHalf(label, offsetX = -inset + shift / 2, mode3D) }
        }
    }
}

@Composable
private fun RawEditedLabelHalf(label: String, offsetX: Dp, mode3D: Boolean) {
    Box(
        modifier = Modifier.fillMaxSize().padding(end = 24.dp, top = 24.dp).offset(x = offsetX),
        contentAlignment = Alignment.TopEnd,
    ) {
        Box(
            modifier = Modifier
                .shrinkHorizontally(mode3D, TransformOrigin(1f, 0f))
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black.copy(alpha = 0.5f))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text(
                text = label,
                style = TextStyle(
                    color = Color.White,
                    fontSize = 18.sp,
                    shadow = Shadow(color = Color.Black, blurRadius = 3f, offset = Offset(2f, 2f)),
                ),
            )
        }
    }
}

/**
 * Settings gear at the top start of each half (see [SettingsMenuShiftPercent] for why it's
 * pinned rather than floating, same technique as [RawEditedLabelOverlay]/Exif3dInfoPanel).
 * Tapping it opens a small panel with the "keep best of each" switch; open/closed state is
 * hoisted above the per-half Row so tapping either half's gear opens both.
 */
@Composable
private fun SettingsMenuOverlay(
    keepBestOfEachOnly: Boolean,
    favoritesOnly: Boolean,
    excludeStereoIssues: Boolean,
    halveLeftRightImages: Boolean,
    mode3D: Boolean,
    onKeepBestOfEachOnlyChosen: (Boolean) -> Unit,
    onFavoritesOnlyChosen: (Boolean) -> Unit,
    onExcludeStereoIssuesChosen: (Boolean) -> Unit,
    onHalveLeftRightImagesChosen: (Boolean) -> Unit,
    onMode3DChosen: (Boolean) -> Unit,
    onExitFullscreen: () -> Unit,
    onNextImage: () -> Unit,
    onPreviousImage: () -> Unit,
    onToggleInfoPanel: () -> Unit,
    onOpenShare: () -> Unit,
    onOpenSettings: () -> Unit,
    initialExpanded: Boolean = false,
    showPhotoFilters: Boolean = true,
    showInfoPanelItem: Boolean = true,
    onToggleDepthMap: (() -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(initialExpanded) }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val halfWidth = maxWidth / 2
        // With 3D mode off (mode3D false), only the left half gets a copy, unshifted.
        val windowShift = LocalStereoWindowShift.current
        val shift = if (mode3D) halfWidth * (SettingsMenuShiftPercent + windowShift) else 0.dp
        val inset = if (mode3D) -halfWidth * windowShift / 2 else 0.dp // see InfoPanel's
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().weight(1f)) {
                SettingsMenuHalf(offsetX = inset - shift / 2, expanded, { expanded = !expanded }, { expanded = false }, keepBestOfEachOnly, favoritesOnly, excludeStereoIssues, halveLeftRightImages, mode3D, onKeepBestOfEachOnlyChosen, onFavoritesOnlyChosen, onExcludeStereoIssuesChosen, onHalveLeftRightImagesChosen, onMode3DChosen, onExitFullscreen, onNextImage, onPreviousImage, onToggleInfoPanel, onOpenShare, onOpenSettings, showPhotoFilters = showPhotoFilters, showInfoPanelItem = showInfoPanelItem, onToggleDepthMap = onToggleDepthMap)
            }
            Box(Modifier.fillMaxSize().weight(1f)) {
                if (mode3D) SettingsMenuHalf(offsetX = inset + shift / 2, expanded, { expanded = !expanded }, { expanded = false }, keepBestOfEachOnly, favoritesOnly, excludeStereoIssues, halveLeftRightImages, mode3D, onKeepBestOfEachOnlyChosen, onFavoritesOnlyChosen, onExcludeStereoIssuesChosen, onHalveLeftRightImagesChosen, onMode3DChosen, onExitFullscreen, onNextImage, onPreviousImage, onToggleInfoPanel, onOpenShare, onOpenSettings, showPhotoFilters = showPhotoFilters, showInfoPanelItem = showInfoPanelItem, onToggleDepthMap = onToggleDepthMap)
            }
        }
    }
}

@Composable
private fun SettingsMenuHalf(
    offsetX: Dp,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onClose: () -> Unit,
    keepBestOfEachOnly: Boolean,
    favoritesOnly: Boolean,
    excludeStereoIssues: Boolean,
    halveLeftRightImages: Boolean,
    mode3D: Boolean,
    onKeepBestOfEachOnlyChosen: (Boolean) -> Unit,
    onFavoritesOnlyChosen: (Boolean) -> Unit,
    onExcludeStereoIssuesChosen: (Boolean) -> Unit,
    onHalveLeftRightImagesChosen: (Boolean) -> Unit,
    onMode3DChosen: (Boolean) -> Unit,
    onExitFullscreen: () -> Unit,
    onNextImage: () -> Unit,
    onPreviousImage: () -> Unit,
    onToggleInfoPanel: () -> Unit,
    onOpenShare: () -> Unit,
    onOpenSettings: () -> Unit,
    showPhotoFilters: Boolean = true,
    showInfoPanelItem: Boolean = true,
    onToggleDepthMap: (() -> Unit)? = null,
) {
    Box(
        modifier = Modifier.fillMaxSize().padding(start = 24.dp, top = 24.dp).offset(x = offsetX),
        contentAlignment = Alignment.TopStart,
    ) {
        Column {
            // No heart while a playlist plays: the filters don't apply to it.
            SettingsMenuGear(mode3D, SettingsMenuShiftPercent, favoritesOnly && showPhotoFilters, onToggleExpanded)
            if (expanded) {
                Spacer(Modifier.height(8.dp))
                SettingsMenuPanel(mode3D, SettingsMenuShiftPercent, onClickOutside = onClose) {
                    ViewerMenuRows(
                        mode3D = mode3D,
                        // Not offered while a playlist plays: its items are always all shown (see
                        // AppViewModel.anyPhotoFilterActive).
                        photoFilters = if (showPhotoFilters) PhotoFilterMenu(
                            keepBestOfEachOnly, favoritesOnly, excludeStereoIssues,
                            onKeepBestOfEachOnlyChosen, onFavoritesOnlyChosen, onExcludeStereoIssuesChosen,
                        ) else null,
                        halveLeftRightImages = halveLeftRightImages,
                        onHalveLeftRightImagesChosen = onHalveLeftRightImagesChosen,
                        onMode3DChosen = onMode3DChosen,
                        onOpenSettings = onOpenSettings,
                        onNextImage = onNextImage,
                        onPreviousImage = onPreviousImage,
                        onToggleInfoPanel = onToggleInfoPanel.takeIf { showInfoPanelItem },
                        onToggleDepthMap = onToggleDepthMap,
                        showDisparityShortcut = showPhotoFilters, // not while a playlist plays either
                        onOpenShare = onOpenShare,
                        onExitFullscreen = onExitFullscreen,
                    )
                }
            }
        }
    }
}

