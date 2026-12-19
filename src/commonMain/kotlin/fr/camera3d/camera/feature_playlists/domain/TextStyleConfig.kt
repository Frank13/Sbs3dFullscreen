package fr.camera3d.camera.feature_playlists.domain

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

/**
 * Generic font family of a text. [keyword] is how the playlist index names it (CSS-like, e.g.
 * `font : "serif"`): a Google font is named the same way, by its own name (e.g. "Lobster"), see
 * [TextStyleConfig.googleFont].
 */
enum class TextFontFamily(val keyword: String) {
    DEFAULT("default"), SERIF("serif"), SANS_SERIF("sans-serif"), MONOSPACE("monospace"), CURSIVE("cursive");

    companion object {
        /** The family named [keyword] in the index, null if it isn't a generic family keyword */
        fun fromKeyword(keyword: String): TextFontFamily? = entries.firstOrNull { it.keyword.equals(keyword.trim(), ignoreCase = true) }
    }
}

/**
 * Style + on-screen bounding-box position for a piece of slide text (title, subtitle or credits).
 * topPercent/leftPercent/rightPercent behave like CSS `position: absolute; top; left; right`:
 * the box's width is `100% - leftPercent - rightPercent` and text is centered within it.
 * bottomPercent is only used by the credits, whose box height is `100% - topPercent - bottomPercent`.
 */
data class TextStyleConfig(
    val fontFamily: TextFontFamily = TextFontFamily.DEFAULT,
    val fontSizePercent: Float = 15f, // % of slide height, so previews match the beamer projection
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val colorHex: String = "#FFFFFF",
    val backgroundColorHex: String = "#000000",
    val backgroundOpacityPercent: Float = 0f, // 0 = no background box, 100 = opaque
    val topPercent: Float = 40f,
    val leftPercent: Float = 10f,
    val rightPercent: Float = 10f,
    val bottomPercent: Float = 0f, // credits only
    val shadow: Boolean = false, // extruded "3D block letters" look, see Text3D
    val shadowDepthPercent: Float = 10f, // % of font size
    val shadowColorHex: String = "#606060",
    val googleFont: String? = null, // name of a Google font (e.g. "Lobster"), used instead of fontFamily
) {
    /** Name of the font in the playlist index: the Google font if there is one, else the generic family keyword */
    val fontName: String get() = googleFont ?: fontFamily.keyword

    companion object {
        val TITLE_DEFAULT = TextStyleConfig()
        val SUBTITLE_DEFAULT = TextStyleConfig(fontSizePercent = 10f, topPercent = 55f)
        val CREDITS_DEFAULT = TextStyleConfig(fontSizePercent = 6f, topPercent = 0f, leftPercent = 0f, rightPercent = 0f, bottomPercent = 0f)
        // starting point of the style editor of a playlist item comment that has no style yet
        val COMMENT_DEFAULT = TextStyleConfig(fontSizePercent = 6f, backgroundColorHex = "#404040", backgroundOpacityPercent = 60f,
            topPercent = 85f, leftPercent = 5f, rightPercent = 5f)
    }
}
