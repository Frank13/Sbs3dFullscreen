import fr.camera3d.camera.shared.EyeSide
import fr.camera3d.camera.shared.StereoDeleteKind
import fr.camera3d.camera.feature_edit.colormatch.ColorMatchReference
import fr.camera3d.camera.feature_gallery.ui.ColorMatchIcon
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.camera3d.camera.feature_edit.autoalign.disparityPercentText
import fr.camera3d.camera.shared.Desc3d
import fr.camera3d.camera.shared.formatHardwareClockGap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import sbs3dViewer.resources.Res
import sbs3dViewer.resources.align_auto_align_button
import sbs3dViewer.resources.panel_stereo_window
import sbs3dViewer.resources.stereo_window_button
import sbs3dViewer.resources.stereo_window_dialog_message
import sbs3dViewer.resources.stereo_window_dialog_title
import sbs3dViewer.resources.stereo_window_invalid_value
import sbs3dViewer.resources.align_auto_align_homography_option
import sbs3dViewer.resources.align_auto_align_vertical_option
import sbs3dViewer.resources.align_correct_zoom_button
import sbs3dViewer.resources.align_finished_failed
import sbs3dViewer.resources.ishalfwidth
import sbs3dViewer.resources.toast_infinity_disparity
import sbs3dViewer.resources.toast_infinity_disparity_16_9
import sbs3dViewer.resources.align_finished_success
import sbs3dViewer.resources.align_manual_align_button
import sbs3dViewer.resources.align_manual_align_click_option
import sbs3dViewer.resources.align_manual_align_keyboard_option
import sbs3dViewer.resources.align_save_button
import sbs3dViewer.resources.cancel
import sbs3dViewer.resources.click_align_preview_hint
import sbs3dViewer.resources.color_match_button
import sbs3dViewer.resources.color_match_failed
import sbs3dViewer.resources.color_match_finished_success
import sbs3dViewer.resources.color_match_left_to_right_option
import sbs3dViewer.resources.color_match_right_to_left_option
import sbs3dViewer.resources.copy_from_image_button
import sbs3dViewer.resources.copy_from_image_left_to_right_option
import sbs3dViewer.resources.copy_from_image_paint_left_toast
import sbs3dViewer.resources.copy_from_image_paint_right_toast
import sbs3dViewer.resources.copy_from_image_points_toast
import sbs3dViewer.resources.copy_from_image_right_to_left_option
import sbs3dViewer.resources.correct_zoom_finished_success
import sbs3dViewer.resources.crop_button
import sbs3dViewer.resources.delete_button
import sbs3dViewer.resources.delete_both_videos_button
import sbs3dViewer.resources.delete_failed
import sbs3dViewer.resources.delete_keep_left_video_button
import sbs3dViewer.resources.delete_keep_right_video_button
import sbs3dViewer.resources.delete_video_dialog_message
import sbs3dViewer.resources.delete_video_dialog_title
import sbs3dViewer.resources.delete_completely_button
import sbs3dViewer.resources.delete_confirm_dialog_message
import sbs3dViewer.resources.delete_confirm_dialog_title
import sbs3dViewer.resources.delete_confirm_video_dialog_message
import sbs3dViewer.resources.delete_keep_left_button
import sbs3dViewer.resources.delete_keep_right_button
import sbs3dViewer.resources.delete_raw_dialog_message
import sbs3dViewer.resources.delete_raw_dialog_title
import sbs3dViewer.resources.dialog_title_warning
import sbs3dViewer.resources.enter_the_picture_legend
import sbs3dViewer.resources.legend_copy_to_clipboard
import sbs3dViewer.resources.save_finished_exif_lost
import sbs3dViewer.resources.save_finished_failed
import sbs3dViewer.resources.photo_read_failed
import sbs3dViewer.resources.image_decode_failed_message
import sbs3dViewer.resources.photo_downloading_from_onedrive
import sbs3dViewer.resources.photo_waiting_for_onedrive
import sbs3dViewer.resources.video_playback_failed_message
import sbs3dViewer.resources.photo_metadata_read_failed
import sbs3dViewer.resources.exif_update_failed
import sbs3dViewer.resources.save_finished_success
import sbs3dViewer.resources.screens_odyssey_hub_not_running_warning
import sbs3dViewer.resources.share_failed_toast
import sbs3dViewer.resources.spot_stereo_issues_button
import sbs3dViewer.resources.exif_updated
import sbs3dViewer.resources.ic_add_comment
import sbs3dViewer.resources.ic_image_comment
import sbs3dViewer.resources.ic_text_comment
import sbs3dViewer.resources.image_likely_not_3d_toast
import sbs3dViewer.resources.depth_map_computing_toast
import sbs3dViewer.resources.depth_map_bottom_edge_toast
import sbs3dViewer.resources.depth_map_failed_toast
import sbs3dViewer.resources.depth_map_other_edges_toast
import sbs3dViewer.resources.disparity_toast
import sbs3dViewer.resources.disparity_value_16_9
import sbs3dViewer.resources.disparity_none_label
import sbs3dViewer.resources.disparity_not_found_toast
import sbs3dViewer.resources.ok
import sbs3dViewer.resources.outline_3d_24
import sbs3dViewer.resources.panel_base_measurement
import sbs3dViewer.resources.panel_device_count
import sbs3dViewer.resources.panel_focal_length
import sbs3dViewer.resources.panel_global_disparity
import sbs3dViewer.resources.panel_global_disparity_16_9
import sbs3dViewer.resources.panel_hardware_clock_gap
import sbs3dViewer.resources.panel_mode
import sbs3dViewer.resources.panel_trigger
import sbs3dViewer.resources.stereo_issue_warning_comment_hint
import sbs3dViewer.resources.stereo_issue_warning_comment_title
import sbs3dViewer.resources.stereo_issue_warning_comment_will_be_erased
import sbs3dViewer.resources.video_align_button
import sbs3dViewer.resources.video_align_aspect_current
import sbs3dViewer.resources.video_align_aspect_section
import sbs3dViewer.resources.video_align_each_frame_option
import sbs3dViewer.resources.video_align_failed
import sbs3dViewer.resources.video_align_first_frame_option
import sbs3dViewer.resources.video_align_half_width_option
import sbs3dViewer.resources.video_align_height_current
import sbs3dViewer.resources.video_align_height_section
import sbs3dViewer.resources.video_align_progress
import sbs3dViewer.resources.video_picture_extracted
import sbs3dViewer.resources.video_align_saved
import sbs3dViewer.resources.video_align_start
import sbs3dViewer.resources.vlc_missing_message
import fr.camera3d.camera.feature_camera.video.VideoNaming
import fr.camera3d.camera.feature_edit.videoalign.PortableVideoAlignOptionsPanel
import fr.camera3d.camera.feature_edit.videoalign.VideoAlignOptions
import fr.camera3d.camera.feature_edit.videoalign.VideoAlignOptionsStrings
import java.awt.Dimension
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

// Same sign convention as Playlist's titleZPercent/subtitleZPercent (negative = toward the
// viewer): -1% makes the panel read as floating just in front of the screen rather than behind it.
private const val InfoPanelShiftPercent = -0.01f
internal val InfoPanelMargin = 24.dp
private val ToastDuration = 3000.milliseconds
// Longer than ToastDuration: the "Copy from image" guide toasts are full instructions to read, not
// a one-word confirmation.
private val GuideToastDuration = 6000.milliseconds
/** Also how long the measured point stays marked, see ImageScreen. */
internal val DisparityToastDuration = 5000.milliseconds
private val WarningColor = Color(0xFFFF9800)
private val OutlinedColor = Color(0xFF9E9E9E)
private val IconTextSpacing = 6.dp
// Buttons/text field lose apparent size when shrinkHorizontally's 0.5x scaleX squeezes the panel/
// dialog card under "3D mode" - bumped up only then (see AlignButtonsRow, StereoIssueCommentDialog,
// LegendTextDialog) to compensate; full-size controls already read fine unshrunk.
private val ShrunkControlsFontSize = Stereo3DMinFontSize

/** [readFailed]: the photo's EXIF couldn't be read at all, so the other fields are just empty placeholders. */
private data class Exif3dSummary(
    val desc: Desc3d,
    val copyright: String,
    val comment: String,
    val focalLengthIn35mmFilm: Int?,
    /** Size of the whole side-by-side photo, null if unknown or for a video. */
    val sbsSize: Dimension? = null,
    val readFailed: Boolean = false,
)

// Mirrors Android's LegendIconType (fr.camera3d.camera.common.ui_components.LegendIcon): which
// bubble glyph to show for the legend button, derived the same way FullscreenViewerFragment
// derives Photo3d.legendType - a non-empty comment wins over the hasLegend flag. Named distinctly
// from GalleryScreen.kt's own file-private LegendIconType: both files share the default package,
// and two file-private top-level classes with the same name collide as JVM classes.
private enum class LegendButtonType { AddLegend, TextLegend, ImageLegend }

private fun legendButtonType(summary: Exif3dSummary): LegendButtonType = when {
    summary.comment.isNotEmpty() -> LegendButtonType.TextLegend
    summary.desc.hasLegend -> LegendButtonType.ImageLegend
    else -> LegendButtonType.AddLegend
}

/**
 * Stereo HUD toggled open/closed by pressing Shift or Ctrl over [ImageScreen] or an aligned video ([VideoScreen]): the same 3D EXIF tags
 * FullscreenViewerFragment's characteristics panel shows on Android (favorite, stereo-issue
 * warning, legend, base/device/mode/trigger), duplicated on both halves of the screen and offset
 * by [InfoPanelShiftPercent] of half the screen width so it reads correctly in 3D - same
 * left/right-duplication technique as ComposablePortableTitleSlide.
 */
@Composable
fun InfoPanel(
    file: File,
    mode3D: Boolean = false,
    onDialogOpenChanged: (Boolean) -> Unit = {},
    onExifUpdated: () -> Unit = {},
    onExifUpdateFailed: () -> Unit = {},
    tools: PhotoToolsUiState = PhotoToolsUiState(),
    actions: PhotoToolActions = PhotoToolActions(),
    // False while a playlist plays: its photo list is a curated index on disk, so the align/crop/
    // spot-issues/delete tools (which insert or remove files) are hidden - see AppViewModel's
    // playingPlaylist guards.
    showEditTools: Boolean = true,
    // False for the 2D remote control window (see RemoteControlWindow.kt): a single, unshifted
    // copy instead of one per SBS half. Pass mode3D = false with it, so the panel's
    // dialogs are plain 2D windows; outside a Stereo3DCursorHost, cursor3DClickTarget and
    // cursor3DDepthTarget no-op and the native clickables work as usual.
    stereo: Boolean = true,
    // True while the caller shows DeletePhotoDialog: hides the panel like its own dialogs do.
    deletePromptShown: Boolean = false,
    // More for a video whose playback controls don't fit beside the panel.
    bottomPadding: Dp = InfoPanelMargin,
    // The panel's width as drawn, i.e. once squeezed under 3D mode.
    onWidthChanged: (Dp) -> Unit = {},
    // The global content switch, for a photo that doesn't say itself whether it is half-width.
    contentFullWidth: Boolean = true,
) {
    // Read off the UI thread and show a spinner meanwhile: EXIF I/O is normally fast, but this
    // guards against a slow/network drive stalling the toggled-open HUD from appearing at all.
    // Unlike Exif3d, Exif's getters throw on an unreadable file (corrupt, or an online-only OneDrive
    // file while OneDrive isn't running) - shown as an explicit message (see InfoPanelContent)
    // rather than empty fields that would read as "this photo has no metadata", or a crash.
    var summary by remember(file) { mutableStateOf<Exif3dSummary?>(null) }
    LaunchedEffect(file) {
        summary = withContext(Dispatchers.IO) {
            runCatching {
                if (isAlignedVideo(file)) AlignedVideoMetadata.read(file).let {
                    Exif3dSummary(it.desc3d, it.copyright, comment = it.legend, focalLengthIn35mmFilm = it.focal35mm)
                } else Exif3dSummary(
                    desc = Exif3d.get3dCameraCharacteristics(file) ?: Desc3d(),
                    copyright = Exif.getExifCopyright(file),
                    comment = Exif.getExifUserComment(file) ?: "",
                    focalLengthIn35mmFilm = Exif.getExifFocalLengthIn35mmFilm(file),
                    sbsSize = Exif.getJpegSize(file),
                )
            }.getOrElse { Exif3dSummary(Desc3d(), copyright = "", comment = "", focalLengthIn35mmFilm = null, readFailed = true) }
        }
    }
    val coroutineScope = rememberCoroutineScope()
    // Shows [optimistic] at once, then writes it in the background: the Exif3d setters return false
    // (never throw) when the file can't be written - e.g. read-only, or an online-only OneDrive file
    // while OneDrive isn't running - in which case the icon reverts and onExifUpdateFailed's toast
    // says so, instead of "EXIF updated" for a change that never reached the file.
    fun writeExif(previous: Exif3dSummary, optimistic: Exif3dSummary, write: () -> Boolean) {
        summary = optimistic
        coroutineScope.launch(Dispatchers.IO) {
            val written = write()
            withContext(Dispatchers.Main) {
                if (written) {
                    onExifUpdated()
                } else {
                    if (summary == optimistic) summary = previous
                    Analytics.logEvent("app_error", mapOf("type" to "exif_write"))
                    onExifUpdateFailed()
                }
            }
        }
    }
    val onToggleFavorite: () -> Unit = onToggleFavorite@{
        val current = summary ?: return@onToggleFavorite
        val newFavorite = !current.desc.favorite
        Analytics.logEvent("favorite_toggle", mapOf("action" to if (newFavorite) "add" else "remove"))
        writeExif(current, current.copy(desc = current.desc.copy(favorite = newFavorite))) {
            Exif3d.setFavoriteInExif(file, newFavorite)
        }
    }
    val onSetWarning: (Boolean, String) -> Unit = onSetWarning@{ warning, comment ->
        val current = summary ?: return@onSetWarning
        val newDesc = if (warning) current.desc.copy(warning = true, warningComment = comment)
        else current.desc.copy(warning = false, warningComment = "")
        writeExif(current, current.copy(desc = newDesc)) {
            Exif3d.setWarningInExif(file, warning, comment.takeIf { warning })
        }
    }
    val onSetLegend: (String) -> Unit = onSetLegend@{ text ->
        val current = summary ?: return@onSetLegend
        writeExif(current, current.copy(comment = text, desc = current.desc.copy(hasLegend = false))) {
            Exif3d.setTextLegendInExif(file, text)
        }
    }
    val onSetStereoWindowZPercent: (Double) -> Unit = onSetStereoWindowZPercent@{ percent ->
        val current = summary ?: return@onSetStereoWindowZPercent
        if (percent == current.desc.stereoWindowZPercent) return@onSetStereoWindowZPercent
        Analytics.logEvent("stereo_window_set", mapOf("percent" to percent))
        writeExif(current, current.copy(desc = current.desc.copy(stereoWindowZPercent = percent))) {
            Exif3d.setStereoWindowZPercentInExif(file, percent)
        }
    }

    // Mirrors Android's StereoIssueWarningToggleHandler: turning the warning on always asks for a
    // comment first, turning it off asks for confirmation only if a comment would be lost.
    var showWarningCommentDialog by remember(file) { mutableStateOf(false) }
    var showWarningEraseDialog by remember(file) { mutableStateOf(false) }
    val onWarningToggleRequest: (Boolean) -> Unit = { turnOn ->
        if (turnOn) {
            showWarningCommentDialog = true
        } else if (summary?.desc?.warningComment?.isNotEmpty() == true) {
            showWarningEraseDialog = true
        } else {
            onSetWarning(false, "")
        }
    }
    // No camera/OCR scan on desktop (unlike ScanLegendFragment's Acquire/Confirm/Crop steps), so
    // the legend button only ports the "type the legend text directly" path (EnterLegendScreen).
    var showLegendDialog by remember(file) { mutableStateOf(false) }
    var showVideoAlignDialog by remember(file) { mutableStateOf(false) }
    var showStereoWindowDialog by remember(file) { mutableStateOf(false) }

    // Which of AlignButtonsRow's dropdown buttons ("Auto Align": vertical vs. homography, "Manual
    // Align": keyboard nudge vs. click matching points, "Copy from image": its two directions) is
    // expanded, if any - hoisted here (rather than remembered separately inside each duplicated
    // InfoPanelHalf) so both halves agree on what's open, same idiom as VideoScreen.kt's
    // audioOutputExpanded nested-submenu precedent. A single value, so opening one dropdown closes
    // the others and only one is ever shown under the row. Collapsed by halfActions below the
    // moment a choice is picked, so it never reopens already-expanded next time.
    var openSubmenu by remember(file) { mutableStateOf<ToolSubmenu?>(null) }
    val halfActions = actions.copy(
        onAutoAlign = { openSubmenu = null; actions.onAutoAlign(it) },
        onStartManualAlign = { openSubmenu = null; actions.onStartManualAlign() },
        onStartClickAlign = { openSubmenu = null; actions.onStartClickAlign() },
        onStartCopyFromImage = { openSubmenu = null; actions.onStartCopyFromImage(it) },
        onMatchColors = { openSubmenu = null; actions.onMatchColors(it) },
        // The button only opens the options panel, which then starts the alignment.
        onAlignVideo = { showVideoAlignDialog = true },
        onSetStereoWindow = { showStereoWindowDialog = true },
    )
    // Read off the UI thread like the EXIF above.
    var hasEyeVideos by remember(file) { mutableStateOf(VideoNaming.isFirstFrame(file.name)) } // so that the other buttons don't flash
    LaunchedEffect(file) { hasEyeVideos = withContext(Dispatchers.IO) { StereoVideoAlign.eyeVideosOf(file) != null } }
    @Suppress("NAME_SHADOWING") val tools = tools.copy(hasEyeVideos = hasEyeVideos, isAlignedVideo = isAlignedVideo(file))
    val submenus = ToolSubmenus(openSubmenu) { openSubmenu = if (openSubmenu == it) null else it }

    // Reported up so Main.kt's onPreviewKeyEvent stops hijacking Escape/Space/arrow keys/"A" as
    // app-wide shortcuts while any of the dialogs below is open (see ImageScreen's
    // onDialogShownChanged doc) - under "3D mode" they render in-scene rather than as a
    // separate native window, so those keys would otherwise never reach the dialog itself.
    val anyDialogOpen = showWarningCommentDialog || showWarningEraseDialog || showLegendDialog || showVideoAlignDialog || showStereoWindowDialog
    LaunchedEffect(anyDialogOpen) { onDialogOpenChanged(anyDialogOpen) }
    // Toggling the info panel closed (Shift/Ctrl) while a dialog is open removes InfoPanel from
    // composition without ever seeing anyDialogOpen go back to false - reset explicitly so
    // Main.kt doesn't keep passing keys through forever.
    DisposableEffect(Unit) { onDispose { onDialogOpenChanged(false) } }

    // Hidden (rather than left showing underneath) while a dialog is open: its icons/switches
    // still register real cursor3DClickTarget click targets, and since those targets are resolved
    // by the same registry the dialog's own buttons use, an icon happening to sit under/near the
    // dialog card could otherwise still catch a click meant for it.
    val panelHidden = anyDialogOpen || deletePromptShown
    if (!panelHidden && !stereo) {
        InfoPanelHalf(file, summary, contentFullWidth, offsetX = 0.dp, mode3D, onToggleFavorite, onWarningToggleRequest, { showLegendDialog = true }, tools, submenus, halfActions, actions.onDeleteRequest, showEditTools, bottomPadding, onWidthChanged)
    } else if (!panelHidden) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val halfWidth = maxWidth / 2
            // With 3D mode off (mode3D false), only the left half gets a copy, unshifted.
            val windowShift = LocalStereoWindowShift.current
            val shift = if (mode3D) halfWidth * (InfoPanelShiftPercent + windowShift) else 0.dp
            // Keeps the right half's copy, moved to the left, from crossing the midline.
            val inset = if (mode3D) -halfWidth * windowShift / 2 else 0.dp
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().weight(1f)) {
                    InfoPanelHalf(file, summary, contentFullWidth, offsetX = inset - shift / 2, mode3D, onToggleFavorite, onWarningToggleRequest, { showLegendDialog = true }, tools, submenus, halfActions, actions.onDeleteRequest, showEditTools, bottomPadding, onWidthChanged)
                }
                Box(Modifier.fillMaxSize().weight(1f)) {
                    if (mode3D) {
                        InfoPanelHalf(file, summary, contentFullWidth, offsetX = inset + shift / 2, mode3D, onToggleFavorite, onWarningToggleRequest, { showLegendDialog = true }, tools, submenus, halfActions, actions.onDeleteRequest, showEditTools, bottomPadding, onWidthChanged)
                    }
                }
            }
        }
    }

    if (showWarningCommentDialog) {
        StereoIssueCommentDialog(
            mode3D = mode3D,
            initialComment = summary?.desc?.warningComment ?: "",
            onDismiss = { showWarningCommentDialog = false },
            onConfirm = { comment ->
                showWarningCommentDialog = false
                onSetWarning(true, comment)
            },
        )
    }
    if (showWarningEraseDialog) {
        AdaptiveAlertDialog(
            mode3D = mode3D,
            onDismissRequest = { showWarningEraseDialog = false },
            title = { Text(stringResource(Res.string.dialog_title_warning)) },
            text = { Text(stringResource(Res.string.stereo_issue_warning_comment_will_be_erased)) },
            confirmButton = {
                val onClick = { showWarningEraseDialog = false; onSetWarning(false, "") }
                TextButton(onClick = onClick, modifier = Modifier.cursor3DClickTarget(onClick)) {
                    Text(stringResource(Res.string.ok))
                }
            },
            dismissButton = {
                val onClick = { showWarningEraseDialog = false }
                TextButton(onClick = onClick, modifier = Modifier.cursor3DClickTarget(onClick)) {
                    Text(stringResource(Res.string.cancel))
                }
            },
        )
    }
    if (showLegendDialog) {
        LegendTextDialog(
            mode3D = mode3D,
            initialText = summary?.comment ?: "",
            onDismiss = { showLegendDialog = false },
            onConfirm = { text ->
                showLegendDialog = false
                onSetLegend(text)
            },
        )
    }
    if (showStereoWindowDialog) {
        StereoWindowDialog(
            mode3D = mode3D,
            initialPercent = summary?.desc?.stereoWindowZPercent ?: 0.0,
            onDismiss = { showStereoWindowDialog = false },
            onConfirm = { percent ->
                showStereoWindowDialog = false
                onSetStereoWindowZPercent(percent)
            },
        )
    }
    if (showVideoAlignDialog) {
        VideoAlignOptionsDialog(
            mode3D = mode3D,
            options = tools.videoAlignOptions,
            onOptionsChange = actions.onVideoAlignOptionsChosen,
            progress = tools.videoAlignProgress,
            // During an alignment, Escape only closes the panel: the info panel then shows the progress.
            onDismiss = { showVideoAlignDialog = false },
            onStart = { actions.onStartVideoAlign { showVideoAlignDialog = false } },
            onCancelAlignment = actions.onCancelVideoAlign,
        )
    }
}

/** What the "Merge and align videos" button opens: the options shared with the Android app, in this app's kind of dialog. */
@Composable
private fun VideoAlignOptionsDialog(
    mode3D: Boolean,
    options: VideoAlignOptions,
    onOptionsChange: (VideoAlignOptions) -> Unit,
    progress: Float?,
    onDismiss: () -> Unit,
    onStart: () -> Unit,
    onCancelAlignment: () -> Unit,
) {
    val strings = VideoAlignOptionsStrings(
        firstFrame = stringResource(Res.string.video_align_first_frame_option),
        eachFrame = stringResource(Res.string.video_align_each_frame_option),
        aspectSection = stringResource(Res.string.video_align_aspect_section),
        aspectCurrent = stringResource(Res.string.video_align_aspect_current),
        heightSection = stringResource(Res.string.video_align_height_section),
        heightCurrent = stringResource(Res.string.video_align_height_current),
        halfWidth = stringResource(Res.string.video_align_half_width_option),
        start = stringResource(Res.string.video_align_start),
        cancel = stringResource(Res.string.cancel),
        progress = stringResource(Res.string.video_align_progress, "${((progress ?: 0f) * 100).toInt()}%"),
    )
    AdaptiveAlertDialog(
        mode3D = mode3D,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.video_align_button)) },
        text = {
            PortableVideoAlignOptionsPanel(
                options = options,
                onOptionsChange = onOptionsChange,
                onStart = onStart,
                onCancel = onDismiss,
                strings = strings,
                progress = progress,
                onCancelAlignment = onCancelAlignment,
                clickTarget = { onClick -> cursor3DClickTarget(onClick) },
            )
        },
        confirmButton = {}, // the panel has its own buttons
        dismissOnBackspace = true,
    )
}

/**
 * Confirmation before deleting [file], asked by the info panel's Delete button and by the Del key
 * (see Main.kt's deletePromptShown). Hosted next to InfoPanel rather than inside it, since the key
 * also works while the panel is closed.
 */
@Composable
fun DeletePhotoDialog(file: File, mode3D: Boolean, actions: PhotoToolActions, onDismiss: () -> Unit) {
    // A stereo video or an unedited stereo pair gets a choice (keep the left eye / keep the right eye /
    // delete completely) instead of a plain confirm, since discarding it loses a pair that was never
    // derived from anything else - an "_edited"/"_editedN" photo, by contrast, still has its raw
    // original elsewhere. See StereoDelete.
    val delete = remember(file) { stereoDeleteOf(file) }
    if (delete.keepableEyes.isNotEmpty()) {
        val isVideo = delete.kind == StereoDeleteKind.VIDEO
        AdaptiveAlertDialog(
            mode3D = mode3D,
            onDismissRequest = onDismiss,
            title = { Text(stringResource(if (isVideo) Res.string.delete_video_dialog_title else Res.string.delete_raw_dialog_title)) },
            text = { Text(stringResource(if (isVideo) Res.string.delete_video_dialog_message else Res.string.delete_raw_dialog_message)) },
            confirmButton = {
                // All the choices in one column, Cancel included, hence no dismissButton.
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (EyeSide.LEFT in delete.keepableEyes) {
                        DeleteChoiceButton(
                            stringResource(if (isVideo) Res.string.delete_keep_left_video_button else Res.string.delete_keep_left_button),
                            mode3D,
                        ) { onDismiss(); actions.onDeleteKeepingLeft() }
                    }
                    if (EyeSide.RIGHT in delete.keepableEyes) {
                        DeleteChoiceButton(
                            stringResource(if (isVideo) Res.string.delete_keep_right_video_button else Res.string.delete_keep_right_button),
                            mode3D,
                        ) { onDismiss(); actions.onDeleteKeepingRight() }
                    }
                    DeleteChoiceButton(
                        stringResource(if (delete.videos.size == 2) Res.string.delete_both_videos_button else Res.string.delete_completely_button),
                        mode3D,
                    ) { onDismiss(); actions.onDeleteCurrentImage() }
                    // The main button: the only choice that loses nothing.
                    Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().cursor3DClickTarget(onDismiss)) {
                        Text(stringResource(Res.string.cancel))
                    }
                }
            },
        )
    } else {
        val isVideo = isAlignedVideo(file)
        AdaptiveAlertDialog(
            mode3D = mode3D,
            onDismissRequest = onDismiss,
            title = { Text(stringResource(if (isVideo) Res.string.delete_video_dialog_title else Res.string.delete_confirm_dialog_title)) },
            text = { Text(stringResource(if (isVideo) Res.string.delete_confirm_video_dialog_message else Res.string.delete_confirm_dialog_message)) },
            confirmButton = {
                val onClick = { onDismiss(); actions.onDeleteCurrentImage() }
                TextButton(onClick = onClick, modifier = Modifier.cursor3DClickTarget(onClick)) {
                    Text(stringResource(Res.string.delete_button))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss, modifier = Modifier.cursor3DClickTarget(onDismiss)) {
                    Text(stringResource(Res.string.cancel))
                }
            },
        )
    }
}

/** One of [DeletePhotoDialog]'s deleting choices: full width, outlined, unlike its filled Cancel button. */
@Composable
private fun DeleteChoiceButton(label: String, mode3D: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().cursor3DClickTarget(onClick),
        // Thicker under "3D mode", where shrinkHorizontally halves the width of the vertical edges.
        border = BorderStroke(if (mode3D) 2.dp else 1.dp, MaterialTheme.colorScheme.primary),
    ) {
        Text(label, textAlign = TextAlign.Center)
    }
}

@Composable
private fun StereoIssueCommentDialog(mode3D: Boolean, initialComment: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var fieldValue by remember(initialComment) { mutableStateOf(TextFieldValue(initialComment)) }
    // Ticked once here, not inside the text() slot below, so both stereo halves - which each
    // invoke that slot independently, see Stereo3DAlertDialog - read the exact same blink phase
    // instead of drifting apart (see StereoBlinkingCaretTextField's doc).
    var caretVisible by remember { mutableStateOf(true) }
    LaunchedEffect(mode3D) {
        if (!mode3D) return@LaunchedEffect
        while (true) {
            delay(500)
            caretVisible = !caretVisible
        }
    }
    AdaptiveAlertDialog(
        mode3D = mode3D,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.stereo_issue_warning_comment_title)) },
        text = {
            // Auto-focused on appear rather than requiring a click - see Stereo3DAlertDialogHalf's
            // doc: under "3D mode" a real click/focus gesture can't reliably reach this
            // TextField (Stereo3DCursorHost consumes pointer events for the registry-routed model
            // every other overlay control uses), so typing has to work without one.
            val focusRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) { focusRequester.requestFocus() }
            if (mode3D) {
                // A plain TextField here would only ever show a caret in whichever of the two
                // duplicated halves happens to end up with real focus - see
                // StereoBlinkingCaretTextField's doc.
                StereoBlinkingCaretTextField(
                    value = fieldValue,
                    onValueChange = { fieldValue = it },
                    caretVisible = caretVisible,
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    textStyle = LocalTextStyle.current.copy(color = Color.Black, fontSize = ShrunkControlsFontSize),
                    placeholder = {
                        Text(stringResource(Res.string.stereo_issue_warning_comment_hint), color = Color.Black.copy(alpha = 0.6f), fontSize = ShrunkControlsFontSize)
                    },
                )
            } else {
                // The dialog card sets LocalTextStyle's color to white (see Stereo3DAlertDialogHalf)
                // for its title/labels against the dark card background, but TextField's own input
                // area is a light field regardless of that surrounding color. TextFieldDefaults.colors
                // alone can't fix this: Material3's TextField resolves its text/placeholder color via
                // `textStyle.color.takeOrElse { colorsParam }`, and since the ambient LocalTextStyle
                // already carries an explicit (non-Unspecified) white color, that wins over the colors
                // param every time - so LocalTextStyle itself has to be overridden here too.
                CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(color = Color.Black)) {
                    TextField(
                        value = fieldValue,
                        onValueChange = { fieldValue = it },
                        placeholder = { Text(stringResource(Res.string.stereo_issue_warning_comment_hint)) },
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                        colors = TextFieldDefaults.colors(
                            focusedTextColor = Color.Black,
                            unfocusedTextColor = Color.Black,
                            focusedPlaceholderColor = Color.Black,
                            unfocusedPlaceholderColor = Color.Black,
                        ),
                    )
                }
            }
        },
        confirmButton = {
            val onClick = { onConfirm(fieldValue.text.trim()) }
            val buttonFontSize = if (mode3D) ShrunkControlsFontSize else TextUnit.Unspecified
            TextButton(onClick = onClick, modifier = Modifier.cursor3DClickTarget(onClick)) { Text(stringResource(Res.string.ok), fontSize = buttonFontSize) }
        },
        dismissButton = {
            val buttonFontSize = if (mode3D) ShrunkControlsFontSize else TextUnit.Unspecified
            TextButton(onClick = onDismiss, modifier = Modifier.cursor3DClickTarget(onDismiss)) { Text(stringResource(Res.string.cancel), fontSize = buttonFontSize) }
        },
    )
}

private val StereoWindowZPercentRegex = Regex("-?\\d{0,2}([.,]\\d{0,2})?")

/** The Desc3d.stereoWindowZPercent typed by the user, with a point or a comma; null if it isn't a number from -10 to 0 with at most 2 decimals. */
internal fun parseStereoWindowZPercent(text: String): Double? {
    val number = text.trim().removeSuffix("%").trim()
    if (!StereoWindowZPercentRegex.matches(number)) return null
    val percent = number.replace(',', '.').toDoubleOrNull() ?: return null
    return if (percent in Desc3d.MIN_STEREO_WINDOW_Z_PERCENT..0.0) Desc3d.validStereoWindowZPercent(percent) else null
}

/** What the "Set the stereoscopic window" button opens: asks for the depth of the whole photo (see Desc3d.stereoWindowZPercent). */
@Composable
private fun StereoWindowDialog(mode3D: Boolean, initialPercent: Double, onDismiss: () -> Unit, onConfirm: (Double) -> Unit) {
    // Selected, so that typing replaces it.
    var fieldValue by remember {
        val text = "%.2f".format(initialPercent)
        mutableStateOf(TextFieldValue(text, TextRange(0, text.length)))
    }
    val percent = parseStereoWindowZPercent(fieldValue.text)
    val confirm = { if (percent != null) onConfirm(percent) }
    // Shared by both stereo halves, see StereoIssueCommentDialog.
    var caretVisible by remember { mutableStateOf(true) }
    LaunchedEffect(mode3D) {
        if (!mode3D) return@LaunchedEffect
        while (true) {
            delay(500)
            caretVisible = !caretVisible
        }
    }
    AdaptiveAlertDialog(
        mode3D = mode3D,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.stereo_window_dialog_title)) },
        text = {
            val focusRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) { focusRequester.requestFocus() }
            val fieldModifier = Modifier.fillMaxWidth().focusRequester(focusRequester).onPreviewKeyEvent {
                val isEnter = it.key == Key.Enter || it.key == Key.NumPadEnter
                if (isEnter && it.type == KeyEventType.KeyDown) confirm()
                isEnter
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(Res.string.stereo_window_dialog_message))
                if (mode3D) {
                    StereoBlinkingCaretTextField(
                        value = fieldValue,
                        onValueChange = { fieldValue = it },
                        caretVisible = caretVisible,
                        modifier = fieldModifier,
                        textStyle = LocalTextStyle.current.copy(color = Color.Black, fontSize = ShrunkControlsFontSize),
                    )
                } else {
                    TextField(
                        value = fieldValue,
                        onValueChange = { fieldValue = it },
                        suffix = { Text("%") },
                        singleLine = true,
                        isError = percent == null,
                        modifier = fieldModifier,
                    )
                }
                if (percent == null) Text(stringResource(Res.string.stereo_window_invalid_value), color = WarningColor)
            }
        },
        confirmButton = {
            TextButton(
                onClick = confirm,
                enabled = percent != null,
                // The default one is dark, for a light background.
                colors = if (mode3D) ButtonDefaults.textButtonColors(disabledContentColor = Color.White.copy(alpha = 0.5f)) else ButtonDefaults.textButtonColors(),
                modifier = Modifier.cursor3DClickTarget(confirm),
            ) { Text(stringResource(Res.string.ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.cursor3DClickTarget(onDismiss)) { Text(stringResource(Res.string.cancel)) }
        },
    )
}

/** Copies [text] to the system clipboard; never throws (the clipboard can be locked by another app). */
private fun copyTextToClipboard(text: String) {
    try {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    } catch (_: Exception) {
        // IllegalStateException when another app holds the clipboard - not worth crashing the dialog.
    }
}

@Composable
private fun LegendTextDialog(mode3D: Boolean, initialText: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var fieldValue by remember(initialText) { mutableStateOf(TextFieldValue(initialText)) }
    // Hoisted outside the text() slot (like fieldValue/caretVisible) so both stereo halves show the
    // same checkbox state. Ticked by default, every time the dialog opens.
    var copyToClipboard by remember { mutableStateOf(true) }
    // See StereoIssueCommentDialog's matching comment.
    var caretVisible by remember { mutableStateOf(true) }
    LaunchedEffect(mode3D) {
        if (!mode3D) return@LaunchedEffect
        while (true) {
            delay(500)
            caretVisible = !caretVisible
        }
    }
    AdaptiveAlertDialog(
        mode3D = mode3D,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.enter_the_picture_legend)) },
        text = {
            // See StereoIssueCommentDialog's matching comment.
            val focusRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) { focusRequester.requestFocus() }
            val fontSize = if (mode3D) ShrunkControlsFontSize else TextUnit.Unspecified
            Column(Modifier.fillMaxWidth()) {
                if (mode3D) {
                    StereoBlinkingCaretTextField(
                        value = fieldValue,
                        onValueChange = { fieldValue = it },
                        caretVisible = caretVisible,
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                        textStyle = LocalTextStyle.current.copy(color = Color.Black, fontSize = ShrunkControlsFontSize),
                        minLines = 2,
                    )
                } else {
                    CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(color = Color.Black)) {
                        TextField(
                            value = fieldValue,
                            onValueChange = { fieldValue = it },
                            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                            minLines = 2,
                            maxLines = 2,
                            colors = TextFieldDefaults.colors(focusedTextColor = Color.Black, unfocusedTextColor = Color.Black),
                        )
                    }
                }
                val toggleCopy = { copyToClipboard = !copyToClipboard }
                Row(
                    Modifier
                        .padding(top = 8.dp)
                        .fillMaxWidth()
                        // Native path (plain AlertDialog window, "3D mode" off) ...
                        .toggleable(value = copyToClipboard, role = Role.Checkbox, onValueChange = { copyToClipboard = it })
                        // ... and the 3D-cursor path (Stereo3DCursorHost consumes the native one).
                        .cursor3DClickTarget(toggleCopy),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = copyToClipboard,
                        onCheckedChange = null,
                        colors = if (mode3D) CheckboxDefaults.colors(uncheckedColor = Color.White) else CheckboxDefaults.colors(),
                    )
                    Text(
                        stringResource(Res.string.legend_copy_to_clipboard),
                        modifier = Modifier.padding(start = 8.dp),
                        fontSize = fontSize,
                    )
                }
            }
        },
        confirmButton = {
            val onClick = {
                val text = fieldValue.text.trim()
                if (copyToClipboard && text.isNotEmpty()) copyTextToClipboard(text)
                onConfirm(text)
            }
            val buttonFontSize = if (mode3D) ShrunkControlsFontSize else TextUnit.Unspecified
            TextButton(onClick = onClick, modifier = Modifier.cursor3DClickTarget(onClick)) { Text(stringResource(Res.string.ok), fontSize = buttonFontSize) }
        },
        dismissButton = {
            val buttonFontSize = if (mode3D) ShrunkControlsFontSize else TextUnit.Unspecified
            TextButton(onClick = onDismiss, modifier = Modifier.cursor3DClickTarget(onDismiss)) { Text(stringResource(Res.string.cancel), fontSize = buttonFontSize) }
        },
    )
}

@Composable
private fun InfoPanelHalf(
    file: File,
    summary: Exif3dSummary?,
    contentFullWidth: Boolean,
    offsetX: Dp,
    mode3D: Boolean,
    onToggleFavorite: () -> Unit,
    onWarningToggleRequest: (Boolean) -> Unit,
    onLegendClick: () -> Unit,
    tools: PhotoToolsUiState,
    submenus: ToolSubmenus,
    actions: PhotoToolActions,
    onDeleteRequest: () -> Unit,
    showEditTools: Boolean,
    bottomPadding: Dp,
    onWidthChanged: (Dp) -> Unit,
) {
    val density = LocalDensity.current
    Box(
        modifier = Modifier.fillMaxSize().padding(start = InfoPanelMargin, bottom = bottomPadding).offset(x = offsetX),
        contentAlignment = Alignment.BottomStart,
    ) {
        Box(
            modifier = Modifier
                .onSizeChanged {
                    // Not the spinner's: the controls of a video would jump at each file.
                    if (summary != null) onWidthChanged(with(density) { it.width.toDp() } * (if (mode3D) Mode3DScaleX else 1f))
                }
                .shrinkHorizontally(mode3D, TransformOrigin(0f, 1f))
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black.copy(alpha = 0.5f))
                .padding(12.dp)
                .cursor3DDepthTarget(InfoPanelShiftPercent),
        ) {
            if (summary == null) {
                CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
                return@Box
            }
            // IntrinsicSize.Max + every card's fillMaxWidth: the info cards, the action buttons card
            // and the file-name card all share the widest one's width, stacking as one tidy column.
            BoldTextIn3D(mode3D) {
                Column(Modifier.width(IntrinsicSize.Max)) {
                    // Hidden while cropping, spotting stereo issues, manually aligning (either
                    // variant), or reviewing a pending auto-align/correct-zoom preview: the panel then
                    // only needs to show Cancel/Save (see AlignButtonsRow below) - the favorite/warning/
                    // legend icons, 3D info, comment and copyright are just noise while the user is
                    // focused on the rectangle/nudge/points/preview, and this row is width-constrained
                    // to half the screen (see Exif3dInfoPanel's BoxWithConstraints) so dropping it also
                    // gives AlignButtonsRow more room.
                    if (!tools.anyToolActive) {
                        InfoPanelContent(summary, contentFullWidth, onToggleFavorite, onWarningToggleRequest, onLegendClick)
                    }
                    if (showEditTools) {
                        // Same card treatment as the info sections above (see InfoCard), so the action
                        // buttons read as their own block, separate from the photo's metadata.
                        InfoCard(Modifier.padding(top = 8.dp).fillMaxWidth()) {
                            AlignButtonsRow(mode3D, tools, submenus, actions, onDeleteRequest)
                        }
                    }
                    InfoCard(Modifier.padding(top = 8.dp).fillMaxWidth()) { ShadowedText(file.name) }
                }
            }
        }
    }
}

/** AlignButtonsRow's dropdown buttons. */
private enum class ToolSubmenu { AUTO_ALIGN, MANUAL_ALIGN, COPY, COLOR_MATCH }

/** Which of AlignButtonsRow's dropdowns is open ([open], null = none) and how to toggle one, hoisted in InfoPanel. */
private data class ToolSubmenus(
    val open: ToolSubmenu?,
    val onToggle: (ToolSubmenu) -> Unit,
)

@Composable
private fun AlignButtonsRow(
    mode3D: Boolean,
    tools: PhotoToolsUiState,
    submenus: ToolSubmenus,
    actions: PhotoToolActions,
    onDeleteRequest: () -> Unit,
) = with(actions) {
    val (hasAlignedPreview, isAligning, manualAlignMode, hasManualOffset, cropMode, hasCropRect,
        spotIssuesMode, hasSpotIssueRects, clickAlignMode, hasClickAlignPoints) = tools
    val copyFromImageMode = tools.copyFromImageMode
    val hasCopyPainting = tools.hasCopyPainting
    val openSubmenu = submenus.open
    val autoAlignSubmenuExpanded = openSubmenu == ToolSubmenu.AUTO_ALIGN
    val manualAlignSubmenuExpanded = openSubmenu == ToolSubmenu.MANUAL_ALIGN
    val copySubmenuExpanded = openSubmenu == ToolSubmenu.COPY
    val onAutoAlignSubmenuToggle = { submenus.onToggle(ToolSubmenu.AUTO_ALIGN) }
    val onManualAlignSubmenuToggle = { submenus.onToggle(ToolSubmenu.MANUAL_ALIGN) }
    val onCopySubmenuToggle = { submenus.onToggle(ToolSubmenu.COPY) }
    val colorMatchSubmenuExpanded = openSubmenu == ToolSubmenu.COLOR_MATCH
    val onColorMatchSubmenuToggle = { submenus.onToggle(ToolSubmenu.COLOR_MATCH) }
    // Material3's default disabled Button colors (a low-alpha tint of MaterialTheme's onSurface,
    // meant for a light/dark *theme surface* background) go nearly invisible against this panel's
    // own Color.Black.copy(alpha = 0.5f) background - MaterialTheme here is the default light
    // scheme, so disabled text ends up dark-on-dark. Every Button below gets this override instead,
    // so a disabled Save/Cancel/etc. still reads as clearly present (dim, but visible), matching
    // "greyed out, not hidden" for every tool's Save button while nothing's been drawn/moved yet.
    val panelButtonColors = ButtonDefaults.buttonColors(
        disabledContainerColor = Color.White.copy(alpha = 0.15f),
        disabledContentColor = Color.White.copy(alpha = 0.6f),
    )
    // Red container so the destructive delete tool doesn't read as just another align/crop action -
    // same "greyed out, not hidden" disabled treatment as panelButtonColors while a task is running.
    val deleteButtonColors = ButtonDefaults.buttonColors(
        containerColor = Color(0xFFB71C1C),
        contentColor = Color.White,
        disabledContainerColor = Color.White.copy(alpha = 0.15f),
        disabledContentColor = Color.White.copy(alpha = 0.6f),
    )
    val buttonFontSize = if (mode3D) ShrunkControlsFontSize else TextUnit.Unspecified
    // Tracked so ManualAlignSubmenuPanel can be widened to at least this, rather than only ever
    // hugging its own (often narrower) row text - see its doc.
    val density = LocalDensity.current
    var autoAlignButtonWidth by remember { mutableStateOf(0.dp) }
    var manualAlignButtonWidth by remember { mutableStateOf(0.dp) }
    var copyButtonWidth by remember { mutableStateOf(0.dp) }
    var colorMatchButtonWidth by remember { mutableStateOf(0.dp) }
    // The "no tool active" buttons (Auto Align/Correct Zoom/Manual Align/Crop/Spot stereo
    // issues/Delete) all additionally hide while a dropdown ("Auto Align", "Manual Align", "Copy
    // from image") is expanded - the row would otherwise show a confusing mix of the submenu's own
    // two choices sitting alongside a handful of unrelated buttons, all styled identically. The open
    // dropdown's own toggle button stays visible so the user can click it again to collapse. They also hide
    // once [hasAlignedPreview] is true (an auto-align/correct-zoom result is pending review) -
    // that state gets its own Cancel/Save pair below, same "only the two relevant buttons" idiom as
    // clickAlignMode/cropMode/spotIssuesMode/manualAlignMode.
    val noToolActive = !manualAlignMode && !cropMode && !spotIssuesMode && !clickAlignMode && !copyFromImageMode && !hasAlignedPreview
    val hideOtherButtons = noToolActive && openSubmenu == null
    // A dropdown's toggle button shows while no tool is active and no *other* dropdown is open.
    fun showsSubmenuButton(submenu: ToolSubmenu) = noToolActive && (openSubmenu == null || openSubmenu == submenu) && tools.canEdit
    // Gates the buttons that start an edit tool (not Delete) - see PhotoToolsUiState.photoUnreadable.
    // The first frames of a stereo video only get "Merge and align videos" and Delete: the other tools would edit this photo,
    // not the video.
    val showEditToolButtons = hideOtherButtons && tools.canEdit
    Column {
        // FlowRow (not Row) + widthIn(max = ...) so this wraps onto multiple lines instead of
        // overflowing/clipping past the panel's edge - there are up to 6 buttons in the "no tool
        // active" state (Auto Align/Correct Zoom/Manual Align/Crop/Spot stereo issues/Delete), too
        // many to fit on one line within the half-screen-constrained panel (see Exif3dInfoPanel's
        // BoxWithConstraints). Item-to-item spacing (both within and between lines) comes from
        // horizontalArrangement/verticalArrangement, so the individual Spacer(8.dp) calls the old
        // single-Row layout needed between buttons are gone.
        FlowRow(
            modifier = Modifier.padding(vertical = 4.dp).widthIn(max = 340.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // First frames of a stereo video: opens the options panel, which makes the side-by-side video from the left and right ones, in the
            // background (one at a time), see AppViewModel.performVideoAlign.
            if (tools.hasEyeVideos && hideOtherButtons && tools.videoAlignProgress == null) {
                Button(
                    onClick = onAlignVideo,
                    colors = panelButtonColors,
                    modifier = Modifier.focusProperties { canFocus = false }.cursor3DClickTarget(onAlignVideo),
                ) {
                    Text(stringResource(Res.string.video_align_button), fontSize = buttonFontSize)
                }
            }
            // canFocus = false for the same reason as the favorite icon above: this HUD can be
            // toggled closed by pressing Shift/Ctrl again, so a click stealing keyboard focus would
            // break Escape/arrow key handling on Main.kt's root Box as soon as it does.
            // "Auto Align" is a dropdown of two algorithms (vertical-only SPM-like vs. homography) -
            // same affordance as "Manual Align" below. Disabled for the whole duration of a running
            // auto-align/correct-zoom/save task (see AppViewModel.isAligning) so a click can't
            // re-trigger or overlap it.
            if (showsSubmenuButton(ToolSubmenu.AUTO_ALIGN)) {
                Button(
                    onClick = onAutoAlignSubmenuToggle,
                    enabled = !isAligning,
                    colors = panelButtonColors,
                    modifier = Modifier.focusProperties { canFocus = false }
                        .cursor3DClickTarget { if (!isAligning) onAutoAlignSubmenuToggle() }
                        .onSizeChanged { autoAlignButtonWidth = with(density) { it.width.toDp() } },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(Res.string.align_auto_align_button), fontSize = buttonFontSize)
                        Icon(
                            imageVector = if (autoAlignSubmenuExpanded) Icons.Filled.ArrowDropUp else Icons.Filled.ArrowDropDown,
                            contentDescription = null,
                        )
                    }
                }
            }
            if (showEditToolButtons) {
                Button(
                    onClick = onCorrectZoom,
                    enabled = !isAligning,
                    colors = panelButtonColors,
                    modifier = Modifier.focusProperties { canFocus = false }
                        .cursor3DClickTarget { if (!isAligning) onCorrectZoom() },
                ) {
                    Text(stringResource(Res.string.align_correct_zoom_button), fontSize = buttonFontSize)
                }
            }
            // "Manual Align" opens a real dropdown menu (see SettingsMenuPanel below) of two
            // choices - keyboard nudge vs. click matching points (see ClickAlign.kt) - rather than
            // starting a tool directly. The chevron (flipped while open) is the same "this expands"
            // affordance a standard dropdown uses, so it doesn't read as just another action button.
            if (showsSubmenuButton(ToolSubmenu.MANUAL_ALIGN)) {
                Button(
                    onClick = onManualAlignSubmenuToggle,
                    enabled = !isAligning,
                    colors = panelButtonColors,
                    modifier = Modifier.focusProperties { canFocus = false }
                        .cursor3DClickTarget { if (!isAligning) onManualAlignSubmenuToggle() }
                        .onSizeChanged { manualAlignButtonWidth = with(density) { it.width.toDp() } },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(Res.string.align_manual_align_button), fontSize = buttonFontSize)
                        Icon(
                            imageVector = if (manualAlignSubmenuExpanded) Icons.Filled.ArrowDropUp else Icons.Filled.ArrowDropDown,
                            contentDescription = null,
                        )
                    }
                }
            }
        // Cancel/Save pair for a pending auto-align/correct-zoom preview - unlike every other tool's
        // pair, there's no in-progress drawing/nudging phase to gate Save on: by the time
        // [hasAlignedPreview] is true a full result already exists, so Save is enabled as soon as
        // it appears (only [isAligning] - a save already running - disables it). The button itself
        // doesn't render at all beforehand (see [hideOtherButtons]'s doc), matching "hidden, not
        // disabled" instead of the old always-visible-but-disabled Save button.
        if (hasAlignedPreview) {
            Button(
                onClick = onCancelAligned,
                enabled = !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (!isAligning) onCancelAligned() },
            ) {
                Text(stringResource(Res.string.cancel), fontSize = buttonFontSize)
            }
            Button(
                onClick = onSaveAligned,
                enabled = !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (!isAligning) onSaveAligned() },
            ) {
                Text(stringResource(Res.string.align_save_button), fontSize = buttonFontSize)
            }
        }
        // Cancel/Save pair for the in-progress manual nudge - arrow keys move the right half while
        // this is up (see Main.kt's onPreviewKeyEvent); Save is only enabled once something has
        // actually moved, so an accidental click can't write out an identical duplicate file.
        if (manualAlignMode) {
            Button(
                onClick = onCancelManualAlign,
                enabled = !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (!isAligning) onCancelManualAlign() },
            ) {
                Text(stringResource(Res.string.cancel), fontSize = buttonFontSize)
            }
            Button(
                onClick = onSaveManualAlign,
                enabled = hasManualOffset && !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (hasManualOffset && !isAligning) onSaveManualAlign() },
            ) {
                Text(stringResource(Res.string.align_save_button), fontSize = buttonFontSize)
            }
        }
        // Cancel/Save pair for the click-matching-points variant - Save is only enabled once both
        // eye-halves have a recorded point (see PhotoToolsState.clickAlignLeftPoint/RightPoint),
        // same "nothing to commit yet" gating as the other tools' pairs.
        if (clickAlignMode) {
            Button(
                onClick = onCancelClickAlign,
                enabled = !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (!isAligning) onCancelClickAlign() },
            ) {
                Text(stringResource(Res.string.cancel), fontSize = buttonFontSize)
            }
            Button(
                onClick = onSaveClickAlign,
                enabled = hasClickAlignPoints && !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (hasClickAlignPoints && !isAligning) onSaveClickAlign() },
            ) {
                Text(stringResource(Res.string.align_save_button), fontSize = buttonFontSize)
            }
        }
        if (showEditToolButtons) {
            Button(
                onClick = onStartCrop,
                enabled = !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (!isAligning) onStartCrop() },
            ) {
                Text(stringResource(Res.string.crop_button), fontSize = buttonFontSize)
            }
        }
        // Cancel/Save pair for the crop tool (its preview button is in CropRatioPicker) - Save is only enabled once a rectangle has actually
        // been drawn (see PhotoToolsState.cropRect), same "nothing to commit yet" gating as the
        // manual-align pair above.
        if (cropMode) {
            Button(
                onClick = onCancelCrop,
                enabled = !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (!isAligning) onCancelCrop() },
            ) {
                Text(stringResource(Res.string.cancel), fontSize = buttonFontSize)
            }
            Button(
                onClick = onSaveCrop,
                enabled = hasCropRect && !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (hasCropRect && !isAligning) onSaveCrop() },
            ) {
                Text(stringResource(Res.string.align_save_button), fontSize = buttonFontSize)
            }
        }
        // "Copy from image" opens its own dropdown (left to right / right to left), same affordance
        // and same "other buttons hide while it's open" behavior as "Manual Align" above.
        if (showsSubmenuButton(ToolSubmenu.COPY)) {
            Button(
                onClick = onCopySubmenuToggle,
                enabled = !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (!isAligning) onCopySubmenuToggle() }
                    .onSizeChanged { copyButtonWidth = with(density) { it.width.toDp() } },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.copy_from_image_button), fontSize = buttonFontSize)
                    Icon(
                        imageVector = if (copySubmenuExpanded) Icons.Filled.ArrowDropUp else Icons.Filled.ArrowDropDown,
                        contentDescription = null,
                    )
                }
            }
        }
        // Cancel/Save pair for "Copy from image" - Save is only enabled once something has been
        // painted (see PhotoToolsState.copyMask), same "nothing to commit yet" gating as the others.
        if (copyFromImageMode) {
            Button(
                onClick = onCancelCopyFromImage,
                enabled = !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (!isAligning) onCancelCopyFromImage() },
            ) {
                Text(stringResource(Res.string.cancel), fontSize = buttonFontSize)
            }
            Button(
                onClick = onSaveCopyFromImage,
                enabled = hasCopyPainting && !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (hasCopyPainting && !isAligning) onSaveCopyFromImage() },
            ) {
                Text(stringResource(Res.string.align_save_button), fontSize = buttonFontSize)
            }
        }
        // "Match colors" opens its own dropdown (which eye's colors to keep), same affordance as
        // "Copy from image" above. Its result is a pending preview, reviewed with the auto-align
        // preview's Cancel/Save pair (hasAlignedPreview).
        if (showsSubmenuButton(ToolSubmenu.COLOR_MATCH)) {
            Button(
                onClick = onColorMatchSubmenuToggle,
                enabled = !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (!isAligning) onColorMatchSubmenuToggle() }
                    .onSizeChanged { colorMatchButtonWidth = with(density) { it.width.toDp() } },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.color_match_button), fontSize = buttonFontSize)
                    Icon(
                        imageVector = if (colorMatchSubmenuExpanded) Icons.Filled.ArrowDropUp else Icons.Filled.ArrowDropDown,
                        contentDescription = null,
                    )
                }
            }
        }
        if (showEditToolButtons) {
            Button(
                onClick = onStartSpotIssues,
                enabled = !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (!isAligning) onStartSpotIssues() },
            ) {
                Text(stringResource(Res.string.spot_stereo_issues_button), fontSize = buttonFontSize)
            }
            Button(
                onClick = onSetStereoWindow,
                enabled = !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (!isAligning) onSetStereoWindow() },
            ) {
                Text(stringResource(Res.string.stereo_window_button), fontSize = buttonFontSize)
            }
        }
        // Cancel/Save pair for "Spot stereo issues" - Save is only enabled once at least one
        // rectangle has been drawn (see PhotoToolsState.spotIssueRects), same "nothing to commit yet"
        // gating as the crop/manual-align pairs above. Unlike the crop tool's
        // single rectangle, further ones can be drawn after each.
        if (spotIssuesMode) {
            Button(
                onClick = onCancelSpotIssues,
                enabled = !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (!isAligning) onCancelSpotIssues() },
            ) {
                Text(stringResource(Res.string.cancel), fontSize = buttonFontSize)
            }
            Button(
                onClick = onSaveSpotIssues,
                enabled = hasSpotIssueRects && !isAligning,
                colors = panelButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (hasSpotIssueRects && !isAligning) onSaveSpotIssues() },
            ) {
                Text(stringResource(Res.string.align_save_button), fontSize = buttonFontSize)
            }
        }
        if (hideOtherButtons) {
            Button(
                onClick = onDeleteRequest,
                enabled = !isAligning,
                colors = deleteButtonColors,
                modifier = Modifier.focusProperties { canFocus = false }
                    .cursor3DClickTarget { if (!isAligning) onDeleteRequest() },
            ) {
                Text(stringResource(Res.string.delete_button), fontSize = buttonFontSize)
            }
        }
        if (isAligning) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
        }
        }
        // The real dropdown itself - see ManualAlignSubmenuPanel's doc for why this doesn't just
        // reuse SettingsMenuPanel/SettingsMenuItemRow verbatim. Rendered right below the FlowRow
        // (outside it) so it's never subject to FlowRow's own line-wrapping.
        val videoAlignProgress = tools.videoAlignProgress
        if (videoAlignProgress != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(Res.string.video_align_progress, "${(videoAlignProgress * 100).toInt()}%"),
                    color = Color.White,
                    fontSize = buttonFontSize,
                )
                Button(
                    onClick = onCancelVideoAlign,
                    colors = panelButtonColors,
                    modifier = Modifier.focusProperties { canFocus = false }.cursor3DClickTarget(onCancelVideoAlign),
                ) {
                    Text(stringResource(Res.string.cancel), fontSize = buttonFontSize)
                }
            }
        }
        if (autoAlignSubmenuExpanded) {
            ManualAlignSubmenuPanel(autoAlignButtonWidth) {
                ManualAlignSubmenuRow(stringResource(Res.string.align_auto_align_vertical_option), mode3D) {
                    if (!isAligning) onAutoAlign(AlignKind.VERTICAL)
                }
                ManualAlignSubmenuRow(stringResource(Res.string.align_auto_align_homography_option), mode3D) {
                    if (!isAligning) onAutoAlign(AlignKind.HOMOGRAPHY)
                }
            }
        }
        if (manualAlignSubmenuExpanded) {
            ManualAlignSubmenuPanel(manualAlignButtonWidth) {
                ManualAlignSubmenuRow(stringResource(Res.string.align_manual_align_keyboard_option), mode3D) {
                    onStartManualAlign()
                }
                ManualAlignSubmenuRow(stringResource(Res.string.align_manual_align_click_option), mode3D) {
                    onStartClickAlign()
                }
            }
        }
        if (copySubmenuExpanded) {
            ManualAlignSubmenuPanel(copyButtonWidth) {
                ManualAlignSubmenuRow(stringResource(Res.string.copy_from_image_left_to_right_option), mode3D) {
                    onStartCopyFromImage(CopyDirection.LEFT_TO_RIGHT)
                }
                ManualAlignSubmenuRow(stringResource(Res.string.copy_from_image_right_to_left_option), mode3D) {
                    onStartCopyFromImage(CopyDirection.RIGHT_TO_LEFT)
                }
            }
        }
        if (colorMatchSubmenuExpanded) {
            ManualAlignSubmenuPanel(colorMatchButtonWidth) {
                ManualAlignSubmenuRow(stringResource(Res.string.color_match_right_to_left_option), mode3D, leadingIcon = { ColorMatchIcon(ColorMatchReference.LEFT) }) {
                    if (!isAligning) onMatchColors(ColorMatchReference.LEFT)
                }
                ManualAlignSubmenuRow(stringResource(Res.string.color_match_left_to_right_option), mode3D, leadingIcon = { ColorMatchIcon(ColorMatchReference.RIGHT) }) {
                    if (!isAligning) onMatchColors(ColorMatchReference.RIGHT)
                }
            }
        }
    }
}

// Deliberately a different color (not the same 50%-black every other panel/dialog in this app
// uses) plus a visible border, rather than just reusing SettingsMenuPanel's exact look - the user
// found the plain-button version of this submenu hard to tell apart from AlignButtonsRow's other
// buttons, so this panel needs to visibly read as "a distinct floating menu", not blend in.
private val ManualAlignSubmenuBackgroundColor = Color(0xFF263238).copy(alpha = 0.92f)
private val ManualAlignSubmenuBorderColor = Color.White.copy(alpha = 0.45f)
private val ManualAlignSubmenuFontSize = 18.sp
private val ManualAlignSubmenuShrunkFontSize = 22.sp

/**
 * The "Manual Align" dropdown's own panel chrome - same rounded/cursor3DDepthTarget shape as
 * [SettingsMenuPanel], but with [ManualAlignSubmenuBackgroundColor]/a border instead of that
 * panel's plain 50%-black, so it's visually unmistakable as a separate menu rather than more of
 * AlignButtonsRow's buttons.
 *
 * Unlike [SettingsMenuPanel] (its own independent per-half overlay, pinned flat at 0%), this panel
 * is nested inside [InfoPanelHalf], so it inherits that panel's own [InfoPanelShiftPercent] depth
 * rather than sitting at its own - [cursor3DDepthTarget] below is registered at that same
 * [InfoPanelShiftPercent], not a separate value, so the cursor doesn't snap to a different depth
 * than the menu it's actually hovering.
 *
 * Sized via a custom [Layout] rather than a plain `Column.width(IntrinsicSize.Max)`
 * (SettingsMenuPanel's approach): width is `max(minWidth, widest row's own natural width)`, not
 * just the latter - so the dropdown reads as clearly anchored under the "Manual Align" button it
 * opens from instead of shrinking narrower than it, however short the option labels are.
 * `IntrinsicSize.Max` always sizes to exactly the content's intrinsic width, discarding any outer
 * `widthIn(min = ...)`, so that combination can't express "at least X, else wrap content" here.
 *
 * No `shrinkHorizontally` call of its own (unlike [SettingsMenuPanel], which needs one): this panel
 * is nested inside [InfoPanelHalf]'s own already-`shrinkHorizontally`-wrapped Box, so it inherits
 * that squeeze already - adding a second one here would compound to a 0.25x scale instead of 0.5x,
 * reading as visibly narrower than the "Manual Align" button (which only inherits the single
 * ancestor squeeze) under "3D mode".
 */
@Composable
private fun ManualAlignSubmenuPanel(minWidth: Dp, content: @Composable () -> Unit) {
    Layout(
        content = content,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(ManualAlignSubmenuBackgroundColor)
            .border(1.5.dp, ManualAlignSubmenuBorderColor, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .focusProperties { canFocus = false }
            .cursor3DDepthTarget(InfoPanelShiftPercent),
    ) { measurables, constraints ->
        val naturalWidth = measurables.maxOf { it.maxIntrinsicWidth(constraints.maxHeight) }
        val targetWidth = maxOf(naturalWidth, minWidth.roundToPx()).coerceAtMost(constraints.maxWidth)
        val rowConstraints = Constraints.fixedWidth(targetWidth)
        val placeables = measurables.map { it.measure(rowConstraints) }
        val totalHeight = placeables.sumOf { it.height }
        layout(targetWidth, totalHeight) {
            var y = 0
            placeables.forEach { placeable ->
                placeable.placeRelative(0, y)
                y += placeable.height
            }
        }
    }
}

/**
 * One clickable row inside [ManualAlignSubmenuPanel] - bold and bigger than
 * [SettingsMenuItemRow]'s plain text, per the same "make it unmistakably a menu" rationale.
 *
 * Deliberately no `fillMaxWidth()` here: [ManualAlignSubmenuPanel]'s own [Layout] already measures
 * this Row with a tight (fixed) width constraint matching the panel's full computed width, and a
 * fixed constraint alone is enough for Row to report/occupy that exact width (fillMaxWidth is only
 * needed to *ask* for the parent's available width, not to fill an already-fixed one) - and
 * dropping it keeps this Row's own [maxIntrinsicWidth] query (used by that same [Layout] to size
 * the panel to its widest row) reporting this row's true natural width, not muddied by a `Fill`
 * modifier's own intrinsic-measurement behavior.
 */
@Composable
private fun ManualAlignSubmenuRow(label: String, mode3D: Boolean, leadingIcon: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .focusProperties { canFocus = false }
            .clickable(onClick = onClick)
            .cursor3DClickTarget(onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            CompositionLocalProvider(LocalContentColor provides Color.White) { leadingIcon() }
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text = label,
            style = TextStyle(
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = if (mode3D) ManualAlignSubmenuShrunkFontSize else ManualAlignSubmenuFontSize,
            ),
        )
    }
}

@Composable
private fun InfoPanelContent(
    summary: Exif3dSummary,
    contentFullWidth: Boolean,
    onToggleFavorite: () -> Unit,
    onWarningToggleRequest: (Boolean) -> Unit,
    onLegendClick: () -> Unit,
) {
    if (summary.readFailed) {
        // No favorite/warning/legend icons either: their writes would fail the same way.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = WarningColor,
                modifier = Modifier.padding(end = IconTextSpacing).size(22.dp),
            )
            ShadowedText(stringResource(Res.string.photo_metadata_read_failed))
        }
        return
    }
    val desc = summary.desc
    val has3dData = desc.baseMm != -1 || desc.triggerMode.isNotEmpty() || desc.extMode.isNotEmpty() ||
        desc.deviceCount != 2 || summary.focalLengthIn35mmFilm != null || desc.globalDisparityPercent != null
    // fillMaxWidth (of InfoPanelHalf's IntrinsicSize.Max column) + each InfoCard's fillMaxWidth:
    // these cards get the same width as the action buttons and file-name cards below them.
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(CardSpacing),
    ) {
        // Mirrors Android's FavoriteAndStereoIssueWarningAndLegendIconBar. clickable() makes an
        // icon focusable by default; since this HUD can be toggled closed by pressing Shift/Ctrl
        // again, letting a click steal keyboard focus away from Main.kt's root Box breaks all key
        // handling (Escape included) once it does and this panel - along with the now-focused
        // icon - leaves composition.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (desc.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = null,
                tint = if (desc.favorite) Color.Red else Color.White,
                modifier = Modifier.size(28.dp).focusProperties { canFocus = false }
                    .clickable(onClick = onToggleFavorite)
                    .cursor3DClickTarget(onToggleFavorite),
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = if (desc.warning) WarningColor else OutlinedColor,
                modifier = Modifier.size(28.dp).focusProperties { canFocus = false }
                    .clickable { onWarningToggleRequest(!desc.warning) }
                    .cursor3DClickTarget { onWarningToggleRequest(!desc.warning) },
            )
            Spacer(Modifier.width(4.dp))
            val legendPainter = when (legendButtonType(summary)) {
                LegendButtonType.AddLegend -> painterResource(Res.drawable.ic_add_comment)
                LegendButtonType.TextLegend -> painterResource(Res.drawable.ic_text_comment)
                LegendButtonType.ImageLegend -> painterResource(Res.drawable.ic_image_comment)
            }
            Icon(
                painter = legendPainter,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(28.dp).focusProperties { canFocus = false }
                    .clickable(onClick = onLegendClick)
                    .cursor3DClickTarget(onLegendClick),
            )
        }
        // Only said when true: full width is the usual case, and other files don't say.
        val isHalfWidth = desc.halfWidth == true
        val hasStereoWindowZ = desc.stereoWindowZPercent != 0.0
        if (has3dData || isHalfWidth || hasStereoWindowZ) {
            val threeDIconSize = 22.dp
            val disparity16x9 = desc.globalDisparityPercent?.let { percent ->
                summary.sbsSize?.let { globalDisparity16x9Percent(percent, it, halfWidth = desc.halfWidth ?: !contentFullWidth) }
            }
            val lines = listOfNotNull(
                desc.baseMm.takeIf { it != -1 }?.let { stringResource(Res.string.panel_base_measurement, "%.1f".format(it / 10f)) },
                if (has3dData) stringResource(Res.string.panel_device_count, desc.deviceCount) else null,
                desc.extMode.takeIf { it.isNotEmpty() }?.let { stringResource(Res.string.panel_mode, it) },
                desc.triggerMode.takeIf { it.isNotEmpty() && desc.deviceCount != 1 }?.let { stringResource(Res.string.panel_trigger, it) },
                desc.hardwareClockGapUs?.let { stringResource(Res.string.panel_hardware_clock_gap, formatHardwareClockGap(it)) },
                desc.globalDisparityPercent?.let { stringResource(Res.string.panel_global_disparity, "%.1f".format(it)) },
                disparity16x9?.let { stringResource(Res.string.panel_global_disparity_16_9, "%.1f".format(it)) },
                summary.focalLengthIn35mmFilm?.let { stringResource(Res.string.panel_focal_length, it) },
                if (isHalfWidth) stringResource(Res.string.ishalfwidth) else null,
                if (hasStereoWindowZ) stringResource(Res.string.panel_stereo_window, "%.2f".format(desc.stereoWindowZPercent)) else null,
            )
            InfoCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(Res.drawable.outline_3d_24),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.padding(end = IconTextSpacing).size(threeDIconSize),
                    )
                    ShadowedText(lines.first())
                }
                lines.drop(1).forEach { line -> ShadowedText(line, modifier = Modifier.padding(start = threeDIconSize + IconTextSpacing)) }
            }
        }
        if (summary.comment.isNotEmpty()) {
            val commentIconSize = 22.dp
            val commentLines = summary.comment.split("\n")
            InfoCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_text_comment),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.padding(end = IconTextSpacing).offset(y = 3.dp).size(commentIconSize),
                    )
                    ShadowedText(commentLines.first())
                }
                commentLines.drop(1).forEach { line -> ShadowedText(line, modifier = Modifier.padding(start = commentIconSize + IconTextSpacing)) }
            }
        } else if (desc.hasLegend) {
            InfoCard(Modifier.fillMaxWidth()) {
                Icon(painter = painterResource(Res.drawable.ic_image_comment), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
        if (desc.warning && desc.warningComment.isNotEmpty()) {
            InfoCard(Modifier.fillMaxWidth(), accent = WarningColor) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = WarningColor,
                        modifier = Modifier.padding(end = IconTextSpacing).size(22.dp),
                    )
                    ShadowedText(desc.warningComment)
                }
            }
        }
        if (summary.copyright.isNotEmpty()) {
            InfoCard(Modifier.fillMaxWidth()) { ShadowedText("© ${summary.copyright}") }
        }
    }
}

private val CardSpacing = 6.dp
private val CardShape = RoundedCornerShape(8.dp)

/**
 * One group of [InfoPanel] info (3D data, comment, stereo-issue note, copyright, file name) on
 * its own slightly lighter rounded card, so the HUD reads as distinct blocks rather than one long
 * run of text. [accent] tints the card's border (e.g. [WarningColor] for the stereo-issue note).
 */
@Composable
private fun InfoCard(modifier: Modifier = Modifier, accent: Color = Color.White.copy(alpha = 0.18f), content: @Composable () -> Unit) {
    Column(
        modifier = modifier
            .clip(CardShape)
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, accent, CardShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) { content() }
}

/**
 * Makes [content]'s text bold under "3D mode", where [shrinkHorizontally] squeezes thin strokes
 * until they're hard to read. Buttons take their style from the typography rather than from
 * LocalTextStyle, hence the labelLarge override.
 */
@Composable
private fun BoldTextIn3D(mode3D: Boolean, content: @Composable () -> Unit) {
    if (!mode3D) {
        content()
        return
    }
    val typography = MaterialTheme.typography
    MaterialTheme(typography = typography.copy(labelLarge = typography.labelLarge.copy(fontWeight = FontWeight.Bold))) {
        ProvideTextStyle(TextStyle(fontWeight = FontWeight.Bold), content)
    }
}

@Composable
private fun ShadowedText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = Color.White,
            fontSize = 22.sp,
            // Bold under "3D mode", see BoldTextIn3D.
            fontWeight = LocalTextStyle.current.fontWeight,
            shadow = Shadow(color = Color.Black, blurRadius = 3f, offset = Offset(2f, 2f)),
        ),
    )
}

/**
 * Shared shell for the toasts below: fades [content] in when [trigger] changes to a non-null
 * value, holds it for 1.5s, then fades out - duplicated on both halves and offset by [shiftPercent]
 * of half the screen width like [InfoPanel] so it reads correctly in 3D (same sign
 * convention: negative brings it toward the viewer). [trigger] doubles as both the "is something
 * to show" flag and the [LaunchedEffect] restart key, so passing a fresh (non-equal) value
 * re-flashes the toast even if the outcome is the same as last time (e.g. two failures in a row).
 */
@Composable
private fun <T : Any> StereoToast(
    trigger: T?,
    shiftPercent: Float = InfoPanelShiftPercent,
    duration: Duration = ToastDuration,
    content: @Composable () -> Unit,
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(trigger) {
        if (trigger == null) {
            visible = false
            return@LaunchedEffect
        }
        visible = true
        delay(duration)
        visible = false
    }
    StereoToastBox(visible, shiftPercent, content)
}

/**
 * [StereoToast]'s per-half-duplicated, depth-shifted look without its timer: shown for as long as
 * [visible] is true - for messages that must stay up while their condition lasts (see
 * [ClickAlignPreviewHintToast], [DecodeFailedToast]).
 */
@Composable
private fun StereoToastBox(visible: Boolean, shiftPercent: Float, content: @Composable () -> Unit) {
    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val halfWidth = maxWidth / 2
            val windowShift = LocalStereoWindowShift.current
            val shift = halfWidth * (shiftPercent + windowShift)
            // A long message must not cross the midline once moved.
            val halfModifier = Modifier.padding(horizontal = -halfWidth * windowShift / 2)
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().weight(1f).then(halfModifier)) { StereoToastHalf(offsetX = -shift / 2, content) }
                Box(Modifier.fillMaxSize().weight(1f).then(halfModifier)) { StereoToastHalf(offsetX = shift / 2, content) }
            }
        }
    }
}

/**
 * Shown in place of the photo for as long as ImageDecodeCache.load couldn't decode it at all (a
 * 0-byte, corrupt/truncated or not-actually-an-image file, or an online-only OneDrive file while
 * OneDrive isn't running) - see ImageScreen's decodeFailed state. A 3D toast like every other
 * message in ImageView, not a single centered Text: that would straddle the SBS midline, so each
 * eye would only see half of it.
 */
@Composable
fun DecodeFailedToast(visible: Boolean, shiftPercent: Float = InfoPanelShiftPercent) {
    StereoToastBox(visible, shiftPercent) {
        Text(
            stringResource(Res.string.image_decode_failed_message),
            color = WarningColor,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
        )
    }
}

/** Where ImageScreen is with an online-only OneDrive photo (see its cloudState). */
enum class CloudPhotoState { NONE, DOWNLOADING, WAITING }

/** How often ImageScreen retries reading a photo while [CloudPhotoState.WAITING] for OneDrive. */
const val CloudRetryDelayMillis = 3_000L

/**
 * ImageScreen's online-only OneDrive photo messages, stays up for the whole state: white while
 * [CloudPhotoState.DOWNLOADING], [WarningColor] while [CloudPhotoState.WAITING] for OneDrive to
 * be started / the connection to come back (retried automatically, see [CloudRetryDelayMillis]).
 */
@Composable
fun CloudPhotoToast(state: CloudPhotoState, shiftPercent: Float = InfoPanelShiftPercent) {
    // Remembers the last non-NONE state so the text doesn't blank out during StereoToastBox's fade-out.
    var shownState by remember { mutableStateOf(CloudPhotoState.DOWNLOADING) }
    if (state != CloudPhotoState.NONE) shownState = state
    StereoToastBox(state != CloudPhotoState.NONE, shiftPercent) {
        val waiting = shownState == CloudPhotoState.WAITING
        Text(
            stringResource(if (waiting) Res.string.photo_waiting_for_onedrive else Res.string.photo_downloading_from_onedrive),
            color = if (waiting) WarningColor else Color.White,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
        )
    }
}

/** [DecodeFailedToast]'s video counterpart: libVLC couldn't play the file at all (see VlcPlayer.onError). */
@Composable
fun VideoFailedToast(visible: Boolean, shiftPercent: Float = InfoPanelShiftPercent) {
    StereoToastBox(visible, shiftPercent) {
        Text(
            stringResource(Res.string.video_playback_failed_message),
            color = WarningColor,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun StereoToastHalf(offsetX: Dp, content: @Composable () -> Unit) {
    // Vertically centered in the bottom half rather than in the middle of the screen, so it doesn't
    // hide what's there (e.g. the copy tool's preview brushes, centered in each eye's photo).
    Box(Modifier.fillMaxSize().offset(x = offsetX)) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(ToastAreaHeightFraction),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    // A message taller than the area overflows it evenly rather than being cut.
                    .wrapContentHeight(Alignment.CenterVertically, unbounded = true)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(16.dp),
            ) {
                // Bold: thin strokes are hard to read once the two copies are fused in 3D.
                ProvideTextStyle(TextStyle(fontWeight = FontWeight.Bold)) { content() }
            }
        }
    }
}

// Height of the bottom band the 3D toasts are vertically centered in, as a fraction of the screen's.
private const val ToastAreaHeightFraction = 0.5f

/**
 * Brief confirmation flashed after an EXIF write (e.g. toggling favorite) completes. Bump
 * [updateToken] (e.g. increment a counter) each time a write finishes to (re)start the fade-out
 * timer via [StereoToast]. Unlike [InfoPanel] this is meant to survive the panel being
 * toggled closed, so callers should host [updateToken] outside the Shift/Ctrl-toggled composition
 * (see ImageScreen.kt).
 */
@Composable
fun ExifUpdatedToast(updateToken: Int, shiftPercent: Float = InfoPanelShiftPercent) {
    StereoToast(trigger = updateToken.takeIf { it != 0 }, shiftPercent = shiftPercent) {
        Text(stringResource(Res.string.exif_updated), color = Color.White, fontSize = 18.sp)
    }
}

/**
 * 3D counterpart of ScreensUi.kt's ScreenConnectedToast, flashed in ImageView/VideoView when a
 * monitor is plugged in (see ScreenWatcher.newlyConnected). Hosted by Main.kt above every screen.
 */
@Composable
fun ScreenConnectedStereoToast(event: ScreenWatcher.NewScreenEvent?, shiftPercent: Float = InfoPanelShiftPercent) {
    StereoToast(trigger = event, shiftPercent = shiftPercent) {
        event?.let { Text(screenConnectedMessage(it.screen), color = Color.White, fontSize = 18.sp) }
    }
}

/** How long [OdysseyHubStereoToast] stays up: two sentences to read, unlike the other toasts. */
private val OdysseyHubToastDuration = 8.seconds

/**
 * 3D counterpart of ScreensUi.kt's OdysseyHubWarningPanel, flashed when the viewer opens on the
 * Samsung 3D monitor without its Hub (a double-click launch never shows the 2D screens' band).
 */
@Composable
fun OdysseyHubStereoToast(visible: Boolean, shiftPercent: Float = InfoPanelShiftPercent) {
    StereoToast(trigger = true.takeIf { visible }, shiftPercent = shiftPercent, duration = OdysseyHubToastDuration) {
        Text(
            stringResource(Res.string.screens_odyssey_hub_not_running_warning),
            color = WarningColor,
            fontSize = Stereo3DMinFontSize,
            textAlign = TextAlign.Center,
        )
    }
}

/** [ExifUpdatedToast]'s failure counterpart: an EXIF write (favorite/warning/legend) didn't reach the file. */
@Composable
fun ExifUpdateFailedToast(failureToken: Int, shiftPercent: Float = InfoPanelShiftPercent) {
    StereoToast(trigger = failureToken.takeIf { it != 0 }, shiftPercent = shiftPercent) {
        Text(stringResource(Res.string.exif_update_failed), color = WarningColor, fontSize = 18.sp)
    }
}

/**
 * Brief confirmation flashed after an auto-align/correct-zoom attempt (triggered from either the
 * Exif3dInfoPanel buttons or the "A" keyboard shortcut in Main.kt) finishes, success or failure -
 * bump AppViewModel.alignToast's token to (re)start the fade-out timer via [StereoToast]. Same
 * hosting rationale as [ExifUpdatedToast]: it must survive the panel being toggled closed, so
 * callers host it outside the Shift/Ctrl-toggled composition (see ImageScreen.kt).
 */
@Composable
fun AlignResultToast(toast: AlignToast?, shiftPercent: Float = InfoPanelShiftPercent) {
    StereoToast(trigger = toast, shiftPercent = shiftPercent) {
        val zoomScale = toast?.zoomScale
        val rotationDegrees = toast?.rotationDegrees
        val message = if (toast?.readFailed == true) {
            stringResource(Res.string.photo_read_failed)
        } else if (toast?.colorMatch == true) {
            stringResource(if (toast.success) Res.string.color_match_finished_success else Res.string.color_match_failed)
        } else if (toast?.success != true) {
            stringResource(Res.string.align_finished_failed)
        } else if (zoomScale != null && rotationDegrees != null) {
            stringResource(
                Res.string.correct_zoom_finished_success,
                "%.1f".format(zoomScale * 100f),
                "%.1f".format(rotationDegrees),
            )
        } else {
            stringResource(Res.string.align_finished_success)
        }
        val nearFar = toast?.nearFar
        val displayWidth = toast?.displayWidth ?: 0.0
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(message, color = if (toast?.success == true) Color.White else WarningColor, fontSize = 18.sp)
            // Same message (shared string + formatter) as CameraSync3D's auto-align toast.
            if (toast?.success == true && nearFar != null && displayWidth > 0) {
                Text(
                    stringResource(
                        if (toast.target16x9) Res.string.toast_infinity_disparity_16_9 else Res.string.toast_infinity_disparity,
                        disparityPercentText(nearFar.far, displayWidth),
                        disparityPercentText(nearFar.near, displayWidth),
                        // global disparity = depth range from the nearest point to infinity
                        disparityPercentText(nearFar.far - nearFar.near, displayWidth),
                    ),
                    color = Color.White,
                    fontSize = 18.sp,
                )
            }
        }
    }
}

/**
 * Brief confirmation flashed after a "Save" button click (see AlignButtonsRow's onSaveAligned)
 * finishes, success or failure - bump AppViewModel.saveToast's token to (re)start the fade-out
 * timer via [StereoToast]. Same hosting rationale as [ExifUpdatedToast]: it must survive the
 * panel being toggled closed, so callers host it outside the Shift/Ctrl-toggled composition (see
 * ImageScreen.kt). A successful save whose EXIF copy failed (see AutoAlign.SavedFile.exifError)
 * gets its own message/warning color, including the underlying exception's message, rather than
 * reading as a plain, fully-successful save - the saved photo is real, but its original metadata
 * (in particular the Exif3d "3D characteristics") didn't make it across.
 */
@Composable
fun SaveResultToast(toast: SaveToast?, shiftPercent: Float = InfoPanelShiftPercent) {
    val fileName = toast?.fileName
    // Longer when there is a file name to read.
    StereoToast(trigger = toast, shiftPercent = shiftPercent, duration = if (fileName != null) GuideToastDuration else ToastDuration) {
        val exifError = toast?.exifError
        val message = when {
            toast?.deleteFailed == true -> stringResource(Res.string.delete_failed)
            toast?.readFailed == true -> stringResource(Res.string.photo_read_failed)
            toast?.success != true -> stringResource(Res.string.save_finished_failed)
            exifError != null -> stringResource(Res.string.save_finished_exif_lost, exifError)
            fileName != null -> stringResource(Res.string.video_picture_extracted, fileName)
            else -> stringResource(Res.string.save_finished_success)
        }
        val fullySuccessful = toast?.success == true && exifError == null
        Text(message, color = if (fullySuccessful) Color.White else WarningColor, fontSize = 18.sp, textAlign = TextAlign.Center)
    }
}

/** Outcome of an "Merge and align videos" run, see AppViewModel.performVideoAlign. */
@Composable
fun VideoAlignResultToast(toast: VideoAlignToast?, shiftPercent: Float = InfoPanelShiftPercent) {
    StereoToast(trigger = toast, shiftPercent = shiftPercent, duration = GuideToastDuration) {
        Text(
            when (toast?.result) {
                VideoAlignResult.SAVED -> stringResource(Res.string.video_align_saved, toast.fileName)
                VideoAlignResult.NO_MATCH -> stringResource(Res.string.align_finished_failed)
                VideoAlignResult.VLC_MISSING -> stringResource(Res.string.vlc_missing_message)
                VideoAlignResult.FAILED, null -> stringResource(Res.string.video_align_failed)
            },
            color = if (toast?.result == VideoAlignResult.SAVED) Color.White else WarningColor,
            fontSize = Stereo3DMinFontSize,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Brief error flash after the settings menu's "Share" dialog fails to hand the photo off to the
 * default email program (see AppViewModel.performShare/ShareToast's doc - success and a cancelled
 * compose window don't trigger this, only a real MAPI failure). Same hosting rationale as
 * [ExifUpdatedToast].
 */
@Composable
fun ShareResultToast(toast: ShareToast?, shiftPercent: Float = InfoPanelShiftPercent) {
    StereoToast(trigger = toast, shiftPercent = shiftPercent) {
        Text(stringResource(Res.string.share_failed_toast), color = WarningColor, fontSize = 18.sp)
    }
}

/**
 * Brief warning flashed once per file when [SideBySideLikeliness] (synced from the Camera 3D
 * Android app - see ImageScreen.kt's notLikely3DToken) judges a freshly-loaded JPEG unlikely to be
 * a side-by-side stereo photo. [trigger] is a token rather than a Boolean so navigating back to a
 * previously-flagged photo re-flashes the toast (see StereoToast's doc on trigger identity).
 */
@Composable
fun NotLikely3DToast(trigger: Int, shiftPercent: Float = InfoPanelShiftPercent) {
    StereoToast(trigger = trigger.takeIf { it != 0 }, shiftPercent = shiftPercent) {
        Text(stringResource(Res.string.image_likely_not_3d_toast), color = WarningColor, fontSize = 18.sp)
    }
}

@Composable
fun DepthMapComputingToast(visible: Boolean, shiftPercent: Float = InfoPanelShiftPercent) {
    StereoToastBox(visible, shiftPercent) {
        Text(stringResource(Res.string.depth_map_computing_toast), color = Color.White, fontSize = Stereo3DMinFontSize)
    }
}

/** Too little of the photo could be matched for a good [DepthMap]. */
@Composable
fun DepthMapFailedToast(trigger: Any?, shiftPercent: Float = InfoPanelShiftPercent) {
    StereoToast(trigger = trigger, shiftPercent = shiftPercent, duration = GuideToastDuration) {
        Text(
            stringResource(Res.string.depth_map_failed_toast),
            color = WarningColor,
            fontSize = Stereo3DMinFontSize,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 480.dp),
        )
    }
}

/**
 * Flashed with a new depth map: the minimum disparities along the [edges] of the photo, a dash where there is none.
 * [seenDisparity] turns one of their percentages into what is seen on the screen.
 */
@Composable
fun DepthMapEdgesToast(edges: DepthMap.EdgeDisparities?, seenDisparity: (Double) -> SeenDisparity?, shiftPercent: Float = InfoPanelShiftPercent) {
    // Still drawn while the toast fades out.
    val lastShown = remember { mutableStateOf<DepthMap.EdgeDisparities?>(null) }
    if (edges != null) lastShown.value = edges
    StereoToast(trigger = edges, shiftPercent = shiftPercent, duration = GuideToastDuration) {
        (edges ?: lastShown.value)?.let { shown ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                for ((message, percent) in listOf(
                    Res.string.depth_map_bottom_edge_toast to shown.bottom?.percent,
                    Res.string.depth_map_other_edges_toast to shown.others?.percent,
                )) {
                    val value = percent?.let(seenDisparity)?.let { disparityValueText(it) } ?: "\u2013"
                    Text(stringResource(message, value), color = Color.White, fontSize = Stereo3DMinFontSize, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/** E.g. "1.2% (16:9: 0.9%)", without the 16:9 value if it's the same. */
@Composable
private fun disparityValueText(seen: SeenDisparity): String {
    // + 0.0: no "-0.0"
    fun text(percent: Double) = "%.1f".format(Math.round(percent * 10) / 10.0 + 0.0) + "%"
    val percent = text(seen.percent)
    val percent16x9 = text(seen.percent16x9)
    return if (percent == percent16x9) percent else stringResource(Res.string.disparity_value_16_9, percent, percent16x9)
}

@Composable
private fun disparityText(seen: SeenDisparity) = stringResource(Res.string.disparity_toast, disparityValueText(seen))

/**
 * At the bottom end of each half while the depth map is shown: the disparity of the hovered point, a dash where there is none.
 * [hovered] is called here, so that only this label recomposes when the mouse moves.
 */
@Composable
fun HoveredDisparityLabel(mode3D: Boolean, hovered: () -> SeenDisparity?) {
    val text = hovered()?.let { disparityText(it) } ?: stringResource(Res.string.disparity_none_label)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val halfWidth = maxWidth / 2
        val windowShift = LocalStereoWindowShift.current
        val shift = halfWidth * (InfoPanelShiftPercent + windowShift)
        val inset = -halfWidth * windowShift / 2 // from the right edge
        Row(Modifier.fillMaxSize()) {
            for (offsetX in listOf(-inset - shift / 2, -inset + shift / 2)) {
                Box(
                    Modifier.fillMaxSize().weight(1f).padding(end = 24.dp, bottom = 24.dp).offset(x = offsetX),
                    contentAlignment = Alignment.BottomEnd,
                ) {
                    Text(
                        text,
                        color = Color.White,
                        fontSize = Stereo3DMinFontSize,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .shrinkHorizontally(mode3D, TransformOrigin(1f, 1f))
                            .cursor3DDepthTarget(InfoPanelShiftPercent)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.6f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

/** Disparity measured by an Alt+click on the photo (see [PointDisparity]), shown as long as [result] isn't null. */
@Composable
fun DisparityToast(result: DisparityResult?, shiftPercent: Float = InfoPanelShiftPercent) {
    // Still drawn while the toast fades out.
    val lastShown = remember { mutableStateOf<DisparityResult?>(null) }
    if (result != null) lastShown.value = result
    StereoToastBox(visible = result != null, shiftPercent) {
        when (val shown = result ?: lastShown.value) {
            is DisparityResult.Found -> Text(disparityText(shown.seen), color = Color.White, fontSize = Stereo3DMinFontSize)
            is DisparityResult.NotFound ->
                Text(stringResource(Res.string.disparity_not_found_toast), color = WarningColor, fontSize = Stereo3DMinFontSize, textAlign = TextAlign.Center)
            null -> {}
        }
    }
}

/** Which instruction [CopyFromImageGuideToast] shows - one per phase of the "Copy from image" tool. */
enum class CopyFromImageGuide { PICK_POINTS, PAINT_LEFT_TO_RIGHT, PAINT_RIGHT_TO_LEFT }

/**
 * Guides the user through the "Copy from image" tool: flashed when the tool starts (pick the two
 * alignment points) and again once both points are set (paint, Shift to preview). [guide] is the
 * current phase, null while the tool is off - a phase change re-flashes the toast, and null hides
 * it at once (Cancel/Save). Same hosting rationale as [ExifUpdatedToast].
 */
@Composable
fun CopyFromImageGuideToast(guide: CopyFromImageGuide?, shiftPercent: Float = InfoPanelShiftPercent) {
    StereoToast(trigger = guide, shiftPercent = shiftPercent, duration = GuideToastDuration) {
        val message = when (guide) {
            CopyFromImageGuide.PAINT_LEFT_TO_RIGHT -> Res.string.copy_from_image_paint_right_toast
            CopyFromImageGuide.PAINT_RIGHT_TO_LEFT -> Res.string.copy_from_image_paint_left_toast
            else -> Res.string.copy_from_image_points_toast
        }
        Text(stringResource(message), color = Color.White, fontSize = 18.sp, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 480.dp))
    }
}

/**
 * Shown for as long as [visible] holds (unlike every other toast here, which flashes for a fixed
 * duration off a trigger token - see [StereoToast]'s doc): while Shift is held during click-align
 * mode but the preview isn't ready yet (see ImageScreen's clickAlignPreviewActive/clickAlignPreview
 * and AppViewModel.refreshClickAlignPreview, which re-decodes the full-resolution file off the UI
 * thread and so isn't instant), this tells the user their key press registered instead of it just
 * looking like nothing happened. Disappears the moment the preview itself appears (or Shift is
 * released), so it never overlaps the preview it's warning about.
 */
@Composable
fun ClickAlignPreviewHintToast(visible: Boolean, shiftPercent: Float = InfoPanelShiftPercent) {
    StereoToastBox(visible, shiftPercent) {
        Text(stringResource(Res.string.click_align_preview_hint), color = Color.White, fontSize = 18.sp)
    }
}
