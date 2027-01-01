import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import sbs3dViewer.resources.Res
import sbs3dViewer.resources.align_save_button
import sbs3dViewer.resources.cancel
import sbs3dViewer.resources.exif_update_failed
import sbs3dViewer.resources.exif_updated
import sbs3dViewer.resources.image_settings_exit_fullscreen_label
import sbs3dViewer.resources.image_settings_next_label
import sbs3dViewer.resources.image_settings_previous_label
import sbs3dViewer.resources.playlist_play_button
import sbs3dViewer.resources.remote_control_position
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

/**
 * Content of the 2D "remote control" window Main.kt opens on the original display while the
 * fullscreen SBS viewer runs on another one (see Main.kt's remoteControlBounds): round
 * Previous/Next/Exit buttons, the viewer's settings menu (see [RemoteMenuPanel] - the 3D viewer
 * hides its own in this mode) and - for a photo or an aligned video - the info panel beside it, always shown and in
 * plain 2D ([InfoPanel] with `stereo = false`), driving the same [photoToolActions] as the viewer.
 * Vertically scrollable, since the menu + info panel can be taller than this window. A plain 2D
 * window, so its messages are ordinary 2D toasts (the "3D toasts only" rule is for the viewer).
 * While the "Copy from image" tool is active, [RemoteCopyEditor] takes the whole window instead.
 */
@Composable
fun RemoteControlContent(
    viewModel: AppViewModel,
    photoToolActions: PhotoToolActions,
    deletePromptShown: Boolean,
    onDeletePromptDismissed: () -> Unit,
    photoUnreadable: Boolean,
    onCtrlZoomed: () -> Unit,
    onRequestKeyboardFocus: () -> Unit,
    onExitFullscreen: () -> Unit,
    onToggleDepthMap: (() -> Unit)?,
    onDialogOpenChanged: (Boolean) -> Unit,
    videoAudioDevices: List<AudioDevice>,
    onShareChosen: (Share.ShareType, Share.Destination) -> Unit,
) {
    var exifUpdatedToken by remember { mutableStateOf(0) }
    var exifFailedToken by remember { mutableStateOf(0) }
    var infoPanelDialogOpen by remember { mutableStateOf(false) }
    var menuDialogOpen by remember { mutableStateOf(false) }
    LaunchedEffect(infoPanelDialogOpen, menuDialogOpen, deletePromptShown) {
        onDialogOpenChanged(infoPanelDialogOpen || menuDialogOpen || deletePromptShown)
    }
    val scrollState = rememberScrollState()
    Box(modifier = Modifier.fillMaxSize().background(RemoteBackground)) {
        val copyFile = viewModel.currentImage.takeIf { viewModel.photoTools.copyFromImageMode }
        if (copyFile != null) {
            RemoteCopyEditor(viewModel, copyFile, photoToolActions, onCtrlZoomed, onRequestKeyboardFocus, onDialogOpenChanged)
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(end = windowsScrollbarStyle.thickness),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (viewModel.awaitingPlaylistStart) {
                        // Automated playlist waiting on its black start screen (see PlaylistStartScreen):
                        // the viewer shows no button in this mode, so Play lives here.
                        RemoteRoundButton(Icons.Filled.PlayArrow, stringResource(Res.string.playlist_play_button)) {
                            Analytics.logEvent("remote_control_button", mapOf("button" to "play"))
                            viewModel.startPlaylist()
                        }
                    } else {
                        RemoteRoundButton(Icons.AutoMirrored.Filled.NavigateBefore, stringResource(Res.string.image_settings_previous_label)) {
                            Analytics.logEvent("remote_control_button", mapOf("button" to "previous"))
                            viewModel.showPreviousImage()
                        }
                        RemoteRoundButton(Icons.AutoMirrored.Filled.NavigateNext, stringResource(Res.string.image_settings_next_label)) {
                            Analytics.logEvent("remote_control_button", mapOf("button" to "next"))
                            viewModel.showNextImage()
                        }
                    }
                    RemoteRoundButton(Icons.Filled.FullscreenExit, stringResource(Res.string.image_settings_exit_fullscreen_label)) {
                        Analytics.logEvent("remote_control_button", mapOf("button" to "exit"))
                        onExitFullscreen()
                    }
                    Spacer(Modifier.width(8.dp))
                    // Only for a plain photo/video selection: a playlist's index also counts its
                    // title/end slides, so "n / total" would read wrong there.
                    // Position/total follow the menu's photo filters (favorites only, best of each,
                    // exclude stereo issues): only the photos Next/Previous can reach are counted.
                    // exifUpdatedToken is a key so toggling a favorite/warning flag here recounts.
                    if (viewModel.playingPlaylist == null) {
                        val position = remember(
                            viewModel.imageFiles, viewModel.currentImageIndex, viewModel.keepBestOfEachOnly,
                            viewModel.favoritesOnly, viewModel.excludeStereoIssues, exifUpdatedToken,
                        ) { viewModel.visiblePosition() }
                        if (position != null && position.second > 1) {
                            Text(
                                stringResource(Res.string.remote_control_position, position.first, position.second),
                                color = Color.White,
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                }
                val file = viewModel.currentImage
                val isVideo = viewModel.screen == Screen.VideoView ||
                    (viewModel.playlistSlideKind == PlaylistSlideKind.PHOTO && viewModel.currentPlaylistItem?.isVideo == true)
                val isPhotoSlide = viewModel.screen == Screen.ImageView &&
                    (viewModel.playlistSlideKind == null || viewModel.playlistSlideKind == PlaylistSlideKind.PHOTO) &&
                    viewModel.currentPlaylistItem?.isVideo != true
                Row(modifier = Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.Top) {
                    RemoteMenuPanel(
                        viewModel = viewModel,
                        isPhotoSlide = isPhotoSlide && file != null,
                        isVideo = isVideo,
                        videoAudioDevices = videoAudioDevices,
                        onShareChosen = onShareChosen,
                        onToggleDepthMap = onToggleDepthMap,
                        onDialogOpenChanged = { menuDialogOpen = it },
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        if (file != null && (isPhotoSlide || (viewModel.screen == Screen.VideoView && isAlignedVideo(file)))) {
                            val tools = viewModel.photoTools
                            InfoPanel(
                                file,
                                mode3D = false,
                                contentFullWidth = viewModel.halveLeftRightImages,
                                onDialogOpenChanged = { infoPanelDialogOpen = it },
                                onExifUpdated = { exifUpdatedToken++ },
                                onExifUpdateFailed = { exifFailedToken++ },
                                tools = PhotoToolsUiState(
                                    hasAlignedPreview = tools.alignedPreview != null,
                                    isAligning = viewModel.isAligning,
                                    manualAlignMode = tools.manualAlignMode,
                                    hasManualOffset = tools.manualAlignOffsetX != 0f || tools.manualAlignOffsetY != 0f,
                                    cropMode = tools.cropMode,
                                    hasCropRect = tools.cropRect != null,
                                    spotIssuesMode = tools.spotIssuesMode,
                                    hasSpotIssueRects = tools.spotIssueRects.isNotEmpty(),
                                    clickAlignMode = tools.clickAlignMode,
                                    hasClickAlignPoints = tools.clickAlignLeftPoint != null && tools.clickAlignRightPoint != null,
                                    copyFromImageMode = tools.copyDirection != null,
                                        photoUnreadable = photoUnreadable,
                                        videoAlignProgress = viewModel.videoAlignProgress,
                                        videoAlignOptions = viewModel.videoAlignOptions,
                                ),
                                actions = photoToolActions,
                                showEditTools = viewModel.playingPlaylist == null,
                                stereo = false,
                                deletePromptShown = deletePromptShown,
                            )
                            if (deletePromptShown) {
                                DeletePhotoDialog(file, mode3D = false, photoToolActions, onDismiss = onDeletePromptDismissed)
                            }
                        } else if (file != null) {
                            Text(file.name, color = Color.White, modifier = Modifier.padding(start = 24.dp, bottom = 24.dp))
                        }
                    }
                }
            }
            if (scrollState.maxValue > 0) {
                WindowsVerticalScrollbar(
                    adapter = rememberScrollbarAdapter(scrollState),
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }
        }
        RemoteToast(exifUpdatedToken, stringResource(Res.string.exif_updated))
        RemoteToast(exifFailedToken, stringResource(Res.string.exif_update_failed))
    }
}

/**
 * The "Copy from image" tool while the viewer runs on another display: the photo is edited here in
 * plain 2D, both eye-halves side by side, with the very same [ImageScreen] the viewer uses when its
 * own 3D is off, while the viewer only shows the result live (see ImageScreen's copyDisplayOnly).
 * Cancel/Save go below rather than above the photo: Stereo3DCursorHost compares its own local mouse
 * positions with window-space rects, so it must start at the window's top-left corner.
 */
@Composable
private fun RemoteCopyEditor(
    viewModel: AppViewModel,
    file: File,
    photoToolActions: PhotoToolActions,
    onCtrlZoomed: () -> Unit,
    onRequestKeyboardFocus: () -> Unit,
    onDialogOpenChanged: (Boolean) -> Unit,
) {
    val tools = viewModel.photoTools
    // This window can be closed with one of the tool's dialogs still up.
    DisposableEffect(Unit) { onDispose { onDialogOpenChanged(false) } }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            ImageScreen(
                file,
                checkLikelySideBySide = false,
                halveLeftRightImages = viewModel.halveLeftRightImages,
                mode3D = false,
                copyDirection = tools.copyDirection,
                copyAlignLeftPoint = tools.copyAlignLeftPoint,
                copyAlignRightPoint = tools.copyAlignRightPoint,
                copyMask = tools.copyMask,
                copyLayers = tools.copyLayers,
                copyRealignPrompt = tools.copyRealignPrompt,
                copyExitPrompt = tools.copyExitPrompt,
                copyUnalignedPreview = tools.copyUnalignedPreview,
                copyBrushRadius = tools.copyBrushRadius,
                copyBrush = tools.copyBrush,
                isAligning = viewModel.isAligning,
                photoToolActions = photoToolActions,
                onCtrlZoomed = onCtrlZoomed,
                onRequestKeyboardFocus = onRequestKeyboardFocus,
                onDialogShownChanged = onDialogOpenChanged,
                showSettingsMenu = false,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        ) {
            // derivedStateOf: every brush stroke bumps the mask's version, only the first one matters here.
            val hasPainting by remember { derivedStateOf { tools.allCopyLayers.isNotEmpty() } }
            Button(
                onClick = photoToolActions.onCancelCopyFromImage,
                enabled = !viewModel.isAligning,
                modifier = Modifier.focusProperties { canFocus = false },
            ) { Text(stringResource(Res.string.cancel)) }
            Button(
                onClick = photoToolActions.onSaveCopyFromImage,
                enabled = hasPainting && !viewModel.isAligning,
                modifier = Modifier.focusProperties { canFocus = false },
            ) { Text(stringResource(Res.string.align_save_button)) }
        }
    }
}

/**
 * The 3D viewer's settings menu (ImageScreen's SettingsMenuHalf / VideoScreen's
 * VideoSettingsMenuHalf), moved into the remote window - always expanded, no gear. Previous/Next/
 * Exit and "Info panel" are left out: the round buttons above and the always-shown info panel
 * already cover them. "3D mode" is left out too: this 2D window never shrinks anything. The Settings/Share dialogs are plain 2D ones (mode3D = false).
 */
@Composable
private fun RemoteMenuPanel(
    viewModel: AppViewModel,
    isPhotoSlide: Boolean,
    isVideo: Boolean,
    videoAudioDevices: List<AudioDevice>,
    onShareChosen: (Share.ShareType, Share.Destination) -> Unit,
    onToggleDepthMap: (() -> Unit)?,
    onDialogOpenChanged: (Boolean) -> Unit,
) {
    var showShareDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var audioOutputExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(showShareDialog, showSettingsDialog) { onDialogOpenChanged(showShareDialog || showSettingsDialog) }
    // Same rows as the 3D menus (see ViewerMenuRows), minus Previous/Next/Exit/"Info panel"/"3D mode".
    SettingsMenuPanel(mode3D = false, shiftPercent = 0f) {
        ViewerMenuRows(
            mode3D = false,
            // Not offered while a playlist plays: its items are always all shown (see
            // AppViewModel.anyPhotoFilterActive).
            photoFilters = if ((isPhotoSlide || isVideo) && viewModel.playingPlaylist == null) PhotoFilterMenu(
                viewModel.keepBestOfEachOnly, viewModel.favoritesOnly, viewModel.excludeStereoIssues,
                viewModel::onKeepBestOfEachOnlyChosen, viewModel::onFavoritesOnlyChosen, viewModel::onExcludeStereoIssuesChosen,
            ) else null,
            halveLeftRightImages = viewModel.halveLeftRightImages,
            onHalveLeftRightImagesChosen = viewModel::onHalveLeftRightImagesChosen,
            // Hidden: this 2D window never shrinks its controls, so the toggle here would only
            // ever show "off" (mode3D = false above) and mislead the user.
            onMode3DChosen = null,
            onOpenSettings = if (isPhotoSlide) ({ showSettingsDialog = true }) else null,
            onOpenShare = if (isPhotoSlide) ({ showShareDialog = true }) else null,
            onToggleDepthMap = onToggleDepthMap.takeIf { isPhotoSlide },
            showDisparityShortcut = isPhotoSlide && viewModel.playingPlaylist == null,
            audioOutput = if (isVideo) AudioOutputMenu(
                videoAudioDevices, viewModel.audioOutputDeviceId, audioOutputExpanded,
                { audioOutputExpanded = !audioOutputExpanded }, viewModel::onAudioOutputDeviceChosen,
            ) else null,
        )
    }
    if (showShareDialog) {
        ShareTypeDialog(
            mode3D = false,
            initialType = viewModel.share.lastType,
            initialDestination = viewModel.share.lastDestination,
            onConfirm = { type, destination ->
                showShareDialog = false
                onShareChosen(type, destination)
            },
            onDismiss = { showShareDialog = false },
        )
    }
    if (showSettingsDialog) {
        SettingsDialog(
            mode3D = false,
            manualAlignStepPercent = viewModel.manualAlignStepPercent,
            onManualAlignStepPercentChosen = viewModel::onManualAlignStepPercentChosen,
            // Not while a playlist plays, like the align tools it applies to.
            autoAlignMenu = if (viewModel.playingPlaylist == null) {
                AutoAlignOptionsMenu(viewModel.autoAlignOptions, viewModel::onAutoAlignOptionsChosen)
            } else null,
            onDismiss = { showSettingsDialog = false },
        )
    }
}

/** Round icon button on a filled circular background. */
@Composable
private fun RemoteRoundButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(28.dp))
    }
}

/** Flashes [message] at the bottom for 3 s each time [token] is bumped past 0 - same look as ScreenConnectedToast. */
@Composable
private fun RemoteToast(token: Int, message: String) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(token) {
        if (token == 0) return@LaunchedEffect
        visible = true
        delay(3000.milliseconds)
        visible = false
    }
    Box(modifier = Modifier.fillMaxSize().padding(bottom = 32.dp), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xE0323232))
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Text(message, color = Color.White)
            }
        }
    }
}

private val RemoteBackground = Color(0xFF1E1E1E)
