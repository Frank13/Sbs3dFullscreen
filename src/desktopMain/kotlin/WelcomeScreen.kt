import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import sbs3dViewer.resources.screens_settings_label
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import sbs3dViewer.resources.image_settings_audio_output_label
import sbs3dViewer.resources.image_settings_halve_left_right_toggle_label
import sbs3dViewer.resources.image_settings_settings_label
import sbs3dViewer.resources.image_settings_3D_mode_help
import sbs3dViewer.resources.image_settings_3D_mode_toggle_label
import sbs3dViewer.resources.welcome_settings_audio_unavailable
import sbs3dViewer.resources.welcome_settings_language_label
import sbs3dViewer.resources.welcome_settings_idle_choose
import sbs3dViewer.resources.welcome_settings_idle_default
import sbs3dViewer.resources.welcome_settings_idle_failed
import sbs3dViewer.resources.welcome_settings_idle_half_width
import sbs3dViewer.resources.welcome_settings_idle_help
import sbs3dViewer.resources.welcome_settings_idle_label
import sbs3dViewer.resources.welcome_settings_idle_reset
import sbs3dViewer.resources.welcome_settings_demo_mode_help
import sbs3dViewer.resources.welcome_settings_demo_mode_label
import sbs3dViewer.resources.welcome_settings_demo_mode_needs_two_screens
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import sbs3dViewer.resources.Res
import sbs3dViewer.resources.about_link_label
import sbs3dViewer.resources.cancel
import sbs3dViewer.resources.choose_jpeg_button
import sbs3dViewer.resources.feedback_link_label
import sbs3dViewer.resources.file_dialog_title
import sbs3dViewer.resources.gallery_dialog_title
import sbs3dViewer.resources.ok
import sbs3dViewer.resources.menu_spm_window_title
import androidx.compose.ui.text.input.TextFieldValue
import fr.camera3d.camera.feature_edit.autoalign.AutoAlignOptions
import sbs3dViewer.resources.open_gallery_button
import sbs3dViewer.resources.welcome_demo_tab_hint
import sbs3dViewer.resources.welcome_demo_tab_stop_hint
import sbs3dViewer.resources.playlist_list_button
import sbs3dViewer.resources.welcome
import sbs3dViewer.resources.welcome_desktop_shortcut_button
import sbs3dViewer.resources.welcome_desktop_shortcut_failed
import java.io.File

@Composable
fun WelcomeScreen(
    window: java.awt.Window,
    language: String?,
    onLanguageChosen: (String?) -> Unit,
    autoAlignOptions: AutoAlignOptions,
    onAutoAlignOptionsChosen: (AutoAlignOptions) -> Unit,
    audioOutputDeviceId: String,
    onAudioOutputDeviceChosen: (String) -> Unit,
    halveLeftRightImages: Boolean,
    onHalveLeftRightImagesChosen: (Boolean) -> Unit,
    mode3D: Boolean,
    onMode3DChosen: (Boolean) -> Unit,
    demoMode: Boolean = false,
    onDemoModeChosen: (Boolean) -> Unit = {},
    // The idle screen's custom photo/video (null = the default title and logo), see IdleMedia.kt.
    idleMediaFile: File? = null,
    idleMediaHalfWidth: Boolean = false,
    idleMediaFailed: Boolean = false,
    onIdleMediaChosen: (File?) -> Unit = {},
    onIdleMediaHalfWidthChosen: (Boolean) -> Unit = {},
    // Demo mode's Tab hint: null hides it (Tab unavailable), else whether the 3D screen is duplicating.
    demoDuplicating: Boolean? = null,
    screens: List<ConnectedScreen> = emptyList(),
    screenMode: ScreenMode? = null,
    currentScreenGdiDeviceName: String? = null,
    fullscreenDisplayId: String? = null,
    onFullscreenDisplayChosen: (String?) -> Unit = {},
    onFilesChosen: (List<File>) -> Unit,
    onOpenPlaylistList: () -> Unit,
    onOpenGallery: (File) -> Unit,
    onOpenAbout: () -> Unit,
    onOpenFeedback: () -> Unit = {},
    // Overridable so the Store screenshot test can show the button outside the MSIX package.
    initialShowDesktopShortcutButton: Boolean = DesktopShortcut.isAvailable && !DesktopShortcut.exists(),
    // Overridable so the Store screenshot test never shows the VLC-missing banner.
    isVlcInstalled: () -> Boolean = Vlc::isInstalled,
) {
    val dialogTitle = stringResource(Res.string.file_dialog_title)
    val galleryDialogTitle = stringResource(Res.string.gallery_dialog_title)
    var showSettings by remember { mutableStateOf(false) }
    // Re-checked each time the welcome screen is shown, so deleting the shortcut brings the button back.
    var showDesktopShortcutButton by remember { mutableStateOf(initialShowDesktopShortcutButton) }
    var showShortcutFailed by remember { mutableStateOf(false) }
    // Re-checked each time the welcome screen is shown (so installing VLC meanwhile hides the banner),
    // off the UI thread since Vlc.isInstalled spawns a `reg query`. Null until the check completes.
    var vlcInstalled by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { vlcInstalled = withContext(Dispatchers.IO) { isVlcInstalled() } }
    val scope = rememberCoroutineScope()

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(16.dp)
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .clickable { showSettings = true },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Settings,
                contentDescription = stringResource(Res.string.image_settings_settings_label),
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(24.dp),
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(Res.string.welcome))
            Spacer(Modifier.height(16.dp))
            Button(onClick = {
                val files = chooseFiles(
                    window = window,
                    title = dialogTitle,
                    extensions = (PhotoExtensions + VideoExtensions).toTypedArray(),
                )
                if (files.isNotEmpty()) {
                    onFilesChosen(files)
                }
            }) {
                Text(stringResource(Res.string.choose_jpeg_button))
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = onOpenPlaylistList) {
                Text(stringResource(Res.string.playlist_list_button))
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                chooseDirectory(window = window, title = galleryDialogTitle)?.let { folder -> onOpenGallery(folder) }
            }) {
                Text(stringResource(Res.string.open_gallery_button))
            }
            if (demoDuplicating != null) {
                Spacer(Modifier.height(24.dp))
                Text(
                    stringResource(if (demoDuplicating) Res.string.welcome_demo_tab_stop_hint else Res.string.welcome_demo_tab_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (showDesktopShortcutButton) {
            OutlinedButton(
                onClick = {
                    scope.launch {
                        val created = withContext(Dispatchers.IO) { DesktopShortcut.create() }
                        Analytics.logEvent("create_desktop_shortcut", mapOf("success" to created))
                        if (created) showDesktopShortcutButton = false else showShortcutFailed = true
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
            ) {
                Text(stringResource(Res.string.welcome_desktop_shortcut_button))
            }
        }

        if (vlcInstalled == false) {
            VlcMissingBanner(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(16.dp),
            )
        }

        if (showSettings) {
            WelcomeSettingsDialog(
                window = window,
                language = language,
                onLanguageChosen = onLanguageChosen,
                autoAlignOptions = autoAlignOptions,
                onAutoAlignOptionsChosen = onAutoAlignOptionsChosen,
                audioOutputDeviceId = audioOutputDeviceId,
                onAudioOutputDeviceChosen = onAudioOutputDeviceChosen,
                halveLeftRightImages = halveLeftRightImages,
                onHalveLeftRightImagesChosen = onHalveLeftRightImagesChosen,
                mode3D = mode3D,
                onMode3DChosen = onMode3DChosen,
                demoMode = demoMode,
                onDemoModeChosen = onDemoModeChosen,
                idleMediaFile = idleMediaFile,
                idleMediaHalfWidth = idleMediaHalfWidth,
                idleMediaFailed = idleMediaFailed,
                onIdleMediaChosen = onIdleMediaChosen,
                onIdleMediaHalfWidthChosen = onIdleMediaHalfWidthChosen,
                screens = screens,
                screenMode = screenMode,
                currentScreenGdiDeviceName = currentScreenGdiDeviceName,
                fullscreenDisplayId = fullscreenDisplayId,
                onFullscreenDisplayChosen = onFullscreenDisplayChosen,
                onOpenAbout = {
                    showSettings = false
                    onOpenAbout()
                },
                onOpenFeedback = {
                    showSettings = false
                    onOpenFeedback()
                },
                onDismiss = { showSettings = false },
            )
        }

        if (showShortcutFailed) {
            AlertDialog(
                onDismissRequest = { showShortcutFailed = false },
                title = { Text(stringResource(Res.string.welcome_desktop_shortcut_failed)) },
                text = {},
                confirmButton = {
                    TextButton(onClick = { showShortcutFailed = false }) {
                        Text(stringResource(Res.string.ok))
                    }
                },
            )
        }
    }
}

/**
 * One highlighted block of the settings dialog: a tinted card whose header is a round icon on a
 * filled circle next to a bold [title], with [content] indented to line up under the title.
 */
@Composable
private fun SettingsSection(icon: ImageVector, title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            // A light primary tint + outline: surfaceVariant alone is nearly the dialog's own
            // background color, so the cards didn't stand out.
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(modifier = Modifier.padding(start = 44.dp), content = content)
    }
}

/**
 * Opened by the welcome screen's gear:app-wide language, OpenCV, display (halve left & right
 * images, 3D mode - same persisted AppViewModel values as ImageScreen's settings menu
 * toggles), audio output settings and the list of connected screens (see ScreenWatcher).
 */
@Composable
private fun WelcomeSettingsDialog(
    window: java.awt.Window,
    language: String?,
    onLanguageChosen: (String?) -> Unit,
    autoAlignOptions: AutoAlignOptions,
    onAutoAlignOptionsChosen: (AutoAlignOptions) -> Unit,
    audioOutputDeviceId: String,
    onAudioOutputDeviceChosen: (String) -> Unit,
    halveLeftRightImages: Boolean,
    onHalveLeftRightImagesChosen: (Boolean) -> Unit,
    mode3D: Boolean,
    onMode3DChosen: (Boolean) -> Unit,
    demoMode: Boolean,
    onDemoModeChosen: (Boolean) -> Unit,
    idleMediaFile: File?,
    idleMediaHalfWidth: Boolean,
    idleMediaFailed: Boolean,
    onIdleMediaChosen: (File?) -> Unit,
    onIdleMediaHalfWidthChosen: (Boolean) -> Unit,
    screens: List<ConnectedScreen>,
    screenMode: ScreenMode?,
    currentScreenGdiDeviceName: String?,
    fullscreenDisplayId: String?,
    onFullscreenDisplayChosen: (String?) -> Unit,
    onOpenAbout: () -> Unit,
    onOpenFeedback: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Enumerated once per dialog opening: spinning up a libVLC factory is too heavy to do on
    // every recomposition of the welcome screen.
    val audioDevices = remember { listAudioOutputDevices() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.image_settings_settings_label)) },
        text = {
            val scrollState = rememberScrollState()
            Box {
                Column(modifier = Modifier.verticalScroll(scrollState)) {
                    OutlinedButton(onClick = onOpenFeedback) {
                        Text(stringResource(Res.string.feedback_link_label))
                    }
                    Spacer(Modifier.height(16.dp))
                    SettingsSection(icon = Icons.Filled.Language, title = stringResource(Res.string.welcome_settings_language_label)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val currentLanguage = language ?: LocalAppLocale.current.substring(0, 2)
                            LanguageButton(label = "EN", selected = currentLanguage == "en", onClick = { onLanguageChosen("en") })
                            LanguageButton(label = "FR", selected = currentLanguage == "fr", onClick = { onLanguageChosen("fr") })
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    // Where Correct Zoom / Vertical / Homography auto align put the stereo window -
                    // same choices as the viewer's settings menu (see ViewerMenuRows).
                    SettingsSection(icon = Icons.Filled.Tune, title = stringResource(Res.string.menu_spm_window_title)) {
                        var customText by remember { mutableStateOf(TextFieldValue(autoAlignOptions.customInfinityText)) }
                        var customWindowText by remember { mutableStateOf(TextFieldValue(autoAlignOptions.customWindowText)) }
                        AutoAlignOptionsPanel(
                            autoAlignOptions,
                            onOptionsChange = {
                                // not for each character typed in the custom values
                                val sameValues = it.copy(customInfinityPercent = autoAlignOptions.customInfinityPercent, customWindowPercent = autoAlignOptions.customWindowPercent)
                                if (sameValues != autoAlignOptions) trackMenuItem("welcome_align_window_mode")
                                onAutoAlignOptionsChosen(it)
                            },
                            customText = customText,
                            onCustomTextChange = { customText = it },
                            customWindowText = customWindowText,
                            onCustomWindowTextChange = { customWindowText = it },
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(Res.string.image_settings_halve_left_right_toggle_label), modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = halveLeftRightImages, onCheckedChange = { trackMenuItem("welcome_halve_left_right"); onHalveLeftRightImagesChosen(it) })
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(Res.string.image_settings_3D_mode_toggle_label))
                            Text(
                                stringResource(Res.string.image_settings_3D_mode_help),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = mode3D, onCheckedChange = { trackMenuItem("welcome_3D_mode"); onMode3DChosen(it) })
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(Res.string.welcome_settings_demo_mode_label))
                            Text(
                                stringResource(Res.string.welcome_settings_demo_mode_help),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (screens.size < 2) {
                                Text(
                                    stringResource(Res.string.welcome_settings_demo_mode_needs_two_screens),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = demoMode, onCheckedChange = { trackMenuItem("welcome_demo_mode"); onDemoModeChosen(it) })
                    }
                    Spacer(Modifier.height(16.dp))
                    SettingsSection(icon = Icons.Filled.Wallpaper, title = stringResource(Res.string.welcome_settings_idle_label)) {
                        IdleMediaSettings(
                            window = window,
                            file = idleMediaFile,
                            halfWidth = idleMediaHalfWidth,
                            failed = idleMediaFailed,
                            onFileChosen = onIdleMediaChosen,
                            onHalfWidthChosen = onIdleMediaHalfWidthChosen,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    SettingsSection(icon = Icons.AutoMirrored.Filled.VolumeUp, title = stringResource(Res.string.image_settings_audio_output_label)) {
                        if (audioDevices.isEmpty()) {
                            Text(
                                stringResource(Res.string.welcome_settings_audio_unavailable),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        audioDevices.forEach { device ->
                            WelcomeSettingsRadioRow(device.longName, audioOutputDeviceId == device.deviceId) {
                                onAudioOutputDeviceChosen(device.deviceId)
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    SettingsSection(icon = Icons.Filled.Monitor, title = stringResource(Res.string.screens_settings_label)) {
                        ConnectedScreensSection(
                            screens,
                            screenMode,
                            currentScreenGdiDeviceName,
                            fullscreenDisplayId = fullscreenDisplayId,
                            onFullscreenDisplayChosen = { trackMenuItem("welcome_fullscreen_display"); onFullscreenDisplayChosen(it) },
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(onClick = onOpenAbout) {
                        Text(stringResource(Res.string.about_link_label))
                    }
                }
                // Only shown once the content overflows the dialog's max height, so short
                // settings lists don't get an empty scrollbar track. Offset by AlertDialog's 24dp
                // content padding so it hugs the dialog's right edge instead of the text column's.
                if (scrollState.maxValue > 0) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .wrapContentWidth(Alignment.End)
                            .offset(x = 24.dp)
                            .width(windowsScrollbarStyle.thickness)
                            .background(windowsScrollbarTrackColor),
                    ) {
                        CompositionLocalProvider(LocalScrollbarStyle provides windowsScrollbarStyle) {
                            VerticalScrollbar(
                                adapter = rememberScrollbarAdapter(scrollState),
                                modifier = Modifier.fillMaxHeight(),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            OutlinedButton(onClick = onDismiss) { Text(stringResource(Res.string.ok)) }
        },
    )
}

/**
 * The idle screen's photo or video. None chosen: a button to choose one. One chosen: its name, whether
 * it's half-width, and a round cross that removes it, going back to the default logo.
 */
@Composable
private fun IdleMediaSettings(
    window: java.awt.Window,
    file: File?,
    halfWidth: Boolean,
    failed: Boolean,
    onFileChosen: (File?) -> Unit,
    onHalfWidthChosen: (Boolean) -> Unit,
) {
    val chooseLabel = stringResource(Res.string.welcome_settings_idle_choose)
    Text(stringResource(Res.string.welcome_settings_idle_help), style = MaterialTheme.typography.bodySmall)
    Spacer(Modifier.height(8.dp))
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            file?.name ?: stringResource(Res.string.welcome_settings_idle_default),
            modifier = Modifier.weight(1f),
            fontWeight = FontWeight.SemiBold,
        )
        if (file != null) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .clickable { trackMenuItem("welcome_idle_reset"); onFileChosen(null) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(Res.string.welcome_settings_idle_reset),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
    if (file != null && failed) {
        Text(
            stringResource(Res.string.welcome_settings_idle_failed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    if (file != null) {
        val toggle = { value: Boolean -> trackMenuItem("welcome_idle_half_width"); onHalfWidthChosen(value) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .toggleable(value = halfWidth, role = Role.Checkbox, onValueChange = toggle)
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A null onCheckedChange drops the 48dp touch target (the whole row toggles instead); the
            // offset cancels the checkbox's own 2dp padding, so its box lines up with the file name.
            Checkbox(checked = halfWidth, onCheckedChange = null, modifier = Modifier.offset(x = (-2).dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.welcome_settings_idle_half_width))
        }
    } else {
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = {
            trackMenuItem("welcome_idle_choose")
            chooseFile(window, chooseLabel, (PhotoExtensions + VideoExtensions).toTypedArray())?.let(onFileChosen)
        }) { Text(chooseLabel) }
    }
}

@Composable
private fun LanguageButton(label: String, selected: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        border = if (selected) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else {
            ButtonDefaults.outlinedButtonBorder(enabled = true)
        },
        colors = if (selected) {
            ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary)
        } else {
            ButtonDefaults.outlinedButtonColors()
        },
    ) {
        Text(label)
    }
}
