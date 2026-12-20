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
 * The Google fonts chosen in the font picker ([GoogleFontsCatalog]) are embedded the same way, except that
 * their files are downloaded (see GoogleFontsStore) instead of bundled. Fonts are identified here by
 * their name in the index ([TextStyleConfig.fontName]).
 */
object PlaylistFonts {
    /** Folder of the bundled font files: Android `assets/` subfolder, desktop resources subfolder */
    const val RESOURCE_DIR = "playlist_fonts"

    /**
     * File of a playlist folder listing the Google font files the apps copied there, one name per line: a font
     * of the same name that isn't listed is the user's own (it has the name Google Fonts gives it), and must
     * never be deleted. Only there when such fonts are embedded.
     */
    const val COPIED_FONTS_FILENAME = "embeddedFonts.txt"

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
     * the styles use (the family keyword, e.g. "serif", for a bundled font; its real name for a Google
     * one) and the files of the variants used, regular first
     */
    data class EmbeddedFont(val name: String, val files: List<FontFile>)

    internal fun fourVariants(baseName: String) = listOf(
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

    /** Start of the filenames of the Google font [name]: "Open Sans" gives "OpenSans" */
    internal fun baseFilename(name: String): String = name.filter { it.isLetterOrDigit() }

    /**
     * Font files of the font named [fontName], regular first. Only the regular one for a font missing
     * from the catalog (e.g. chosen with a newer version of the app).
     */
    fun filesOf(fontName: String): List<FontFile> =
        TextFontFamily.fromKeyword(fontName)?.let { filesOf(it) }
            ?: GoogleFontsCatalog.find(fontName)?.variants?.map { it.file }
            ?: fourVariants(baseFilename(fontName)).take(1)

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
        val files = filesOf(style.fontName)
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
    fun usedFilenames(playlist: Playlist): Set<String> = usedStyles(playlist).flatMap { filenamesFor(it) }.toSet()

    /** Names of the font files needed to draw [style]: the regular file of its font and the one of its variant */
    fun filenamesFor(style: TextStyleConfig): Set<String> =
        setOf(filesOf(style.fontName).first().filename, fileFor(style).filename)

    /** Names of the Google fonts [playlist] uses */
    fun usedGoogleFonts(playlist: Playlist): Set<String> = usedStyles(playlist).mapNotNull { it.googleFont }.toSet()

    /** The [usedFilenames] of its Google fonts only */
    fun usedGoogleFilenames(playlist: Playlist): Set<String> =
        usedStyles(playlist).filter { it.googleFont != null }.flatMap { filenamesFor(it) }.toSet()

    /** Font files to copy into a playlist folder ([toAdd]) and to delete from it ([toDelete]) */
    data class FolderChanges(val toAdd: Set<String>, val toDelete: Set<String>)

    /**
     * What makes a playlist folder holding [presentFiles] hold exactly the font files [playlist] needs: its
     * [usedFilenames] when it embeds its fonts, none otherwise. Only deletes the files the apps copied there,
     * never the user's own fonts: the bundled ones ([allFilenames]) and [copiedFiles].
     * @param copiedFiles content of the folder's [COPIED_FONTS_FILENAME], empty if there is none
     */
    fun folderChanges(playlist: Playlist, presentFiles: Set<String>, copiedFiles: Set<String>): FolderChanges {
        val wanted = if (playlist.embedFonts) usedFilenames(playlist) else emptySet()
        return FolderChanges(
            toAdd = wanted - presentFiles,
            toDelete = (presentFiles - wanted).filter { it in allFilenames || it in copiedFiles }.toSet(),
        )
    }

    /** What [COPIED_FONTS_FILENAME] must list once [added] were copied into the folder and [deleted] deleted from it */
    fun updatedCopiedFiles(copiedFiles: Set<String>, presentFiles: Set<String>, added: Set<String>, deleted: Set<String>): Set<String> =
        copiedFiles.intersect(presentFiles) - deleted + (added - allFilenames)

    /**
     * The index's embeddedFonts table: one entry per font the playlist uses, named after it (e.g.
     * "serif", like the styles' font), with its regular file and the variant files its texts use
     */
    fun embeddedFonts(playlist: Playlist): List<EmbeddedFont> =
        usedStyles(playlist).groupBy { it.fontName }
            .map { (fontName, styles) ->
                val used = styles.map { fileFor(it) }.toSet()
                EmbeddedFont(fontName, filesOf(fontName).filterIndexed { i, f -> i == 0 || f in used })
            }
            .sortedBy { it.name }

    /**
     * Font files of the font named [fontName] found in a playlist folder, according to [isPresent]. Empty if its regular
     * file is missing, so the font then falls back to the system font.
     */
    fun presentFiles(fontName: String, isPresent: (filename: String) -> Boolean): List<FontFile> {
        val files = filesOf(fontName)
        if (!isPresent(files.first().filename)) return emptyList()
        return files.filter { isPresent(it.filename) }
    }
}
