package fr.camera3d.camera.feature_playlists.ui

// SHARED FILE: kept identical between CameraSync3D (Android, source of truth) and sbs3Dfullscreen
// (Windows). The whole playlist editor screen layout (PlaylistFragment on Android, PlaylistScreen.kt
// on Windows), so both apps show the same cards, rows and order. Only what really differs between
// the platforms is passed in by the caller: the floating action buttons (file pickers, playback
// modes), the photo row (Windows draws video thumbnails itself), the last image behind the credits
// style preview (image decoding), the title preview overlay, a bottom bar and list overlay
// (Windows' index recovery banner and scrollbar). Must stay free of android.* imports.
// Sync via tools/sync-from-android.ps1.

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.camera3d.camera.common.ui_components.PortableDocumentationComposable
import fr.camera3d.camera.common.ui_components.PortableOkCancelDialog
import fr.camera3d.camera.common.ui_components.PortableParameterComposable
import fr.camera3d.camera.common.ui_components.ScreenWith3dotMenuAndSnackbar
import fr.camera3d.camera.common.ui_components.SwitchParameterComposable
import fr.camera3d.camera.common.ui_components.sectionTitleColor
import fr.camera3d.camera.feature_playlists.domain.CreditsPlacement
import fr.camera3d.camera.feature_playlists.domain.Playlist
import fr.camera3d.camera.feature_playlists.domain.PlaylistItem
import fr.camera3d.camera.feature_playlists.domain.TextStyleConfig
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import java.util.Locale

// number of header items (title & credits card/music card/slideshow card/comments card/photos section title)
// placed before the photo items in the LazyColumn
private const val PLAYLIST_HEADER_ITEM_COUNT = 5

/** Edit callbacks of the playlist editor screen */
class PlaylistScreenCallbacks(
    val onEditName: (String) -> Boolean,
    val canRenamePlaylist: (String) -> Boolean,
    val onModifyDefaultDuration: (Long) -> Boolean,
    val onReorderPhotos: (List<PlaylistItem>) -> Unit,
    val onOpenPlaylistItem: (Int) -> Unit,
    val onDelete: () -> Boolean,
    val onGoBack: () -> Boolean,
    val onModifyIsAutomated: (Boolean) -> Boolean = { true },
    val onModifyScrollSpeedLimitPercent: (Float) -> Boolean = { true },
    val onModifySubtitle: (String) -> Boolean = { true },
    val onModifyTitleZPercent: (Float) -> Boolean = { true },
    val onModifySubtitleZPercent: (Float) -> Boolean = { true },
    val onModifyTitleStyle: (TextStyleConfig) -> Boolean = { true },
    val onModifySubtitleStyle: (TextStyleConfig) -> Boolean = { true },
    val onModifyCredits: (String) -> Boolean = { true },
    val onModifyCreditsZPercent: (Float) -> Boolean = { true },
    val onModifyCreditsStyle: (TextStyleConfig) -> Boolean = { true },
    val onModifyCreditsPlacement: (CreditsPlacement) -> Boolean = { true },
    val onModifyIsCommentTts: (Boolean) -> Boolean = { true },
    val onModifyTtsLanguage: (String) -> Boolean = { true },
    val onRemoveSoundtrackItem: (Int) -> Unit = {},
    val onModifyEmbedFonts: (Boolean) -> Boolean = { true },
)

/**
 * The playlist editor screen.
 * @param floatingActionButton the platform's playback/add buttons
 * @param lastImagePreviewBackground draws the last item (left eye, fitted or `filled` at the end of its
 * scrolling) behind the credits style preview when the credits roll over it
 * @param titlePreviewOverlay drawn over the title/subtitle style previews (e.g. a logo the platform adds to its title slide)
 * @param listEndPadding end padding of the list (room for a platform scrollbar)
 * @param listOverlay drawn over the list (e.g. a platform scrollbar)
 * @param whileDragging composed while a photo is dragged to be reordered (e.g. to lock the screen orientation)
 * @param photoRow one photo of the list; listWidth is the width of the list
 */
@Composable
fun PortablePlaylistScreen(
    playlist: Playlist,
    callbacks: PlaylistScreenCallbacks,
    strings: PlaylistScreenStrings,
    textStyleEditorStrings: TextStyleEditorStrings,
    navigationIcon: @Composable () -> Unit,
    floatingActionButton: @Composable () -> Unit,
    lastImagePreviewBackground: @Composable BoxScope.(lastPhoto: PlaylistItem, filled: Boolean) -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    lazyListState: LazyListState = rememberLazyListState(),
    scrollToLastItem: Boolean = false,
    titlePreviewOverlay: @Composable BoxScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    listEndPadding: Dp = 8.dp,
    listOverlay: @Composable BoxScope.() -> Unit = {},
    whileDragging: @Composable () -> Unit = {},
    photoRow: @Composable (index: Int, photo: PlaylistItem, shadowElevation: Dp, reorderModifier: Modifier, listWidth: Dp) -> Unit =
        { index, photo, shadowElevation, reorderModifier, _ ->
            ComposablePlaylistItem(
                index = index,
                photo = photo,
                shadowElevation = shadowElevation,
                onOpenPlaylistItem = callbacks.onOpenPlaylistItem,
                reorderModifier = reorderModifier,
            )
        },
) {
    val scope = rememberCoroutineScope()

    // Dialog state for the default duration is hoisted here (outside the LazyColumn) rather than
    // owned by the row's own Composable: default duration is the last header row, right before the
    // photo list, so on rotation to landscape (much shorter viewport) LazyColumn may not compose that
    // row at all, which would silently dismiss a dialog owned by it even though its state is intact.
    var showDurationDialog by rememberSaveable { mutableStateOf(false) }
    var durationTextFieldValue by rememberSaveable { mutableStateOf("") }
    // same hoisting as showDurationDialog
    var showScrollSpeedLimitDialog by rememberSaveable { mutableStateOf(false) }
    var scrollSpeedLimitTextFieldValue by rememberSaveable { mutableStateOf("") }

    // Local working list for live drag visual feedback; kept in sync with playlist.photos
    // when no drag is in progress.
    var workingPhotos by remember { mutableStateOf(playlist.photos) }
    var isDragging by remember { mutableStateOf(false) }

    if (isDragging) {
        whileDragging()
    }

    LaunchedEffect(playlist.photos) {
        if (!isDragging) workingPhotos = playlist.photos
    }

    val reorderState = rememberReorderableLazyListState(
        lazyListState = lazyListState,
        onMove = { from, to ->
            // from/to are absolute LazyColumn indices (they include the header items above
            // the photo list), so they must be shifted back to indices within workingPhotos.
            val fromIndex = from.index - PLAYLIST_HEADER_ITEM_COUNT
            val toIndex = to.index - PLAYLIST_HEADER_ITEM_COUNT
            if (fromIndex in workingPhotos.indices && toIndex in workingPhotos.indices) {
                workingPhotos = workingPhotos.toMutableList().apply {
                    add(toIndex, removeAt(fromIndex))
                }
            }
        }
    )

    LaunchedEffect(scrollToLastItem, workingPhotos.size) {
        if (scrollToLastItem && workingPhotos.isNotEmpty()) {
            lazyListState.animateScrollToItem(PLAYLIST_HEADER_ITEM_COUNT + workingPhotos.size - 1)
        }
    }

    ScreenWith3dotMenuAndSnackbar(
        screenTitle = strings.editTitle.format(playlist.name),
        navigationIcon = navigationIcon,
        actionsContent = {
            ComposablePlaylistMenu(callbacks.onDelete, callbacks.onGoBack, playlist.name, playlist.photos.size, strings = strings)
        },
        bottomBar = bottomBar,
        floatingActionButton = floatingActionButton,
        snackbarHostState = snackbarHostState,
        scrollable = false,
        screenContent = {
            BoxWithConstraints {
                val listWidth = maxWidth
                // Filenames are normally unique within a playlist, but a playlist saved by an older
                // version could have two items sharing a name: an index-suffixed key only for those
                // keeps the common case's key stable across reorders while still avoiding
                // LazyColumn's "duplicate key" crash.
                val duplicateFilenames = remember(workingPhotos) {
                    workingPhotos.groupingBy { it.filename }.eachCount().filterValues { it > 1 }.keys
                }
                fun keyFor(index: Int, photo: PlaylistItem) =
                    if (photo.filename in duplicateFilenames) "${photo.filename}#$index" else photo.filename

                LazyColumn(
                    state = lazyListState,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 8.dp, end = listEndPadding, top = 8.dp, bottom = 8.dp)
                ) {
                    item {
                        PlaylistSectionCard(strings.sectionTitles) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) {
                                    ComposableEditName(playlist.name, snackbarHostState, scope, callbacks.onEditName, callbacks.canRenamePlaylist, strings = strings)
                                }
                                ComposableEditTextStyleIcon(
                                    label = strings.titleStyle,
                                    titleText = playlist.name,
                                    titleStyle = playlist.titleStyle,
                                    subtitleText = playlist.subtitle,
                                    subtitleStyle = playlist.subtitleStyle,
                                    editingTarget = TextStyleTarget.TITLE,
                                    zPercent = playlist.titleZPercent,
                                    zDocumentation = strings.titleZ,
                                    strings = textStyleEditorStrings,
                                    onSave = callbacks.onModifyTitleStyle,
                                    onSaveZPercent = callbacks.onModifyTitleZPercent,
                                    previewOverlay = titlePreviewOverlay,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) {
                                    ComposableEditSubtitle(playlist.subtitle, callbacks.onModifySubtitle, strings = strings)
                                }
                                ComposableEditTextStyleIcon(
                                    label = strings.subtitleStyle,
                                    titleText = playlist.name,
                                    titleStyle = playlist.titleStyle,
                                    subtitleText = playlist.subtitle,
                                    subtitleStyle = playlist.subtitleStyle,
                                    editingTarget = TextStyleTarget.SUBTITLE,
                                    zPercent = playlist.subtitleZPercent,
                                    zDocumentation = strings.subtitleZ,
                                    strings = textStyleEditorStrings,
                                    onSave = callbacks.onModifySubtitleStyle,
                                    onSaveZPercent = callbacks.onModifySubtitleZPercent,
                                    previewOverlay = titlePreviewOverlay,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) {
                                    ComposableEditCredits(playlist.credits, callbacks.onModifyCredits, strings = strings)
                                }
                                ComposableEditTextStyleIcon(
                                    label = strings.creditsStyle,
                                    titleText = playlist.name,
                                    titleStyle = playlist.titleStyle,
                                    subtitleText = playlist.subtitle,
                                    subtitleStyle = playlist.subtitleStyle,
                                    editingTarget = TextStyleTarget.CREDITS,
                                    zPercent = playlist.creditsZPercent,
                                    zDocumentation = strings.creditsZ,
                                    strings = textStyleEditorStrings,
                                    onSave = callbacks.onModifyCreditsStyle,
                                    onSaveZPercent = callbacks.onModifyCreditsZPercent,
                                    creditsText = playlist.credits,
                                    creditsStyle = playlist.creditsStyle,
                                    creditsSpeedPercent = playlist.creditsSpeedPercent(),
                                    previewBackground = {
                                        // credits rolling over the last image: preview them over it instead of black
                                        val lastPhoto = playlist.photos.lastOrNull()
                                        if (lastPhoto != null && playlist.creditsPlacement == CreditsPlacement.LAST_IMAGE) {
                                            lastImagePreviewBackground(lastPhoto, playlist.fullscreenScrollDurationMs(lastPhoto) != null)
                                        }
                                    },
                                )
                            }
                            Box(Modifier.padding(start = 16.dp)) {
                                ComposableEditCreditsPlacement(playlist.creditsPlacement, enabled = playlist.credits.isNotBlank(),
                                    callbacks.onModifyCreditsPlacement, strings = strings)
                            }
                            ComposableEmbedFontsCheckbox(playlist.embedFonts, callbacks.onModifyEmbedFonts, strings)
                        }
                    }
                    item {
                        PlaylistSectionCard(strings.sectionSoundtrack) {
                            ComposableSoundtrackEditor(playlist.soundtrack, callbacks.onRemoveSoundtrackItem, strings)
                        }
                    }
                    item {
                        PlaylistSectionCard(strings.sectionSlideshow) {
                            SwitchParameterComposable(
                                parameterName = strings.automatedSlideshow,
                                checked = playlist.isAutomated,
                                documentation = "",
                                // matches the 8dp top/bottom padding PortableParameterComposable applies to the
                                // title/subtitle rows above, so the LazyColumn's spacedBy(8dp) gaps look equal.
                                topPadding = 0.dp,
                                onCheckedChange = { val _ = callbacks.onModifyIsAutomated(it) }
                            )
                            Box(Modifier.padding(start = 16.dp)) {
                                ComposableEditDefaultDuration(
                                    duration = playlist.defaultDurationS,
                                    enabled = playlist.isAutomated,
                                    strings = strings,
                                    onClick = {
                                        durationTextFieldValue = playlist.defaultDurationS.toString()
                                        showDurationDialog = true
                                    }
                                )
                            }
                            Box(Modifier.padding(start = 16.dp)) {
                                ComposableEditScrollSpeedLimit(
                                    speedLimitPercent = playlist.scrollSpeedLimitPercent,
                                    enabled = playlist.isAutomated,
                                    strings = strings,
                                    onClick = {
                                        scrollSpeedLimitTextFieldValue = formatScrollSpeedLimitPercent(playlist.scrollSpeedLimitPercent).removeSuffix("%")
                                        showScrollSpeedLimitDialog = true
                                    }
                                )
                            }
                        }
                    }
                    item {
                        PlaylistSectionCard(strings.sectionComments) {
                            SwitchParameterComposable(
                                parameterName = strings.commentTts,
                                checked = playlist.isCommentTts,
                                documentation = strings.commentTtsDocumentation,
                                topPadding = 0.dp,
                                onCheckedChange = { val _ = callbacks.onModifyIsCommentTts(it) }
                            )
                            Box(Modifier.padding(start = 16.dp)) {
                                ComposableEditTtsLanguage(playlist.ttsLanguage, enabled = playlist.isCommentTts, callbacks.onModifyTtsLanguage, strings)
                            }
                        }
                    }
                    item {
                        Text(
                            strings.sectionPhotos,
                            style = MaterialTheme.typography.titleSmall,
                            color = sectionTitleColor(),
                            modifier = Modifier.padding(start = 12.dp, top = 8.dp)
                        )
                    }
                    itemsIndexed(workingPhotos, key = { index, photo -> keyFor(index, photo) }) { index, photo ->
                        ReorderableItem(reorderState, key = keyFor(index, photo)) { dragging ->
                            val elevation = if (dragging) 8.dp else 4.dp
                            val reorderModifier = Modifier.longPressDraggableHandle(
                                onDragStarted = { isDragging = true },
                                onDragStopped = {
                                    isDragging = false
                                    callbacks.onReorderPhotos(workingPhotos)
                                }
                            )
                            photoRow(index, photo, elevation, reorderModifier, listWidth)
                        }
                    }
                }
                listOverlay()
                // Rendered here (a LazyColumn sibling) rather than inside the row's own item{} block,
                // see comment near showDurationDialog's declaration.
                if (showDurationDialog) {
                    ComposableEditDefaultDurationDialog(
                        currentDurationS = playlist.defaultDurationS,
                        durationTextFieldValue = durationTextFieldValue,
                        onDurationTextFieldValueChange = { durationTextFieldValue = it },
                        onDismissRequestCb = { showDurationDialog = false },
                        onSave = callbacks.onModifyDefaultDuration,
                        snackbarHostState = snackbarHostState,
                        scope = scope,
                        strings = strings,
                    )
                }
                if (showScrollSpeedLimitDialog) {
                    ComposableEditScrollSpeedLimitDialog(
                        currentSpeedLimitPercent = playlist.scrollSpeedLimitPercent,
                        speedLimitTextFieldValue = scrollSpeedLimitTextFieldValue,
                        onSpeedLimitTextFieldValueChange = { scrollSpeedLimitTextFieldValue = it },
                        onDismissRequestCb = { showScrollSpeedLimitDialog = false },
                        onSave = callbacks.onModifyScrollSpeedLimitPercent,
                        snackbarHostState = snackbarHostState,
                        scope = scope,
                        strings = strings,
                    )
                }
            }
        }
    )
}

/** BCP 47 tags offered for the text-to-speech voice; "" stands for the platform default language */
private val TTS_LANGUAGE_TAGS = listOf("", "en-US", "en-GB", "fr-FR", "de-DE", "es-ES", "it-IT", "nl-NL", "pt-PT")

/** Name of a text-to-speech language tag in its own language, e.g. "Français (France)" */
private fun ttsLanguageDisplayName(tag: String, defaultLanguageLabel: String): String =
    if (tag.isBlank()) defaultLanguageLabel
    else Locale.forLanguageTag(tag).let { it.getDisplayName(it) }.replaceFirstChar { it.uppercase() }

/**
 * Text-to-speech language of the playlist comments: a row showing the current language, opening a menu of
 * [TTS_LANGUAGE_TAGS] when tapped
 */
@Composable
fun ComposableEditTtsLanguage(ttsLanguage: String, enabled: Boolean, onModifyTtsLanguage: (String) -> Boolean, strings: PlaylistScreenStrings) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.alpha(if (enabled) 1f else 0.4f)) {
        PortableParameterComposable(
            parameterName = strings.ttsLanguage,
            parameterValue = ttsLanguageDisplayName(ttsLanguage, strings.ttsLanguageDefault),
            onClick = { if (enabled) expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            TTS_LANGUAGE_TAGS.forEach { tag ->
                DropdownMenuItem(
                    text = { Text(ttsLanguageDisplayName(tag, strings.ttsLanguageDefault)) },
                    onClick = {
                        expanded = false
                        if (tag != ttsLanguage) { val _ = onModifyTtsLanguage(tag) }
                    }
                )
            }
        }
    }
}

/**
 * "Save the fonts in the playlist folder" tick box (Playlist.embedFonts), with its explanation
 */
@Composable
private fun ComposableEmbedFontsCheckbox(embedFonts: Boolean, onModifyEmbedFonts: (Boolean) -> Boolean, strings: PlaylistScreenStrings) {
    Column(Modifier.padding(bottom = 8.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(value = embedFonts, role = Role.Checkbox, onValueChange = { val _ = onModifyEmbedFonts(it) }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = embedFonts, onCheckedChange = null, modifier = Modifier.padding(12.dp))
            Text(strings.embedFonts, style = MaterialTheme.typography.bodyLarge)
        }
        PortableDocumentationComposable(documentation = strings.embedFontsDocumentation)
    }
}

/**
 * Card grouping related playlist settings under a header (same look as the text style editor sections)
 */
@Composable
private fun PlaylistSectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = sectionTitleColor())
            content()
        }
    }
}

/**
 * Lists the playlist soundtrack (audio files played in order during the slideshow) with a remove button per track,
 * which asks for confirmation before removing it
 */
@Composable
private fun ComposableSoundtrackEditor(soundtrack: List<String>, onRemove: (Int) -> Unit, strings: PlaylistScreenStrings) {
    // index of the track whose removal awaits confirmation, null when no dialog is shown
    var pendingRemoveIndex by remember { mutableStateOf<Int?>(null) }
    val index = pendingRemoveIndex
    val filename = index?.let { soundtrack.getOrNull(it) }
    if (index != null && filename != null) {
        PortableOkCancelDialog(
            onDismissRequestCb = { pendingRemoveIndex = null },
            dialogTitle = strings.soundtrackRemoveConfirmTitle,
            dialogOkLabel = strings.deletePlaylistConfirmOk,
            dialogCancelLabel = strings.cancel,
            okCallback = {
                pendingRemoveIndex = null
                onRemove(index)
            },
        ) {
            Text(strings.soundtrackRemoveConfirmMessage.format(filename))
        }
    }
    // no top padding: PortableDocumentationComposable already adds 8dp, as under the "read comments aloud" switch
    Column(Modifier.padding(bottom = 8.dp)) {
        PortableDocumentationComposable(documentation = strings.soundtrackDocumentation)
        if (soundtrack.isEmpty()) {
            Text(strings.soundtrackEmpty, style = MaterialTheme.typography.bodySmall)
        }
        soundtrack.forEachIndexed { index, filename ->
            Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}. $filename", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = { pendingRemoveIndex = index }) {
                    Icon(Icons.Default.Delete, contentDescription = strings.soundtrackRemove)
                }
            }
        }
    }
}
