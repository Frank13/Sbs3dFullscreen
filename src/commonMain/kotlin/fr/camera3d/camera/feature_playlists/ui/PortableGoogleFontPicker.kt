package fr.camera3d.camera.feature_playlists.ui

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Google font picker of the text style editor (ComposableTextStyleEditor.kt): the fonts of
// GoogleFontsCatalog, filtered by category, name, style..., each one drawing a preview text. Each platform
// provides LocalGoogleFontsLoader, the only platform-specific part (Font(File, ...) isn't the same
// function on Android and desktop). Same portable-strings convention as PlaylistScreenStrings.kt.
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.camera3d.camera.feature_playlists.domain.GoogleFont
import fr.camera3d.camera.feature_playlists.domain.GoogleFontCategory
import fr.camera3d.camera.feature_playlists.domain.GoogleFontFilter
import fr.camera3d.camera.feature_playlists.domain.GoogleFontSort
import fr.camera3d.camera.feature_playlists.domain.GoogleFontStyle
import fr.camera3d.camera.feature_playlists.domain.GoogleFontStyleGroup
import fr.camera3d.camera.feature_playlists.domain.GoogleFontsCatalog
import fr.camera3d.camera.feature_playlists.domain.PlaylistFonts
import fr.camera3d.camera.feature_playlists.domain.TextStyleConfig
import fr.camera3d.camera.common.ui_components.sectionTitleColor
import fr.camera3d.camera.feature_playlists.service.googleFonts.GoogleFontsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Rows only passed over while scrolling fast don't download their font */
private const val PREVIEW_DELAY_MS = 150L
private const val MAX_PARALLEL_PREVIEWS = 6

data class GoogleFontPickerStrings(
    val title: String,
    val moreFonts: String,
    val previewText: String,
    val search: String,
    val sansSerif: String,
    val serif: String,
    val display: String,
    val handwriting: String,
    val monospace: String,
    val recentFonts: String,
    val allFonts: String,
    val filters: String,
    val resetFilters: String,
    val showFonts: String,
    val mood: String,
    val theme: String,
    val season: String,
    val styles: Map<GoogleFontStyle, String>,
    val variants: String,
    val realBold: String,
    val realItalic: String,
    val sortBy: String,
    val sortBestMatch: String,
    val sortPopular: String,
    val sortNewest: String,
    val sortName: String,
    val noFont: String,
    val downloadError: String,
    val cancel: String,
) {
    fun categoryLabel(category: GoogleFontCategory) = when (category) {
        GoogleFontCategory.SANS_SERIF -> sansSerif
        GoogleFontCategory.SERIF -> serif
        GoogleFontCategory.DISPLAY -> display
        GoogleFontCategory.HANDWRITING -> handwriting
        GoogleFontCategory.MONOSPACE -> monospace
    }

    fun styleGroupLabel(group: GoogleFontStyleGroup) = when (group) {
        GoogleFontStyleGroup.MOOD -> mood
        GoogleFontStyleGroup.THEME -> theme
        GoogleFontStyleGroup.SEASON -> season
    }

    fun sortLabel(sort: GoogleFontSort) = when (sort) {
        GoogleFontSort.BEST_MATCH -> sortBestMatch
        GoogleFontSort.POPULAR -> sortPopular
        GoogleFontSort.NEWEST -> sortNewest
        GoogleFontSort.NAME -> sortName
    }
}

/**
 * Loads Google fonts (downloaded by [store]) as Compose font families.
 * @param loadFont turns a font file into a platform Font, null if the file is corrupted
 */
class GoogleFontsLoader(
    private val store: GoogleFontsStore,
    private val loadFont: (file: File, weight: FontWeight, style: FontStyle) -> Font?,
) {
    private val previewSlots = Semaphore(MAX_PARALLEL_PREVIEWS)
    private val previews = ConcurrentHashMap<String, FontFamily>()

    /** The font family returned by [loadPreview], null if it wasn't loaded yet */
    fun loadedPreview(font: GoogleFont, text: String): FontFamily? = previews[store.previewFilename(font, text)]

    /** Light version of [font] able to draw [text]. Throws an IOException if it cannot be downloaded */
    suspend fun loadPreview(font: GoogleFont, text: String): FontFamily = previewSlots.withPermit {
        withContext(Dispatchers.IO) {
            val file = store.getPreviewFile(font, text)
            val family = FontFamily(loadFont(file, FontWeight.Normal, FontStyle.Normal) ?: throw IOException("$file is corrupted"))
            previews[store.previewFilename(font, text)] = family
            family
        }
    }

    /** The last fonts chosen in the picker, last one first */
    suspend fun recentFonts(): List<GoogleFont> = withContext(Dispatchers.IO) {
        store.recentFonts().mapNotNull { GoogleFontsCatalog.find(it) }
    }

    suspend fun addRecentFont(fontName: String) = withContext(Dispatchers.IO) { store.addRecentFont(fontName) }

    /** The whole Google font of [style], in its variant. Throws an IOException if it cannot be downloaded */
    suspend fun loadFamily(style: TextStyleConfig): FontFamily = withContext(Dispatchers.IO) {
        val files = PlaylistFonts.filenamesFor(style).associateWith { store.getFile(it) }
        buildPlaylistFontFamilies(isPresent = { it in files }, fontNames = listOf(style.fontName)) { filename, weight, fontStyle ->
            loadFont(files.getValue(filename), weight, fontStyle)
        }[style.fontName] ?: throw IOException("${style.fontName} is corrupted")
    }
}

/** Provided by each platform around the playlist editor screens. Null: no font picker in the style editor */
val LocalGoogleFontsLoader = staticCompositionLocalOf<GoogleFontsLoader?> { null }

enum class GoogleFontStatus { LOADING, READY, ERROR }

/** [fonts]: the font being edited, to add to LocalPlaylistFonts (empty if it isn't a Google font or isn't loaded) */
internal class EditedGoogleFont(val fonts: Map<String, FontFamily>, val status: GoogleFontStatus)

/** Downloads the Google font of the [style] being edited, if it has one, so that its preview can use it before it is saved */
@Composable
internal fun rememberGoogleFont(style: TextStyleConfig): EditedGoogleFont {
    val loader = LocalGoogleFontsLoader.current
    val edited by produceState(EditedGoogleFont(emptyMap(), GoogleFontStatus.READY), loader, style.googleFont, style.bold, style.italic) {
        if (loader == null || style.googleFont == null) {
            value = EditedGoogleFont(emptyMap(), GoogleFontStatus.READY)
            return@produceState
        }
        // the previous variant of the font stays displayed while the new one (e.g. bold) loads
        value = EditedGoogleFont(value.fonts, GoogleFontStatus.LOADING)
        value = try {
            EditedGoogleFont(mapOf(style.fontName to loader.loadFamily(style)), GoogleFontStatus.READY)
        } catch (_: IOException) {
            EditedGoogleFont(value.fonts, GoogleFontStatus.ERROR)
        }
    }
    return edited
}

/**
 * Chip of the style editor showing the [selected] Google font, if any, and opening the font picker.
 * Hidden when the platform has no font loader, unless a Google font is selected.
 * @param text the text being edited, used as preview text
 */
@Composable
internal fun ComposableGoogleFontChip(selected: String?, text: String, strings: GoogleFontPickerStrings, onSelect: (String) -> Unit) {
    val loader = LocalGoogleFontsLoader.current
    if (loader == null && selected == null) return
    var openPicker by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    FilterChip(
        selected = selected != null,
        onClick = { openPicker = true },
        label = { Text(if (selected == null) strings.moreFonts else "$selected…") },
    )
    if (openPicker && loader != null) {
        ComposableGoogleFontPickerDialog(
            selected = selected,
            text = text,
            strings = strings,
            loader = loader,
            onDismiss = { openPicker = false },
            onSelect = {
                openPicker = false
                scope.launch { loader.addRecentFont(it) }
                onSelect(it)
            },
        )
    }
}

/** Download progress or error of the Google font being edited */
@Composable
internal fun ComposableGoogleFontStatus(status: GoogleFontStatus, strings: GoogleFontPickerStrings) {
    when (status) {
        GoogleFontStatus.LOADING -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
        GoogleFontStatus.ERROR -> Text(strings.downloadError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        GoogleFontStatus.READY -> {}
    }
}

/** Full-height dialog listing the Google fonts: selecting one closes it */
@Composable
private fun ComposableGoogleFontPickerDialog(
    selected: String?,
    text: String,
    strings: GoogleFontPickerStrings,
    loader: GoogleFontsLoader,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    // the catalog is read from a file the first time
    val allAndRecentFonts by produceState<Pair<List<GoogleFont>, List<GoogleFont>>?>(null) {
        value = withContext(Dispatchers.IO) { GoogleFontsCatalog.fonts } to loader.recentFonts()
    }
    // wider than the default dialog width, too narrow for the previews on a phone
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().imePadding().padding(12.dp), contentAlignment = Alignment.Center) {
            Surface(modifier = Modifier.widthIn(max = 600.dp), shape = MaterialTheme.shapes.large) {
                allAndRecentFonts?.let { (fonts, recentFonts) ->
                    ComposableGoogleFontPickerContent(
                        fonts = fonts,
                        recentFonts = recentFonts,
                        selected = selected,
                        initialText = text,
                        strings = strings,
                        fontPreview = { font, previewText -> rememberFontPreview(loader, font, previewText) },
                        onDismiss = onDismiss,
                        onSelect = onSelect,
                    )
                }
            }
        }
    }
}

/** Font drawing a row of the picker: [family] is null until it is loaded */
internal class GoogleFontPreview(val family: FontFamily?, val status: GoogleFontStatus)

@Composable
private fun rememberFontPreview(loader: GoogleFontsLoader, font: GoogleFont, text: String): GoogleFontPreview {
    val loaded = loader.loadedPreview(font, text)
    val preview by produceState(
        GoogleFontPreview(loaded, if (loaded != null) GoogleFontStatus.READY else GoogleFontStatus.LOADING), loader, font, text,
    ) {
        loader.loadedPreview(font, text)?.let {
            value = GoogleFontPreview(it, GoogleFontStatus.READY)
            return@produceState
        }
        delay(PREVIEW_DELAY_MS)
        value = try {
            GoogleFontPreview(loader.loadPreview(font, text), GoogleFontStatus.READY)
        } catch (_: IOException) {
            GoogleFontPreview(null, GoogleFontStatus.ERROR)
        }
    }
    return preview
}

/**
 * Content of the font picker dialog, without its window so that it can be previewed (see
 * PortableGoogleFontPickerPreview.kt, Android-only).
 * @param recentFonts listed first as long as nothing is filtered
 * @param fontPreview gives the font drawing a row, for the preview text
 */
@Composable
internal fun ComposableGoogleFontPickerContent(
    fonts: List<GoogleFont>,
    recentFonts: List<GoogleFont>,
    selected: String?,
    initialText: String,
    strings: GoogleFontPickerStrings,
    fontPreview: @Composable (GoogleFont, String) -> GoogleFontPreview,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    initialFilter: GoogleFontFilter = GoogleFontFilter(),
    initialShowFilters: Boolean = false,
) {
    // a single line: the first one of the credits
    var text by remember { mutableStateOf(initialText.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "") }
    var filter by remember { mutableStateOf(initialFilter) }
    var showFilters by remember { mutableStateOf(initialShowFilters) }
    var downloadFailed by remember { mutableStateOf(false) }
    val filteredFonts = remember(fonts, filter) { GoogleFontsCatalog.filter(fonts, filter) }
    val shownRecentFonts = if (filter == GoogleFontFilter()) recentFonts else emptyList()
    // opens on the selected font, at the top if it is a recent one
    val listState = rememberLazyListState(
        if (shownRecentFonts.any { it.name == selected }) 0
        else filteredFonts.indexOfFirst { it.name == selected }.let { if (it < 0) 0 else it + recentItemsCount(shownRecentFonts) }
    )
    var listedFilter by remember { mutableStateOf(filter) }
    LaunchedEffect(filter) {
        if (listedFilter != filter) { // not when opening
            listedFilter = filter
            listState.scrollToItem(0)
        }
    }

    Column(Modifier.padding(16.dp)) {
        Text(strings.title, style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(strings.previewText, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = filter.search,
                onValueChange = { filter = filter.copy(search = it) },
                label = { Text(strings.search, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            GoogleFontCategory.entries.forEach { category ->
                FilterChip(
                    selected = category in filter.categories,
                    onClick = {
                        filter = filter.copy(
                            categories = if (category in filter.categories) filter.categories - category else filter.categories + category,
                        )
                    },
                    label = { Text(strings.categoryLabel(category)) },
                )
            }
            FilterChip(
                selected = filter.panelCriteriaCount > 0,
                onClick = { showFilters = !showFilters },
                label = { Text(strings.filters + if (filter.panelCriteriaCount > 0) " (${filter.panelCriteriaCount})" else "…") },
            )
        }
        // the filters take the place of the list: there isn't enough room for both on a phone
        if (showFilters) {
            ComposableGoogleFontFilters(filter, strings, Modifier.weight(1f)) { filter = it }
            Row(Modifier.align(Alignment.End)) {
                TextButton(onClick = { filter = GoogleFontFilter(categories = filter.categories, search = filter.search) }) {
                    Text(strings.resetFilters)
                }
                TextButton(onClick = { showFilters = false }) { Text("${strings.showFonts} (${filteredFonts.size})") }
            }
            return@Column
        }
        if (downloadFailed) {
            ComposableGoogleFontStatus(GoogleFontStatus.ERROR, strings)
        }
        val fontRow: @Composable (GoogleFont) -> Unit = { font ->
            val preview = fontPreview(font, text.ifBlank { font.name })
            LaunchedEffect(preview.status) {
                if (preview.status != GoogleFontStatus.LOADING) downloadFailed = preview.status == GoogleFontStatus.ERROR
            }
            Column {
                ComposableGoogleFontRow(font, text.ifBlank { font.name }, preview, font.name == selected, strings) { onSelect(font.name) }
                HorizontalDivider()
            }
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (filteredFonts.isEmpty()) {
                item { Text(strings.noFont, modifier = Modifier.padding(vertical = 16.dp)) }
            }
            if (shownRecentFonts.isNotEmpty()) { // see recentItemsCount
                item { FontListHeader(strings.recentFonts) }
                items(shownRecentFonts, key = { "recent ${it.name}" }) { fontRow(it) }
                item { FontListHeader(strings.allFonts) }
            }
            items(filteredFonts, key = { it.name }) { fontRow(it) }
        }
        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text(strings.cancel) }
    }
}

/** Number of list items above the whole list of fonts: the recent fonts and 2 headers */
private fun recentItemsCount(recentFonts: List<GoogleFont>) = if (recentFonts.isEmpty()) 0 else recentFonts.size + 2

@Composable
private fun FontListHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = sectionTitleColor(),
        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp),
    )
}

/** Style, real bold/italic and order of the fonts */
@Composable
private fun ComposableGoogleFontFilters(
    filter: GoogleFontFilter,
    strings: GoogleFontPickerStrings,
    modifier: Modifier = Modifier,
    onChange: (GoogleFontFilter) -> Unit,
) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        FilterSection(strings.sortBy) {
            GoogleFontSort.entries.forEach { sort ->
                FilterChip(
                    selected = filter.sort == sort,
                    enabled = sort != GoogleFontSort.BEST_MATCH || filter.style != null,
                    onClick = { onChange(filter.copy(sort = sort)) },
                    label = { Text(strings.sortLabel(sort)) },
                )
            }
        }
        FilterSection(strings.variants) {
            FilterChip(selected = filter.hasBold, onClick = { onChange(filter.copy(hasBold = !filter.hasBold)) }, label = { Text(strings.realBold) })
            FilterChip(selected = filter.hasItalic, onClick = { onChange(filter.copy(hasItalic = !filter.hasItalic)) }, label = { Text(strings.realItalic) })
        }
        // a single style at a time, among all the groups
        GoogleFontStyleGroup.entries.forEach { group ->
            FilterSection(strings.styleGroupLabel(group)) {
                GoogleFontStyle.entries.filter { it.group == group }.forEach { style ->
                    FilterChip(
                        selected = filter.style == style,
                        onClick = { onChange(filter.withStyle(if (filter.style == style) null else style)) },
                        label = { Text(strings.styles[style] ?: style.key) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterSection(title: String, chips: @Composable () -> Unit) {
    FontListHeader(title)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { chips() }
}

/** A font of the list: [text] drawn with it, above its name and category */
@Composable
private fun ComposableGoogleFontRow(
    font: GoogleFont,
    text: String,
    preview: GoogleFontPreview,
    isSelected: Boolean,
    strings: GoogleFontPickerStrings,
    onClick: () -> Unit,
) {
    Surface(color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            // same height whether the font is loaded or not, so that the list doesn't jump
            Box(Modifier.heightIn(min = 40.dp), contentAlignment = Alignment.CenterStart) {
                if (preview.family != null) {
                    Text(text, style = TextStyle(fontFamily = preview.family, fontSize = 24.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    Text(if (preview.status == GoogleFontStatus.LOADING) "…" else "—", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                "${font.name} · ${strings.categoryLabel(font.category)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
