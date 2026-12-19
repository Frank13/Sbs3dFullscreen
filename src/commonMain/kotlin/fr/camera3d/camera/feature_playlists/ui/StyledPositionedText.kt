package fr.camera3d.camera.feature_playlists.ui

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Maps a TextStyleConfig (domain model) to a Compose TextStyle, and positions it in a
// top/left/right-% bounding box (CSS `position: absolute` convention: box width is
// `100% - left% - right%`). Used by every title-slide render path (Side-by-Side, Beamer,
// Anaglyph) and by the style editor's live preview, so all of them share one positioning
// implementation. Also swaps the system font families for a playlist's embedded ones
// (LocalPlaylistFonts). Deliberately has no android.* imports (parses colors by hand instead of
// androidx.core.graphics.toColorInt) so it stays portable. Sync via tools/sync-from-android.ps1.

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import fr.camera3d.camera.common.ui_components.Text3D
import fr.camera3d.camera.feature_playlists.domain.Playlist
import fr.camera3d.camera.feature_playlists.domain.PlaylistFonts
import fr.camera3d.camera.feature_playlists.domain.TextFontFamily
import fr.camera3d.camera.feature_playlists.domain.TextStyleConfig
import fr.camera3d.camera.feature_playlists.service.googleFonts.GoogleFontsStore
import java.io.File

/** Parses a "#RRGGBB"/"#AARRGGBB" hex string into a Color, or [fallback] if it's not valid. */
fun parseHexColor(hex: String, fallback: Color): Color {
    return try {
        val cleaned = hex.removePrefix("#")
        val argb = when (cleaned.length) {
            6 -> (0xFF000000L or cleaned.toLong(16)).toInt()
            8 -> cleaned.toLong(16).toInt()
            else -> return fallback
        }
        Color(argb)
    } catch (e: Exception) {
        fallback
    }
}

/**
 * Font families loaded from the font files embedded in the displayed playlist's folder (see
 * Playlist.embedFonts / [PlaylistFonts]), used instead of the system ones. Provided by each platform
 * around the playlist display (slideshow, editor previews), empty (system fonts) everywhere else.
 * Also holds the Google fonts the playlist uses, embedded or not. The keys are [TextStyleConfig.fontName].
 */
val LocalPlaylistFonts = staticCompositionLocalOf<Map<String, FontFamily>> { emptyMap() }

/**
 * Builds the [LocalPlaylistFonts] map of a playlist folder: [isPresent] tells whether a font file is in
 * the folder and [loadFont] turns it into a platform Font (Android/desktop Font(File, ...)), or null if
 * it cannot be read. A font whose regular file is missing or unreadable is left out (system font used).
 * @param fontNames the fonts to look for, see [TextStyleConfig.fontName]
 */
fun buildPlaylistFontFamilies(
    isPresent: (filename: String) -> Boolean,
    fontNames: Collection<String> = TextFontFamily.entries.map { it.keyword },
    loadFont: (filename: String, weight: FontWeight, style: FontStyle) -> Font?,
): Map<String, FontFamily> = fontNames.mapNotNull { fontName ->
    val files = PlaylistFonts.presentFiles(fontName, isPresent) // regular file first
    val fonts = files.mapNotNull { f ->
        loadFont(f.filename, if (f.bold) FontWeight.Bold else FontWeight.Normal, if (f.italic) FontStyle.Italic else FontStyle.Normal)
    }
    // without its regular font, plain text would be drawn with a bold/italic face: keep the system font
    if (fonts.none { it.weight == FontWeight.Normal && it.style == FontStyle.Normal }) null
    else fontName to FontFamily(fonts)
}.toMap()

/**
 * The [LocalPlaylistFonts] map of [playlist]: the fonts embedded in its folder, and its Google fonts already
 * downloaded in [store]. An embedded Google font that can't be read falls back to the downloaded one.
 * Blocking IO.
 * @param presentFiles names of the font files in the playlist folder
 * @param loadEmbedded turns one of the [presentFiles] into a platform Font, null if it can't be read
 * @param loadFont same for a file of [store]
 */
fun loadPlaylistFonts(
    playlist: Playlist,
    presentFiles: Set<String>,
    store: GoogleFontsStore,
    loadEmbedded: (filename: String, weight: FontWeight, style: FontStyle) -> Font?,
    loadFont: (file: File, weight: FontWeight, style: FontStyle) -> Font?,
): Map<String, FontFamily> {
    val genericFonts = buildPlaylistFontFamilies(isPresent = { it in presentFiles }, loadFont = loadEmbedded)
    val googleFonts = buildPlaylistFontFamilies(
        isPresent = { it in presentFiles || store.localFile(it) != null },
        fontNames = PlaylistFonts.usedGoogleFonts(playlist),
    ) { filename, weight, style ->
        (if (filename in presentFiles) loadEmbedded(filename, weight, style) else null)
            ?: store.localFile(filename)?.let { loadFont(it, weight, style) }
    }
    return genericFonts + googleFonts
}

/**
 * @param embeddedFonts the playlist's embedded font families ([LocalPlaylistFonts]), used instead of the
 * system family when they have one
 */
fun TextStyleConfig.toComposeTextStyle(fontSize: TextUnit, embeddedFonts: Map<String, FontFamily> = emptyMap()): TextStyle {
    val family = embeddedFonts[fontName] ?: when (fontFamily) {
        TextFontFamily.DEFAULT -> FontFamily.Default
        TextFontFamily.SERIF -> FontFamily.Serif
        TextFontFamily.SANS_SERIF -> FontFamily.SansSerif
        TextFontFamily.MONOSPACE -> FontFamily.Monospace
        TextFontFamily.CURSIVE -> FontFamily.Cursive
    }
    return TextStyle(
        fontFamily = family,
        fontSize = fontSize,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
        textDecoration = if (underline) TextDecoration.Underline else TextDecoration.None,
        color = parseHexColor(colorHex, Color.White),
        textAlign = TextAlign.Center,
    )
}

/** Depth of the text shadow in % of the font size, 0 if the shadow is off */
val TextStyleConfig.effectiveShadowDepthPercent: Float get() = if (shadow) shadowDepthPercent.coerceAtLeast(0f) else 0f

fun TextStyleConfig.shadowColor(): Color = parseHexColor(shadowColorHex, Color.DarkGray)

/**
 * Draws [text] with [textStyle] (from [toComposeTextStyle]), extruded by [style]'s shadow if it has one (see Text3D).
 * Meant as the content of [ComposableStyledPositionedText].
 */
@Composable
fun ComposableStyledText(text: String, style: TextStyleConfig, textStyle: TextStyle, modifier: Modifier = Modifier) {
    val depthPercent = style.effectiveShadowDepthPercent
    if (depthPercent > 0f) {
        val depth = with(LocalDensity.current) { textStyle.fontSize.toDp() } * (depthPercent / 100f)
        Text3D(text, textStyle, modifier, depth, front = textStyle.color, side = style.shadowColor())
    } else {
        Text(text = text, style = textStyle, modifier = modifier)
    }
}

/**
 * Positions [content] (the actual text-drawing composable, e.g. a plain `Text` or
 * `ComposableAnaglyphText`) inside the bounding box described by [style]'s top/left/right
 * percentages, with an optional background rect behind it, and [extraShiftDp] layered on top
 * as an additional horizontal offset (the existing stereo depth-shift convention: callers pass
 * `-shift/2`/`shift/2` for the left/right eye, same as today's hardcoded offsets).
 */
@Composable
fun ComposableStyledPositionedText(
    style: TextStyleConfig,
    extraShiftDp: Dp = 0.dp,
    content: @Composable (TextStyle, Modifier) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val boxWidthFraction = (1f - (style.leftPercent + style.rightPercent) / 100f).coerceIn(0f, 1f)
        val boxWidth = maxWidth * boxWidthFraction
        val boxLeft = maxWidth * (style.leftPercent / 100f) + extraShiftDp
        val boxTop = maxHeight * (style.topPercent / 100f).coerceIn(0f, 1f)
        val backgroundColor = parseHexColor(style.backgroundColorHex, Color.Black)
            .copy(alpha = (style.backgroundOpacityPercent / 100f).coerceIn(0f, 1f))
        // Font size is a % of slide height; toSp() cancels the user's font scale so the
        // result is identical on every display. Computed here because inside Box's content
        // lambda the BoxScope receiver hides maxHeight.
        val fontSize = with(LocalDensity.current) { (maxHeight * (style.fontSizePercent / 100f)).toSp() }
        Box(
            modifier = Modifier
                .offset(x = boxLeft, y = boxTop)
                .width(boxWidth)
                .then(if (style.backgroundOpacityPercent > 0f) Modifier.background(backgroundColor) else Modifier),
            contentAlignment = Alignment.TopCenter,
        ) {
            content(style.toComposeTextStyle(fontSize, LocalPlaylistFonts.current), Modifier.fillMaxWidth())
        }
    }
}
