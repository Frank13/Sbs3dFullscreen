package fr.camera3d.camera.feature_playlists.ui

// SHARED FILE: kept identical between CameraSync3D (Android, source of truth) and sbs3Dfullscreen
// (Windows). The whole playlist item editor screen layout (PlaylistItemFragment on Android,
// PlaylistItemScreen.kt on Windows), so both apps show the same rows in the same order. Only what
// really differs between the platforms is passed in by the caller: the media preview (Windows draws
// video thumbnails itself, Android opens the anaglyph editor on a photo click) and the image drawn
// behind the comment style preview. Must stay free of android.* imports. Sync via tools/sync-from-android.ps1.

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.camera3d.camera.common.ui_components.ScreenWith3dotMenuAndSnackbar
import fr.camera3d.camera.feature_playlists.domain.FullscreenScroll
import fr.camera3d.camera.feature_playlists.domain.PlaylistItem
import fr.camera3d.camera.feature_playlists.domain.TextStyleConfig

/** Edit callbacks of the playlist item editor screen */
class PlaylistItemScreenCallbacks(
    val onModifyComment: (String) -> Boolean,
    val onModifyCommentStyle: (TextStyleConfig) -> Boolean,
    val onModifyCommentZPercent: (Float) -> Boolean,
    val onModifyDuration: (Int) -> Boolean,
    val onModifyHalfWidth: (Boolean) -> Unit,
    val onModifyMuted: (Boolean) -> Unit,
    val onModifyFullscreenScroll: (FullscreenScroll) -> Unit,
    val onDelete: () -> Boolean,
    val onGoBack: () -> Boolean,
)

/**
 * The playlist item editor screen. Shows nothing but the top bar while [photo] is null (not loaded yet).
 * @param media the photo/video preview at the top of the screen
 * @param textStyleEditorStrings labels of the comment style editor opened by the icon right of a photo's comment
 * @param commentStylePreviewBackground drawn behind the comment in the style editor preview (e.g. the item's left image), black if none
 */
@Composable
fun PortablePlaylistItemScreen(
    photo: PlaylistItem?,
    isPlaylistAutomated: Boolean,
    callbacks: PlaylistItemScreenCallbacks,
    strings: PlaylistItemScreenStrings,
    textStyleEditorStrings: TextStyleEditorStrings,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    navigationIcon: @Composable () -> Unit = {},
    media: @Composable (PlaylistItem) -> Unit = { ComposableItemPhoto(it.imageUriString) },
    commentStylePreviewBackground: @Composable BoxScope.(PlaylistItem) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    ScreenWith3dotMenuAndSnackbar(
        screenTitle = if (photo?.isVideo == true) strings.editVideoTitle else strings.editPictureTitle,
        navigationIcon = navigationIcon,
        actionsContent = {
            ComposableItemMenu(onDelete = callbacks.onDelete, onGoBack = callbacks.onGoBack, strings = strings)
        },
        bottomBar = {},
        snackbarHostState = snackbarHostState,
        screenContent = {
            if (photo != null) {
                media(photo)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        ComposableItemComment(photo.comment, isVideo = photo.isVideo, onModifyComment = callbacks.onModifyComment, strings = strings)
                    }
                    if (!photo.isVideo) {
                        ComposableEditTextStyleIcon(
                            label = strings.commentStyle,
                            titleText = "",
                            titleStyle = TextStyleConfig.TITLE_DEFAULT,
                            subtitleText = "",
                            subtitleStyle = TextStyleConfig.SUBTITLE_DEFAULT,
                            editingTarget = TextStyleTarget.COMMENT,
                            zPercent = photo.commentZPercent,
                            zDocumentation = strings.commentZDocumentation,
                            strings = textStyleEditorStrings,
                            onSave = callbacks.onModifyCommentStyle,
                            onSaveZPercent = callbacks.onModifyCommentZPercent,
                            commentText = photo.comment.ifEmpty { strings.comment },
                            commentStyle = photo.commentStyle ?: initialCommentStyle(photo),
                            previewBackground = { commentStylePreviewBackground(photo) },
                        )
                    }
                }
                if (!photo.isVideo) {
                    ComposableItemDuration(photo.durationS, snackbarHostState, scope, callbacks.onModifyDuration, strings, isManualMode = !isPlaylistAutomated)
                }
                ComposableItemHalfWidth(photo.isHalfWidth, isVideo = photo.isVideo, onModifyHalfWidth = callbacks.onModifyHalfWidth, strings = strings)
                if (!photo.isVideo) {
                    ComposableItemFullscreenScroll(photo.fullscreenScroll, isAutomated = isPlaylistAutomated, onModifyFullscreenScroll = callbacks.onModifyFullscreenScroll, strings = strings)
                }
                if (photo.isVideo) {
                    ComposableItemMuted(photo.isMuted, onModifyMuted = callbacks.onModifyMuted, strings = strings)
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    )
}

/** Style the comment style editor starts from when the item has none yet: the default one, keeping the legacy commentColor */
private fun initialCommentStyle(photo: PlaylistItem): TextStyleConfig {
    val legacyColor = photo.commentColor.takeIf { it.matches(Regex("#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})")) }
    return if (legacyColor != null) TextStyleConfig.COMMENT_DEFAULT.copy(colorHex = legacyColor) else TextStyleConfig.COMMENT_DEFAULT
}
