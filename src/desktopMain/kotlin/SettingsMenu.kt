import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.TextFieldValue
import fr.camera3d.camera.feature_edit.autoalign.AutoAlignOptions
import fr.camera3d.camera.feature_edit.autoalign.AutoAlignOptionsStrings
import fr.camera3d.camera.feature_edit.autoalign.PortableAutoAlignOptionsPanel
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import sbs3dViewer.resources.auto_align_disparity_16_9
import sbs3dViewer.resources.auto_align_disparity_infinity
import sbs3dViewer.resources.auto_align_disparity_near
import sbs3dViewer.resources.auto_align_disparity_section
import sbs3dViewer.resources.auto_align_disparity_unchanged
import sbs3dViewer.resources.auto_align_infinity_custom
import sbs3dViewer.resources.auto_align_infinity_large_screen
import sbs3dViewer.resources.auto_align_infinity_medium_screen
import sbs3dViewer.resources.auto_align_infinity_small_screen
import sbs3dViewer.resources.auto_align_window_custom
import sbs3dViewer.resources.auto_align_window_floating
import sbs3dViewer.resources.auto_align_window_on_screen
import sbs3dViewer.resources.auto_align_window_section
import sbs3dViewer.resources.Res
import sbs3dViewer.resources.image_settings_menu_content_description
import sbs3dViewer.resources.image_settings_audio_output_label
import sbs3dViewer.resources.image_settings_exclude_stereo_issues_toggle_label
import sbs3dViewer.resources.image_settings_exit_fullscreen_label
import sbs3dViewer.resources.image_settings_favorites_only_toggle_label
import sbs3dViewer.resources.image_settings_halve_left_right_toggle_label
import sbs3dViewer.resources.image_settings_image_filters_title
import sbs3dViewer.resources.image_settings_info_panel_label
import sbs3dViewer.resources.image_settings_keep_best_of_each_toggle_label
import sbs3dViewer.resources.image_settings_next_label
import sbs3dViewer.resources.image_settings_previous_label
import sbs3dViewer.resources.image_settings_depth_map_label
import sbs3dViewer.resources.image_settings_disparity_shortcut_label
import sbs3dViewer.resources.image_settings_settings_label
import sbs3dViewer.resources.image_settings_share_label
import sbs3dViewer.resources.image_settings_3D_mode_toggle_label
import sbs3dViewer.resources.image_settings_useful_shortcuts_title
import sbs3dViewer.resources.image_settings_2d_3d_settings_title

/**
 * Building blocks shared by ImageScreen's and VideoScreen's settings ("burger") menus - both put a
 * gear icon at the top start of each stereo half (see [SettingsMenuGear]), opening a panel (see
 * [SettingsMenuPanel]) of item/toggle rows. Screen-specific content (which rows, in which order)
 * stays in each screen's own file; only the shared chrome lives here.
 */

/** Logs a settings-menu row/switch click, keyed by a stable (non-localized) item id. */
fun trackMenuItem(item: String) {
    Analytics.logEvent("menu_item_click", mapOf("item" to item))
}

// Menu items lose apparent size when shrinkHorizontally's 0.5x scaleX squeezes the menu under
// "3D mode" - bumped up only then (see SettingsMenuToggleRow/SettingsMenuItemRow) to
// compensate; full-size text already reads fine unshrunk. Same idea as InfoPanel.kt's
// ShrunkControlsFontSize.
val SettingsMenuShrunkFontSize = Stereo3DMinFontSize

/**
 * The gear icon that opens/closes a settings menu panel, pinned at [shiftPercent] depth (0 = flat
 * against the screen glass, matching every other piece of UI chrome in this app - see
 * ImageScreen.kt's SettingsMenuShiftPercent doc). [mode3D] squeezes it under "shrink
 * controls" like every other panel (see Mode3D.kt); pass false for screens that don't wire
 * that setting up (e.g. VideoScreen). [favoritesOnly] adds a heart next to it, a display-only
 * reminder that the "Show only favorites" filter is hiding photos, even with the menu closed.
 */
@Composable
fun SettingsMenuGear(mode3D: Boolean, shiftPercent: Float, favoritesOnly: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .shrinkHorizontally(mode3D, TransformOrigin(0f, 0f))
            .cursor3DDepthTarget(shiftPercent),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.5f))
                .focusProperties { canFocus = false }
                .clickable(onClick = onClick)
                .cursor3DClickTarget(onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Menu,
                contentDescription = stringResource(Res.string.image_settings_menu_content_description),
                tint = Color.White,
                modifier = Modifier.size(24.dp),
            )
        }
        if (favoritesOnly) {
            Box(
                modifier = Modifier.size(40.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Favorite,
                    contentDescription = stringResource(Res.string.image_settings_favorites_only_toggle_label),
                    tint = Color.Red, // like the gallery's FavoriteIcon
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/**
 * The expandable panel opened by [SettingsMenuGear] - a rounded, semi-transparent Column sized to
 * its widest row (see the width(IntrinsicSize.Max) note this replaces in ImageScreen.kt's old
 * inline version) rather than stretching to the full half-screen width. [onClickOutside] closes it;
 * null for a panel that is always shown (the remote control's).
 */
@Composable
fun SettingsMenuPanel(mode3D: Boolean, shiftPercent: Float, onClickOutside: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .width(IntrinsicSize.Max)
            .shrinkHorizontally(mode3D, TransformOrigin(0f, 0f))
            .then(if (onClickOutside != null) Modifier.cursor3DOutsideClickTarget(onClickOutside) else Modifier)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.5f))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .focusProperties { canFocus = false }
            .cursor3DDepthTarget(shiftPercent),
    ) {
        content()
    }
}

/** One clickable text row inside a [SettingsMenuPanel] (e.g. "Next", "Exit fullscreen"). */
@Composable
fun SettingsMenuItemRow(label: String, mode3D: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .focusProperties { canFocus = false }
            .clickable(onClick = onClick)
            .cursor3DClickTarget(onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = withArrowIcons(label),
            inlineContent = MenuArrowInlineContent,
            style = TextStyle(color = Color.White, fontSize = if (mode3D) SettingsMenuShrunkFontSize else 14.sp),
        )
    }
}

private const val ArrowRightId = "arrowRight"
private const val ArrowLeftId = "arrowLeft"

// Font fallback for glyph arrows (triangle + dash) picked different fonts per character, so the
// tail ended up misaligned vertically; Material icons are drawn as one shape and stay aligned.
private fun menuArrowInlineContent(id: String, icon: ImageVector) = id to InlineTextContent(
    Placeholder(1.4.em, 1.4.em, PlaceholderVerticalAlign.TextCenter),
) {
    Icon(imageVector = icon, contentDescription = null, tint = Color.White, modifier = Modifier.fillMaxSize())
}

private val MenuArrowInlineContent = mapOf(
    menuArrowInlineContent(ArrowRightId, Icons.AutoMirrored.Filled.ArrowForward),
    menuArrowInlineContent(ArrowLeftId, Icons.AutoMirrored.Filled.ArrowBack),
)

/** Replaces the plain "→" / "←" characters of a label with bold Material arrow icons, legible when fused in 3D. */
private fun withArrowIcons(label: String): AnnotatedString = buildAnnotatedString {
    label.forEach { c ->
        when (c) {
            '→' -> appendInlineContent(ArrowRightId, "→")
            '←' -> appendInlineContent(ArrowLeftId, "←")
            else -> append(c)
        }
    }
}

/** One label+[Switch] row inside a [SettingsMenuPanel] (e.g. "Keep best of each"). */
@Composable
fun SettingsMenuToggleRow(label: String, checked: Boolean, mode3D: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = TextStyle(color = Color.White, fontSize = if (mode3D) SettingsMenuShrunkFontSize else 14.sp),
            modifier = Modifier.width(220.dp),
        )
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier
                .focusProperties { canFocus = false }
                .cursor3DClickTarget { onCheckedChange(!checked) },
        )
    }
}

/**
 * One [RadioButton]+label row of a single-choice submenu nested under a [SettingsMenuItemRow]
 * inside a [SettingsMenuPanel] (e.g. VideoScreen's "Audio output" device list) - indented under
 * its parent row and styled white like the panel's other rows, unlike [SettingsRadioRow], which
 * relies on a dialog's own content colors. The whole row is the click target, not just the dot.
 */
@Composable
fun SettingsMenuRadioRow(label: String, selected: Boolean, mode3D: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .focusProperties { canFocus = false }
            .clickable(onClick = onClick)
            .cursor3DClickTarget(onClick)
            .padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(selectedColor = Color.White, unselectedColor = Color.White.copy(alpha = 0.7f)),
            modifier = Modifier.focusProperties { canFocus = false },
        )
        Text(text = label, style = TextStyle(color = Color.White, fontSize = if (mode3D) SettingsMenuShrunkFontSize else 14.sp))
    }
}

/**
 * One [RadioButton]+label row of a single-choice group inside a settings dialog's body (e.g.
 * ImageScreen's share picker). The whole row is the click target, not just the radio dot.
 */
@Composable
fun SettingsRadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .focusProperties { canFocus = false }
            .clickable(onClick = onClick)
            .cursor3DClickTarget(onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Same lightening as the Android app's sectionTitleColor(): the theme's purple is too dark on the
        // 3D popup's dark grey. Dark vs light background is read from the dialog's content color, since
        // the same dialog is light in the remote control's 2D popup.
        val primary = MaterialTheme.colorScheme.primary
        val onDarkBackground = LocalContentColor.current.luminance() > 0.5f
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = if (onDarkBackground) {
                RadioButtonDefaults.colors(
                    selectedColor = lerp(primary, Color.White, 0.35f),
                    unselectedColor = LocalContentColor.current.copy(alpha = 0.7f),
                )
            } else RadioButtonDefaults.colors(),
            modifier = Modifier.focusProperties { canFocus = false },
        )
        Spacer(Modifier.width(4.dp))
        Text(label)
    }
}

/** The photo-filter toggles of a [ViewerMenuRows] (they narrow down which photos/videos Next/Previous land on). */
class PhotoFilterMenu(
    val keepBestOfEachOnly: Boolean,
    val favoritesOnly: Boolean,
    val excludeStereoIssues: Boolean,
    val onKeepBestOfEachOnlyChosen: (Boolean) -> Unit,
    val onFavoritesOnlyChosen: (Boolean) -> Unit,
    val onExcludeStereoIssuesChosen: (Boolean) -> Unit,
)

/**
 * The shared options panel of the auto-align tools (same as CameraSync3D's dialog), used by both the Welcome
 * settings and the viewer's Settings popup (ImageScreen.kt's SettingsDialog). Rows are compact: the 3D popup can't scroll.
 * [customText] / [onCustomTextChange] / [customField]: input box of the custom infinity, and the same for the custom window,
 * see PortableAutoAlignOptionsPanel.
 */
@Composable
fun AutoAlignOptionsPanel(
    options: AutoAlignOptions,
    onOptionsChange: (AutoAlignOptions) -> Unit,
    customText: TextFieldValue,
    onCustomTextChange: (TextFieldValue) -> Unit,
    customWindowText: TextFieldValue,
    onCustomWindowTextChange: (TextFieldValue) -> Unit,
    customField: (@Composable (onTextChange: (TextFieldValue) -> Unit, onSelect: () -> Unit) -> Unit)? = null,
    customWindowField: (@Composable (onTextChange: (TextFieldValue) -> Unit, onSelect: () -> Unit) -> Unit)? = null,
) {
    PortableAutoAlignOptionsPanel(
        options = options,
        onOptionsChange = onOptionsChange,
        customText = customText,
        onCustomTextChange = onCustomTextChange,
        customWindowText = customWindowText,
        onCustomWindowTextChange = onCustomWindowTextChange,
        customField = customField,
        customWindowField = customWindowField,
        strings = AutoAlignOptionsStrings(
            eyeDisparitySection = stringResource(Res.string.auto_align_disparity_section),
            disparityUnchanged = stringResource(Res.string.auto_align_disparity_unchanged),
            disparityNear = stringResource(Res.string.auto_align_disparity_near),
            disparityInfinity = stringResource(Res.string.auto_align_disparity_infinity),
            infinitySmallScreen = stringResource(Res.string.auto_align_infinity_small_screen),
            infinityMediumScreen = stringResource(Res.string.auto_align_infinity_medium_screen),
            infinityLargeScreen = stringResource(Res.string.auto_align_infinity_large_screen),
            infinityCustom = stringResource(Res.string.auto_align_infinity_custom),
            target16x9 = stringResource(Res.string.auto_align_disparity_16_9),
            windowSection = stringResource(Res.string.auto_align_window_section),
            windowOnScreen = stringResource(Res.string.auto_align_window_on_screen),
            windowFloating = stringResource(Res.string.auto_align_window_floating),
            windowCustom = stringResource(Res.string.auto_align_window_custom),
        ),
        rowPadding = 3.dp,
        clickTarget = { onClick -> cursor3DClickTarget(onClick) },
    )
}

/** The auto-align tile of the viewer's Settings popup, see AppViewModel.autoAlignOptions. */
class AutoAlignOptionsMenu(val options: AutoAlignOptions, val onChosen: (AutoAlignOptions) -> Unit)

/** The "Audio output" row of a [ViewerMenuRows], expanding in place into its device list. */
class AudioOutputMenu(
    val devices: List<AudioDevice>,
    val selectedDeviceId: String,
    val expanded: Boolean,
    val onToggleExpanded: () -> Unit,
    val onDeviceChosen: (String) -> Unit,
)

/**
 * The single list of the viewer's settings-menu rows, shared by ImageScreen's and VideoScreen's 3D
 * menus and by RemoteControlWindow.kt's 2D RemoteMenuPanel - add/reorder/rename a menu item HERE
 * so every menu gets it. Each row is shown only when its callback (or [photoFilters]/
 * [audioOutput]) is non-null, which is how each caller picks its own subset. [videoAnalytics]
 * keeps VideoScreen's historical "video_" analytics ids for Next/Previous/Exit.
 */
@Composable
fun ViewerMenuRows(
    mode3D: Boolean,
    photoFilters: PhotoFilterMenu? = null,
    halveLeftRightImages: Boolean = false,
    onHalveLeftRightImagesChosen: ((Boolean) -> Unit)? = null,
    onMode3DChosen: ((Boolean) -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    onNextImage: (() -> Unit)? = null,
    onPreviousImage: (() -> Unit)? = null,
    onToggleInfoPanel: (() -> Unit)? = null,
    onOpenShare: (() -> Unit)? = null,
    audioOutput: AudioOutputMenu? = null,
    onExitFullscreen: (() -> Unit)? = null,
    onToggleDepthMap: (() -> Unit)? = null,
    showDisparityShortcut: Boolean = false,
    videoAnalytics: Boolean = false,
) {
    val prefix = if (videoAnalytics) "video_" else ""
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        photoFilters?.let { f ->
            // Grouped in an "Image/video filters" tile (and followed by a wider gap) since all three
            // narrow down which photos/videos Next/Previous land on - kept visually distinct from the rows below.
            SettingsMenuTile(stringResource(Res.string.image_settings_image_filters_title), mode3D, Modifier.padding(bottom = 8.dp)) {
                SettingsMenuToggleRow(stringResource(Res.string.image_settings_keep_best_of_each_toggle_label), f.keepBestOfEachOnly, mode3D) { trackMenuItem("keep_best_of_each"); f.onKeepBestOfEachOnlyChosen(it) }
                SettingsMenuToggleRow(stringResource(Res.string.image_settings_favorites_only_toggle_label), f.favoritesOnly, mode3D) { trackMenuItem("favorites_only"); f.onFavoritesOnlyChosen(it) }
                SettingsMenuToggleRow(stringResource(Res.string.image_settings_exclude_stereo_issues_toggle_label), f.excludeStereoIssues, mode3D) { trackMenuItem("exclude_stereo_issues"); f.onExcludeStereoIssuesChosen(it) }
            }
        }
        // Grouped in a "2D-3D settings" tile (followed by a wider gap): together they set the
        // horizontal scale of each eye-half (content width x display mode, see imageScaleX).
        if (onHalveLeftRightImagesChosen != null || onMode3DChosen != null) {
            SettingsMenuTile(stringResource(Res.string.image_settings_2d_3d_settings_title), mode3D, Modifier.padding(bottom = 8.dp)) {
                onHalveLeftRightImagesChosen?.let { cb ->
                    SettingsMenuToggleRow(stringResource(Res.string.image_settings_halve_left_right_toggle_label), halveLeftRightImages, mode3D) { trackMenuItem("halve_left_right"); cb(it) }
                }
                onMode3DChosen?.let { cb ->
                    SettingsMenuToggleRow(stringResource(Res.string.image_settings_3D_mode_toggle_label), mode3D, mode3D) { trackMenuItem("3D_mode"); cb(it) }
                }
            }
        }
        onOpenSettings?.let { cb ->
            SettingsMenuItemRow(stringResource(Res.string.image_settings_settings_label), mode3D) { trackMenuItem("settings"); cb() }
        }
        onOpenShare?.let { cb ->
            SettingsMenuItemRow(stringResource(Res.string.image_settings_share_label), mode3D) { trackMenuItem("share"); cb() }
        }
        audioOutput?.let { a ->
            // The device radio rows sit tight under their parent row, hence their own Column.
            Column {
                SettingsMenuItemRow(stringResource(Res.string.image_settings_audio_output_label), mode3D) { trackMenuItem("video_audio_output"); a.onToggleExpanded() }
                if (a.expanded) {
                    a.devices.forEach { device ->
                        SettingsMenuRadioRow(device.longName, selected = a.selectedDeviceId == device.deviceId, mode3D) {
                            trackMenuItem("video_audio_output_device")
                            a.onDeviceChosen(device.deviceId)
                        }
                    }
                }
            }
        }
        // Grouped in a "Useful shortcuts" tile: actions that also have a keyboard shortcut. Audio
        // output (a setting, not a shortcut) stays above it.
        if (onNextImage != null || onPreviousImage != null || onToggleInfoPanel != null || onExitFullscreen != null || onToggleDepthMap != null || showDisparityShortcut) {
            SettingsMenuTile(stringResource(Res.string.image_settings_useful_shortcuts_title), mode3D, Modifier.padding(top = 8.dp)) {
                onNextImage?.let { cb ->
                    SettingsMenuItemRow(stringResource(Res.string.image_settings_next_label), mode3D) { trackMenuItem("${prefix}next"); cb() }
                }
                onPreviousImage?.let { cb ->
                    SettingsMenuItemRow(stringResource(Res.string.image_settings_previous_label), mode3D) { trackMenuItem("${prefix}previous"); cb() }
                }
                onToggleInfoPanel?.let { cb ->
                    SettingsMenuItemRow(stringResource(Res.string.image_settings_info_panel_label), mode3D) { trackMenuItem("info_panel"); cb() }
                }
                onToggleDepthMap?.let { cb ->
                    SettingsMenuItemRow(stringResource(Res.string.image_settings_depth_map_label), mode3D) { trackMenuItem("depth_map"); cb() }
                }
                // Only a reminder: it needs a point of the photo, so there is nothing to click here.
                if (showDisparityShortcut) {
                    Text(
                        stringResource(Res.string.image_settings_disparity_shortcut_label),
                        modifier = Modifier.padding(vertical = 4.dp),
                        style = TextStyle(color = Color.White, fontSize = if (mode3D) SettingsMenuShrunkFontSize else 14.sp),
                    )
                }
                onExitFullscreen?.let { cb ->
                    SettingsMenuItemRow(stringResource(Res.string.image_settings_exit_fullscreen_label), mode3D) { trackMenuItem("${prefix}exit_fullscreen"); cb() }
                }
            }
        }
    }
}

/**
 * A titled group of rows inside a [SettingsMenuPanel] (e.g. "Image/video filters", "Useful shortcuts"):
 * a rounded, faintly outlined box with a bold title on top.
 */
@Composable
private fun SettingsMenuTile(title: String, mode3D: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, Color.White.copy(alpha = 0.3f), shape)
            .background(Color.White.copy(alpha = 0.08f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = TextStyle(
                color = Color.White,
                fontSize = if (mode3D) SettingsMenuShrunkFontSize else 14.sp,
                fontWeight = FontWeight.Bold,
            ),
        )
        content()
    }
}
