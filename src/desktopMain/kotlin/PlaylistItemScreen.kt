import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.camera3d.camera.feature_playlists.domain.FullscreenScroll
import fr.camera3d.camera.feature_playlists.domain.PlaylistItem
import fr.camera3d.camera.feature_playlists.domain.TextStyleConfig
import fr.camera3d.camera.feature_playlists.ui.ComposableItemPhoto
import fr.camera3d.camera.feature_playlists.ui.PlaylistItemScreenCallbacks
import fr.camera3d.camera.feature_playlists.ui.PlaylistItemScreenStrings
import fr.camera3d.camera.feature_playlists.ui.PortablePlaylistItemScreen
import org.jetbrains.compose.resources.stringResource
import sbs3dViewer.resources.*

/**
 * Playlist item detail screen: CameraSync3D's PlaylistItemFragment layout, shared verbatim through
 * PortablePlaylistItemScreen (synced from Android via tools/sync-from-android.ps1, Android being the
 * reference). Desktop-specific: a back arrow (no system back button), a libVLC video thumbnail (Coil
 * can't decode video frames on desktop), a photo that isn't clickable (no desktop equivalent of
 * Android's anaglyph editor), and the comment style preview drawn over the photo's left eye decoded here.
 */
@Composable
fun PlaylistItemScreen(
    photo: PlaylistItem,
    isPlaylistManual: Boolean,
    onBack: () -> Unit,
    onModifyComment: (String) -> Boolean,
    onModifyCommentZPercent: (Float) -> Boolean,
    onModifyCommentStyle: (TextStyleConfig) -> Boolean,
    onModifyDuration: (Int) -> Boolean,
    onModifyHalfWidth: (Boolean) -> Unit,
    onModifyMuted: (Boolean) -> Unit,
    onModifyFullscreenScroll: (FullscreenScroll) -> Unit,
    onDelete: () -> Boolean,
    // A failed background write of the playlist - see PlaylistEditorState.writeError.
    writeError: PlaylistEditorState.WriteError? = null,
    onWriteErrorShown: () -> Unit = {},
) {
    val snackbarHostState = remember { SnackbarHostState() }
    PlaylistWriteErrorSnackbar(writeError, onWriteErrorShown, snackbarHostState)

    val strings = PlaylistItemScreenStrings(
        ok = stringResource(Res.string.ok),
        saveButton = stringResource(Res.string.save_button),
        cancel = stringResource(Res.string.cancel),
        comment = stringResource(Res.string.comment),
        editComment = stringResource(Res.string.edit_comment),
        copyCommentToClipboard = stringResource(Res.string.copy_comment_to_clipboard),
        pressHereToSetAComment = stringResource(Res.string.press_here_to_set_a_comment),
        pressHereToSetAVideoComment = stringResource(Res.string.press_here_to_set_a_video_comment),
        zAltitudePercent = stringResource(Res.string.z_altitude_percent),
        commentZDocumentation = stringResource(Res.string.comment_z),
        commentStyle = stringResource(Res.string.text_style_comment_style),
        editZAltitudePercent = stringResource(Res.string.edit_z_altitude_percent),
        errorZMustBeAFloat = stringResource(Res.string.error_z_must_be_a_float),
        duration = stringResource(Res.string.duration),
        editDuration = stringResource(Res.string.edit_duration),
        usePlaylistDefaultValue = stringResource(Res.string.use_playlist_default_value),
        durationMustBePositive = stringResource(Res.string.duration_must_be_positive),
        durationManualModeWarning = stringResource(Res.string.duration_manual_mode_warning),
        halfWidth = stringResource(Res.string.ishalfwidth),
        halfWidthDocumentation = stringResource(Res.string.half_width_documentation),
        halfWidthDocumentationVideo = stringResource(Res.string.half_width_documentation_video),
        muted = stringResource(Res.string.muted),
        mutedDocumentation = stringResource(Res.string.muted_documentation),
        fullscreenScroll = stringResource(Res.string.fullscreen_scroll),
        fullscreenScrollDocumentation = stringResource(Res.string.fullscreen_scroll_documentation),
        fullscreenScrollManualModeWarning = stringResource(Res.string.fullscreen_scroll_manual_mode_warning),
        fullscreenScrollUpLeft = stringResource(Res.string.fullscreen_scroll_up_left),
        fullscreenScrollDownRight = stringResource(Res.string.fullscreen_scroll_down_right),
        deletePhotoOption = stringResource(
            if (photo.isVideo) Res.string.playlist_item_delete_option_video else Res.string.delete_photo
        ),
        editPictureTitle = stringResource(Res.string.edit_picture),
        editVideoTitle = stringResource(Res.string.edit_video),
    )

    PortablePlaylistItemScreen(
        photo = photo,
        isPlaylistAutomated = !isPlaylistManual,
        callbacks = PlaylistItemScreenCallbacks(
            onModifyComment = onModifyComment,
            onModifyCommentStyle = { style ->
                Analytics.logEvent("text_style_saved", mapOf("target" to "comment"))
                onModifyCommentStyle(style)
            },
            onModifyCommentZPercent = onModifyCommentZPercent,
            onModifyDuration = onModifyDuration,
            onModifyHalfWidth = onModifyHalfWidth,
            onModifyMuted = onModifyMuted,
            onModifyFullscreenScroll = { newScroll ->
                Analytics.logEvent("fullscreen_scroll_set", mapOf("direction" to newScroll.name.lowercase()))
                onModifyFullscreenScroll(newScroll)
            },
            onDelete = {
                Analytics.logEvent("menu_item_click", mapOf("item" to "delete_photo"))
                onDelete()
            },
            onGoBack = { onBack(); true },
        ),
        strings = strings,
        textStyleEditorStrings = textStyleEditorStrings(),
        snackbarHostState = snackbarHostState,
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(Res.string.playlist_back_button),
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
        },
        media = { item ->
            if (item.isVideo) {
                ComposableVideoThumbnail(
                    file = playlistItemFile(item.imageUriString),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                )
            } else {
                ComposableItemPhoto(item.imageUriString)
            }
        },
        // whole picture fitted in the preview, even for a "force fullscreen by scrolling" photo, so the
        // comment is judged against all of it (same as Android's PlaylistItemFragment)
        commentStylePreviewBackground = { item ->
            LastImagePreviewBackground(playlistItemFile(item.imageUriString), item, filled = false)
        },
    )
}
