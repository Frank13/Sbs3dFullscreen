package fr.camera3d.camera.feature_playlists.domain

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

/**
 * Fonts a playlist can embed (Playlist.embedFonts) so that it looks the same on every device: the font
 * files of Android's generic families (Roboto, Noto Serif, Droid Sans Mono, Coming Soon, all under the
 * Apache 2.0 / SIL OFL licences, so they can be copied along with a playlist) are bundled in both apps,
 * in a [RESOURCE_DIR] folder (Android assets, desktop resources). When the playlist embeds its fonts,
 * the files of the families and variants its texts use are copied into the playlist folder, under the
 * same names, and the playlist is then displayed with them instead of the system fonts.
 */
object PlaylistFonts {
    /** Folder of the bundled font files: Android `assets/` subfolder, desktop resources subfolder */
    const val RESOURCE_DIR = "playlist_fonts"

    /** One font file of a family: [bold]/[italic] is the variant the file draws */
    data class FontFile(val filename: String, val bold: Boolean, val italic: Boolean) {
        /** key of the variant in the index's embeddedFonts table: regular, bold, italic or boldItalic */
        val variantKey: String get() = when {
            bold && italic -> "boldItalic"
            bold -> "bold"
            italic -> "italic"
            else -> "regular"
        }
    }

    /**
     * A font saved in the playlist folder, as listed in the index's embeddedFonts table: its name, the one
     * the styles use (the family keyword, e.g. "serif", for a bundled font; its real name for an imported
     * one) and the files of the variants used, regular first
     */
    data class EmbeddedFont(val name: String, val files: List<FontFile>)

    private fun fourVariants(baseName: String) = listOf(
        FontFile("$baseName-Regular.ttf", bold = false, italic = false),
        FontFile("$baseName-Bold.ttf", bold = true, italic = false),
        FontFile("$baseName-Italic.ttf", bold = false, italic = true),
        FontFile("$baseName-BoldItalic.ttf", bold = true, italic = true),
    )

    private val ROBOTO = fourVariants("Roboto")
    private val NOTO_SERIF = fourVariants("NotoSerif")
    // single-file families: bold/italic are synthesized from the regular file
    private val DROID_SANS_MONO = listOf(FontFile("DroidSansMono.ttf", bold = false, italic = false))
    private val COMING_SOON = listOf(FontFile("ComingSoon.ttf", bold = false, italic = false))

    /** Font files of [family], regular first */
    fun filesOf(family: TextFontFamily): List<FontFile> = when (family) {
        TextFontFamily.DEFAULT, TextFontFamily.SANS_SERIF -> ROBOTO // Android's default font is its sans-serif
        TextFontFamily.SERIF -> NOTO_SERIF
        TextFontFamily.MONOSPACE -> DROID_SANS_MONO
        TextFontFamily.CURSIVE -> COMING_SOON
    }

    /** Every bundled font filename */
    val allFilenames: Set<String> = TextFontFamily.entries.flatMap { filesOf(it) }.map { it.filename }.toSet()

    /**
     * Font file drawing [style]: its own variant if the family has one, else the regular file (the
     * variant is then synthesized)
     */
    private fun fileFor(style: TextStyleConfig): FontFile {
        val files = filesOf(style.fontFamily)
        return files.firstOrNull { it.bold == style.bold && it.italic == style.italic } ?: files.first()
    }

    /** Text styles the playlist actually displays (title, subtitle, credits, styled comments) */
    private fun usedStyles(playlist: Playlist): List<TextStyleConfig> =
        listOf(playlist.titleStyle) +
                (if (playlist.subtitle.isNotBlank()) listOf(playlist.subtitleStyle) else emptyList()) +
                (if (playlist.credits.isNotBlank()) listOf(playlist.creditsStyle) else emptyList()) +
                playlist.photos.filter { it.comment.isNotBlank() }.mapNotNull { it.commentStyle }

    /**
     * Names of the font files the playlist folder must hold to display [playlist]: the file of every
     * style used, plus the regular file of each family used (a family is only loaded from the playlist
     * folder when its regular file is there, see [presentFiles])
     */
    fun usedFilenames(playlist: Playlist): Set<String> =
        usedStyles(playlist).flatMap { listOf(fileFor(it).filename, filesOf(it.fontFamily).first().filename) }.toSet()

    /**
     * The index's embeddedFonts table: one entry per family the playlist uses, named after it (e.g.
     * "serif", like the styles' font), with its regular file and the variant files its texts use
     */
    fun embeddedFonts(playlist: Playlist): List<EmbeddedFont> =
        usedStyles(playlist).groupBy { it.fontFamily }
            .map { (family, styles) ->
                val used = styles.map { fileFor(it) }.toSet()
                EmbeddedFont(family.keyword, filesOf(family).filterIndexed { i, f -> i == 0 || f in used })
            }
            .sortedBy { it.name }

    /**
     * Font files of [family] found in a playlist folder, according to [isPresent]. Empty if its regular
     * file is missing, so the family then falls back to the system font.
     */
    fun presentFiles(family: TextFontFamily, isPresent: (filename: String) -> Boolean): List<FontFile> {
        val files = filesOf(family)
        if (!isPresent(files.first().filename)) return emptyList()
        return files.filter { isPresent(it.filename) }
    }
}
