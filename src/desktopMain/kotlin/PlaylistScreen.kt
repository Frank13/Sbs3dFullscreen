import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import fr.camera3d.camera.feature_playlists.domain.CreditsPlacement
import fr.camera3d.camera.feature_playlists.domain.FullscreenScroll
import fr.camera3d.camera.feature_playlists.domain.Playlist
import fr.camera3d.camera.feature_playlists.domain.PlaylistItem
import fr.camera3d.camera.feature_playlists.domain.GoogleFontStyle
import fr.camera3d.camera.feature_playlists.domain.TextStyleConfig
import fr.camera3d.camera.feature_playlists.ui.ComposablePlaylistItem
import fr.camera3d.camera.feature_playlists.ui.PlaylistScreenCallbacks
import fr.camera3d.camera.feature_playlists.ui.PlaylistScreenStrings
import fr.camera3d.camera.feature_playlists.ui.PortablePlaylistScreen
import fr.camera3d.camera.feature_playlists.ui.GoogleFontPickerStrings
import fr.camera3d.camera.feature_playlists.ui.TextStyleEditorStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import sbs3dViewer.resources.*
import java.awt.Desktop
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Playlist editor screen: CameraSync3D's PlaylistFragment layout, shared verbatim through
 * PortablePlaylistScreen (synced from Android via tools/sync-from-android.ps1, Android being the
 * reference) so the two apps show the same screen. Only the desktop-specific parts are passed in:
 * the Play/Add buttons, video thumbnails (Coil can't decode video frames on desktop), the last image
 * behind the credits style preview, the logo of the title slide, the index recovery banner, the
 * scrollbar and the Analytics events.
 */
@Composable
fun PlaylistScreen(
    playlist: Playlist,
    onAddPhotos: () -> Unit,
    onAddMusic: () -> Unit,
    onRemoveSoundtrackItem: (Int) -> Unit,
    onPlay: () -> Boolean,
    onBack: () -> Unit,
    onEditName: (String) -> Boolean,
    canRenamePlaylist: (String) -> Boolean,
    onModifyDefaultDuration: (Long) -> Boolean,
    onModifyIsAutomated: (Boolean) -> Boolean,
    onModifyScrollSpeedLimitPercent: (Float) -> Boolean,
    onModifySubtitle: (String) -> Boolean,
    onModifyTitleZPercent: (Float) -> Boolean,
    onModifySubtitleZPercent: (Float) -> Boolean,
    onModifyTitleStyle: (TextStyleConfig) -> Boolean,
    onModifySubtitleStyle: (TextStyleConfig) -> Boolean,
    onModifyCredits: (String) -> Boolean,
    onModifyCreditsZPercent: (Float) -> Boolean,
    onModifyCreditsStyle: (TextStyleConfig) -> Boolean,
    onModifyCreditsPlacement: (CreditsPlacement) -> Boolean,
    onModifyIsCommentTts: (Boolean) -> Boolean,
    onModifyTtsLanguage: (String) -> Boolean,
    onModifyEmbedFonts: (Boolean) -> Boolean,
    onReorderPhotos: (List<PlaylistItem>) -> Unit,
    onDelete: () -> Boolean,
    onOpenPlaylistItem: (Int) -> Unit,
    // Non-null when the playlist's index couldn't be read - see PlaylistEditorState.indexRecovery.
    indexRecovery: PlaylistEditorState.IndexRecovery? = null,
    onRestoreIndex: suspend () -> Boolean = { false },
    onDismissIndexRecovery: () -> Unit = {},
    // A failed background write of this playlist - see PlaylistEditorState.writeError.
    writeError: PlaylistEditorState.WriteError? = null,
    onWriteErrorShown: () -> Unit = {},
    // Non-null right after importing a folder that had no index - see PlaylistEditorState.indexCreatedNotice.
    indexCreatedNotice: Int? = null,
    onIndexCreatedNoticeShown: () -> Unit = {},
    // Hoisted by Main.kt so the scroll position survives opening a playlist item and coming back.
    lazyListState: LazyListState = rememberLazyListState(),
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val vlcMissingToast = stringResource(Res.string.vlc_missing_cannot_play_toast)
    val indexRestoredToast = stringResource(Res.string.playlist_index_restored)
    val indexRestoreFailedToast = stringResource(Res.string.playlist_index_restore_failed)
    PlaylistWriteErrorSnackbar(writeError, onWriteErrorShown, snackbarHostState)
    PlaylistIndexCreatedSnackbar(indexCreatedNotice, onIndexCreatedNoticeShown, snackbarHostState)

    val strings = PlaylistScreenStrings(
        ok = stringResource(Res.string.ok),
        saveButton = stringResource(Res.string.save_button),
        cancel = stringResource(Res.string.cancel),
        name = stringResource(Res.string.name),
        editPlaylistName = stringResource(Res.string.edit_playlist_name),
        playlistNameAlreadyExists = stringResource(Res.string.playlist_name_already_exists),
        noModificationMade = stringResource(Res.string.no_modification_made),
        nameCannotBeEmpty = stringResource(Res.string.name_cannot_be_empty),
        playlistRenamed = stringResource(Res.string.playlist_renamed),
        cannotSavePlaylist = stringResource(Res.string.cannot_save_playlist),
        errorWhileSavingPlaylist = stringResource(Res.string.error_while_saving_playlist),
        subtitle = stringResource(Res.string.subtitle),
        pressHereToSetASubtitle = stringResource(Res.string.press_here_to_set_a_subtitle),
        editSubtitle = stringResource(Res.string.edit_subtitle),
        titleZ = stringResource(Res.string.title_z),
        subtitleZ = stringResource(Res.string.subtitle_z),
        credits = stringResource(Res.string.credits),
        pressHereToSetCredits = stringResource(Res.string.press_here_to_set_credits),
        editCredits = stringResource(Res.string.edit_credits),
        creditsZ = stringResource(Res.string.credits_z),
        creditsPlacement = stringResource(Res.string.credits_placement),
        creditsPlacementEndSlide = stringResource(Res.string.credits_placement_end_slide),
        creditsPlacementLastImage = stringResource(Res.string.credits_placement_last_image),
        automatedSlideshow = stringResource(Res.string.automated_slideshow),
        defaultDuration = stringResource(Res.string.default_duration),
        modifySlideshowDefaultDurationBetweenImages = stringResource(Res.string.modify_slideshow_default_duration_between_images),
        defaultDurationShouldBe0And60000Ms = stringResource(Res.string.default_duration_should_be_0_and_60_000_ms),
        scrollSpeedLimit = stringResource(Res.string.scroll_speed_limit),
        modifyScrollSpeedLimit = stringResource(Res.string.modify_scroll_speed_limit),
        scrollSpeedLimitDocumentation = stringResource(Res.string.scroll_speed_limit_documentation),
        scrollSpeedLimitShouldBe0And100 = stringResource(Res.string.scroll_speed_limit_should_be_0_and_100),
        deletePlaylistOption = stringResource(Res.string.delete_playlist_option),
        deletePlaylistConfirmTitle = stringResource(Res.string.delete_playlist_confirm_title),
        deletePlaylistConfirmOk = stringResource(Res.string.delete_playlist_confirm_ok),
        deletePlaylistConfirmMessage = stringResource(Res.string.playlist_delete_confirm_message),
        editTitle = stringResource(Res.string.playlist_edit_title),
        sectionTitles = stringResource(Res.string.playlist_section_titles),
        sectionSoundtrack = stringResource(Res.string.soundtrack_title),
        sectionSlideshow = stringResource(Res.string.playlist_section_slideshow),
        sectionComments = stringResource(Res.string.playlist_section_comments),
        sectionPhotos = stringResource(Res.string.playlist_section_photos),
        titleStyle = stringResource(Res.string.text_style_title_style),
        subtitleStyle = stringResource(Res.string.text_style_subtitle_style),
        creditsStyle = stringResource(Res.string.text_style_credits_style),
        soundtrackDocumentation = stringResource(Res.string.soundtrack_documentation),
        soundtrackEmpty = stringResource(Res.string.soundtrack_empty),
        soundtrackRemove = stringResource(Res.string.soundtrack_remove),
        soundtrackRemoveConfirmTitle = stringResource(Res.string.soundtrack_remove_confirm_title),
        soundtrackRemoveConfirmMessage = stringResource(Res.string.soundtrack_remove_confirm_message),
        commentTts = stringResource(Res.string.comment_tts),
        commentTtsDocumentation = stringResource(Res.string.comment_tts_documentation),
        ttsLanguage = stringResource(Res.string.tts_language),
        ttsLanguageDefault = stringResource(Res.string.tts_language_default),
        embedFonts = stringResource(Res.string.embed_fonts),
        embedFontsDocumentation = stringResource(Res.string.embed_fonts_documentation),
    )

    val textStyleEditorStrings = textStyleEditorStrings()

    val callbacks = PlaylistScreenCallbacks(
        onEditName = onEditName,
        canRenamePlaylist = canRenamePlaylist,
        onModifyDefaultDuration = onModifyDefaultDuration,
        onReorderPhotos = onReorderPhotos,
        onOpenPlaylistItem = onOpenPlaylistItem,
        onDelete = {
            Analytics.logEvent("menu_item_click", mapOf("item" to "delete_playlist"))
            onDelete()
        },
        onGoBack = { onBack(); true },
        onModifyIsAutomated = onModifyIsAutomated,
        onModifyScrollSpeedLimitPercent = onModifyScrollSpeedLimitPercent,
        onModifySubtitle = onModifySubtitle,
        onModifyTitleZPercent = onModifyTitleZPercent,
        onModifySubtitleZPercent = onModifySubtitleZPercent,
        onModifyTitleStyle = { style ->
            Analytics.logEvent("text_style_saved", mapOf("target" to "title"))
            onModifyTitleStyle(style)
        },
        onModifySubtitleStyle = { style ->
            Analytics.logEvent("text_style_saved", mapOf("target" to "subtitle"))
            onModifySubtitleStyle(style)
        },
        onModifyCredits = { credits ->
            Analytics.logEvent("playlist_credits_saved", mapOf("has_credits" to credits.isNotBlank().toString()))
            onModifyCredits(credits)
        },
        onModifyCreditsZPercent = onModifyCreditsZPercent,
        onModifyCreditsStyle = { style ->
            Analytics.logEvent("text_style_saved", mapOf("target" to "credits"))
            onModifyCreditsStyle(style)
        },
        onModifyCreditsPlacement = { placement ->
            Analytics.logEvent("playlist_credits_placement_saved", mapOf("placement" to placement.name))
            onModifyCreditsPlacement(placement)
        },
        onModifyIsCommentTts = { checked ->
            onModifyIsCommentTts(checked).also { saved ->
                if (saved) Analytics.logEvent("playlist_comment_tts_saved", mapOf("enabled" to checked.toString()))
            }
        },
        onModifyTtsLanguage = { tag ->
            onModifyTtsLanguage(tag).also { saved ->
                if (saved) Analytics.logEvent("playlist_tts_language_saved", mapOf("language" to tag.ifEmpty { "app" }))
            }
        },
        onRemoveSoundtrackItem = onRemoveSoundtrackItem,
        onModifyEmbedFonts = { checked ->
            onModifyEmbedFonts(checked).also { saved ->
                if (saved) Analytics.logEvent("playlist_embed_fonts_saved", mapOf("enabled" to checked.toString()))
            }
        },
    )

    PortablePlaylistScreen(
        playlist = playlist,
        callbacks = callbacks,
        strings = strings,
        textStyleEditorStrings = textStyleEditorStrings,
        snackbarHostState = snackbarHostState,
        lazyListState = lazyListState,
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(Res.string.playlist_back_button),
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FloatingActionButton(
                    onClick = { if (!onPlay()) scope.launch { snackbarHostState.showSnackbar(vlcMissingToast) } },
                    shape = CircleShape,
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(Res.string.playlist_play_button))
                }
                var showAddMenu by remember { mutableStateOf(false) }
                Box {
                    FloatingActionButton(onClick = { showAddMenu = true }, shape = CircleShape) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(Res.string.playlist_add_photos_dialog_title))
                    }
                    DropdownMenu(expanded = showAddMenu, onDismissRequest = { showAddMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.playlist_add_photos_menu_item)) },
                            leadingIcon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = null) },
                            onClick = { showAddMenu = false; onAddPhotos() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.add_music)) },
                            leadingIcon = { Icon(Icons.Filled.MusicNote, contentDescription = null) },
                            onClick = { showAddMenu = false; onAddMusic() },
                        )
                    }
                }
            }
        },
        // photos only: a video's last frame isn't extracted on desktop
        lastImagePreviewBackground = { lastPhoto, filled ->
            if (!lastPhoto.isVideo) {
                LastImagePreviewBackground(File(playlist.absolutePath, lastPhoto.filename), lastPhoto, filled)
            }
        },
        // the desktop title slide shows the app logo: preview the title/subtitle styles with it
        titlePreviewOverlay = { TitleSlideIconOverlay() },
        bottomBar = {
            indexRecovery?.let { recovery ->
                IndexRecoveryBanner(
                    recovery = recovery,
                    onRestore = {
                        scope.launch {
                            val restored = onRestoreIndex()
                            snackbarHostState.showSnackbar(if (restored) indexRestoredToast else indexRestoreFailedToast)
                        }
                    },
                    onDismiss = onDismissIndexRecovery,
                )
            }
        },
        listEndPadding = 8.dp + windowsScrollbarStyle.thickness,
        listOverlay = {
            // Only shown once the list overflows, so short playlists don't get an empty track.
            if (lazyListState.canScrollForward || lazyListState.canScrollBackward) {
                WindowsVerticalScrollbar(
                    adapter = rememberScrollbarAdapter(lazyListState),
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }
        },
        photoRow = { index, photo, shadowElevation, reorderModifier, listWidth ->
            // Coil has no video-frame decoder on desktop/JVM (unlike Android's coil3-video), so the
            // shared ComposablePlaylistItem's SubcomposeAsyncImage would just show a broken-image icon
            // for a video - ComposableVideoPlaylistItem swaps in a real libVLC-extracted frame instead,
            // see VideoThumbnail.kt's doc comment.
            if (photo.isVideo) {
                ComposableVideoPlaylistItem(
                    index = index,
                    photo = photo,
                    shadowElevation = shadowElevation,
                    onOpenPlaylistItem = onOpenPlaylistItem,
                    imageWidth = listWidth / 2,
                    imageHeight = 200.dp,
                    reorderModifier = reorderModifier,
                )
            } else {
                ComposablePlaylistItem(
                    index = index,
                    photo = photo,
                    shadowElevation = shadowElevation,
                    onOpenPlaylistItem = onOpenPlaylistItem,
                    imageWidth = listWidth / 2,
                    imageHeight = 200.dp,
                    reorderModifier = reorderModifier,
                )
            }
        },
    )
}

/**
 * Shows [writeError] (a playlist write that failed in the background - see PlaylistEditorState's
 * threading note) on whichever playlist screen is up, then [onShown] clears it so the next screen
 * doesn't show it again. Used by PlaylistScreen, PlaylistItemScreen and PlaylistsScreen.
 */
@Composable
internal fun PlaylistWriteErrorSnackbar(
    writeError: PlaylistEditorState.WriteError?,
    onShown: () -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    // Collected from one long-lived effect rather than keyed on the error: onShown() clears it, which
    // would otherwise cancel the effect - and so dismiss the snackbar - right away.
    val latestError by rememberUpdatedState(writeError)
    val latestOnShown by rememberUpdatedState(onShown)
    LaunchedEffect(snackbarHostState) {
        snapshotFlow { latestError }.filterNotNull().collect { error ->
            latestOnShown()
            snackbarHostState.showSnackbar(getString(Res.string.error_while_saving_playlist, error.message))
        }
    }
}

/**
 * Tells the user, once, that the folder they just imported had no playlistIndex.yaml and that one was
 * created from its photos - see PlaylistEditorState.indexCreatedNotice. Same one-long-lived-effect
 * pattern as [PlaylistWriteErrorSnackbar], for the same reason.
 */
@Composable
private fun PlaylistIndexCreatedSnackbar(
    notice: Int?,
    onShown: () -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val latestNotice by rememberUpdatedState(notice)
    val latestOnShown by rememberUpdatedState(onShown)
    LaunchedEffect(snackbarHostState) {
        snapshotFlow { latestNotice }.filterNotNull().collect {
            latestOnShown()
            snackbarHostState.showSnackbar(getString(Res.string.playlist_index_created))
        }
    }
}

/**
 * Tells the user their playlist only shows a photos-only fallback because its index couldn't be read,
 * and where the original went - with Restore (a kept copy that loads again), Retry (the index still in
 * place, e.g. OneDrive offline), Open folder (to repair a damaged copy by hand) and Dismiss.
 */
@Composable
private fun IndexRecoveryBanner(recovery: PlaylistEditorState.IndexRecovery, onRestore: () -> Unit, onDismiss: () -> Unit) {
    val message = when {
        !recovery.keptAside -> stringResource(Res.string.playlist_index_unreadable_in_place)
        recovery.restorable -> stringResource(Res.string.playlist_index_unreadable_restorable, recovery.file.name)
        else -> stringResource(Res.string.playlist_index_unreadable_damaged, recovery.file.name)
    }
    Surface(color = MaterialTheme.colorScheme.errorContainer, tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).background(MaterialTheme.colorScheme.error, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onError)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(
                    stringResource(Res.string.playlist_index_unreadable_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
            if (recovery.restorable) {
                TextButton(onClick = onRestore) {
                    Text(stringResource(if (recovery.keptAside) Res.string.playlist_index_restore else Res.string.playlist_index_retry))
                }
            } else if (!recovery.keptAside) {
                TextButton(onClick = onRestore) { Text(stringResource(Res.string.playlist_index_retry)) }
            }
            if (recovery.keptAside) {
                TextButton(onClick = {
                    Analytics.logEvent("menu_item_click", mapOf("item" to "open_playlist_folder"))
                    val _ = runCatching { Desktop.getDesktop().open(recovery.file.parentFile) }
                }) {
                    Text(stringResource(Res.string.playlist_index_open_folder))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.playlist_index_dismiss)) }
            }
        }
    }
}

/**
 * Background of a text style preview drawn over a photo: the left eye of that photo, fitted in the slide or, [filled]
 * for a "force fullscreen by scrolling" photo, filling it at the end position of its scrolling. Used behind the
 * credits when they roll over the last image (desktop counterpart of PlaylistFragment's
 * ComposableLastImagePreviewBackground) and behind a photo's comment (PlaylistItemScreen). Photos only: a video's
 * frames aren't extracted here.
 */
@Composable
internal fun LastImagePreviewBackground(file: File, photo: PlaylistItem, filled: Boolean) {
    var leftImage by remember(file) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(file) {
        leftImage = withContext(Dispatchers.IO) {
            runCatching {
                val sbs = (if (Mpo.isMpoFile(file)) Mpo.decodeComposedImage(file) else ImageIO.read(file)) ?: return@runCatching null
                sbs.getSubimage(0, 0, sbs.width / 2, sbs.height).toComposeImageBitmap()
            }.getOrNull()
        }
    }
    val image = leftImage ?: return
    Canvas(Modifier.fillMaxSize()) {
        // in real aspect: a half-width SBS photo has squeezed halves
        val imageWidth = image.width * (if (photo.isHalfWidth) 2f else 1f)
        val imageHeight = image.height.toFloat()
        val scale = if (filled) max(size.width / imageWidth, size.height / imageHeight) else min(size.width / imageWidth, size.height / imageHeight)
        val drawnWidth = imageWidth * scale
        val drawnHeight = imageHeight * scale
        // end position of the scrolling, see FullscreenScrollStereoImage; centered otherwise
        val shift = when {
            !filled -> 0.5f
            photo.fullscreenScroll == FullscreenScroll.DOWN_RIGHT -> 1f
            else -> 0f
        }
        drawImage(
            image,
            dstOffset = IntOffset(((size.width - drawnWidth) * shift).roundToInt(), ((size.height - drawnHeight) * shift).roundToInt()),
            dstSize = IntSize(drawnWidth.roundToInt(), drawnHeight.roundToInt()),
            filterQuality = FilterQuality.High,
        )
    }
}

/** Labels of the shared text style editor (title/subtitle/credits styles here, a comment style in PlaylistItemScreen) */
@Composable
internal fun textStyleEditorStrings() = TextStyleEditorStrings(
    save = stringResource(Res.string.save_button),
    cancel = stringResource(Res.string.cancel),
    preview = stringResource(Res.string.text_style_preview),
    fontOptionsSection = stringResource(Res.string.text_style_font_options_section),
    fontSize = stringResource(Res.string.text_style_font_size),
    fontFamily = stringResource(Res.string.text_style_font_family),
    bold = stringResource(Res.string.text_style_bold),
    italic = stringResource(Res.string.text_style_italic),
    underline = stringResource(Res.string.text_style_underline),
    colorOptionsSection = stringResource(Res.string.text_style_color_options_section),
    textColor = stringResource(Res.string.text_style_text_color),
    background = stringResource(Res.string.text_style_background),
    backgroundOpacity = stringResource(Res.string.text_style_background_opacity),
    backgroundColor = stringResource(Res.string.text_style_background_color),
    shadow = stringResource(Res.string.text_style_shadow),
    shadowDepthPercent = stringResource(Res.string.text_style_shadow_depth),
    shadowColor = stringResource(Res.string.text_style_shadow_color),
    positionSection = stringResource(Res.string.text_style_position_section),
    topPercent = stringResource(Res.string.text_style_top_percent),
    leftPercent = stringResource(Res.string.text_style_left_percent),
    rightPercent = stringResource(Res.string.text_style_right_percent),
    bottomPercent = stringResource(Res.string.text_style_bottom_percent),
    fontFamilyDefault = stringResource(Res.string.text_style_font_family_default),
    fontFamilySerif = stringResource(Res.string.text_style_font_family_serif),
    fontFamilySansSerif = stringResource(Res.string.text_style_font_family_sans_serif),
    fontFamilyMonospace = stringResource(Res.string.text_style_font_family_monospace),
    fontFamilyCursive = stringResource(Res.string.text_style_font_family_cursive),
    depthSection = stringResource(Res.string.text_style_depth_section),
    depthPercent = stringResource(Res.string.text_style_depth),
    fontPicker = googleFontPickerStrings(),
)

/** Labels of the shared Google font picker, opened from the text style editor */
@Composable
private fun googleFontPickerStrings() = GoogleFontPickerStrings(
    title = stringResource(Res.string.font_picker_title),
    moreFonts = stringResource(Res.string.font_picker_more_fonts),
    previewText = stringResource(Res.string.font_picker_preview_text),
    search = stringResource(Res.string.font_picker_search),
    sansSerif = stringResource(Res.string.text_style_font_family_sans_serif),
    serif = stringResource(Res.string.text_style_font_family_serif),
    display = stringResource(Res.string.font_picker_category_display),
    handwriting = stringResource(Res.string.font_picker_category_handwriting),
    monospace = stringResource(Res.string.text_style_font_family_monospace),
    recentFonts = stringResource(Res.string.font_picker_recent),
    allFonts = stringResource(Res.string.font_picker_all_fonts),
    filters = stringResource(Res.string.font_picker_filters),
    resetFilters = stringResource(Res.string.font_picker_reset_filters),
    showFonts = stringResource(Res.string.font_picker_show_fonts),
    mood = stringResource(Res.string.font_picker_mood),
    theme = stringResource(Res.string.font_picker_theme),
    season = stringResource(Res.string.font_picker_season),
    variants = stringResource(Res.string.font_picker_variants),
    realBold = stringResource(Res.string.font_picker_real_bold),
    realItalic = stringResource(Res.string.font_picker_real_italic),
    sortBy = stringResource(Res.string.font_picker_sort_by),
    sortBestMatch = stringResource(Res.string.font_picker_sort_best_match),
    sortPopular = stringResource(Res.string.font_picker_sort_popular),
    sortNewest = stringResource(Res.string.font_picker_sort_newest),
    sortName = stringResource(Res.string.font_picker_sort_name),
    styles = mapOf(
        GoogleFontStyle.CALM to stringResource(Res.string.font_picker_style_calm),
        GoogleFontStyle.HAPPY to stringResource(Res.string.font_picker_style_happy),
        GoogleFontStyle.PLAYFUL to stringResource(Res.string.font_picker_style_playful),
        GoogleFontStyle.CUTE to stringResource(Res.string.font_picker_style_cute),
        GoogleFontStyle.CHILDLIKE to stringResource(Res.string.font_picker_style_childlike),
        GoogleFontStyle.VINTAGE to stringResource(Res.string.font_picker_style_vintage),
        GoogleFontStyle.FUTURISTIC to stringResource(Res.string.font_picker_style_futuristic),
        GoogleFontStyle.FANCY to stringResource(Res.string.font_picker_style_fancy),
        GoogleFontStyle.SOPHISTICATED to stringResource(Res.string.font_picker_style_sophisticated),
        GoogleFontStyle.LOUD to stringResource(Res.string.font_picker_style_loud),
        GoogleFontStyle.ARTISTIC to stringResource(Res.string.font_picker_style_artistic),
        GoogleFontStyle.BRUSH to stringResource(Res.string.font_picker_style_brush),
        GoogleFontStyle.BLACKLETTER to stringResource(Res.string.font_picker_style_blackletter),
        GoogleFontStyle.MEDIEVAL to stringResource(Res.string.font_picker_style_medieval),
        GoogleFontStyle.ART_DECO to stringResource(Res.string.font_picker_style_art_deco),
        GoogleFontStyle.PIXEL to stringResource(Res.string.font_picker_style_pixel),
        GoogleFontStyle.STENCIL to stringResource(Res.string.font_picker_style_stencil),
        GoogleFontStyle.TECHNO to stringResource(Res.string.font_picker_style_techno),
        GoogleFontStyle.WOODTYPE to stringResource(Res.string.font_picker_style_woodtype),
        GoogleFontStyle.DISTRESSED to stringResource(Res.string.font_picker_style_distressed),
        GoogleFontStyle.BLOBBY to stringResource(Res.string.font_picker_style_blobby),
        GoogleFontStyle.CHRISTMAS to stringResource(Res.string.font_picker_style_christmas),
        GoogleFontStyle.HALLOWEEN to stringResource(Res.string.font_picker_style_halloween),
        GoogleFontStyle.VALENTINES_DAY to stringResource(Res.string.font_picker_style_valentines_day),
        GoogleFontStyle.LUNAR_NEW_YEAR to stringResource(Res.string.font_picker_style_lunar_new_year),
    ),
    noFont = stringResource(Res.string.font_picker_no_font),
    downloadError = stringResource(Res.string.font_picker_download_error),
    cancel = stringResource(Res.string.cancel),
)
