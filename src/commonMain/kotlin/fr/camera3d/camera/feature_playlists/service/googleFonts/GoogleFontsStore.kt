package fr.camera3d.camera.feature_playlists.service.googleFonts

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import fr.camera3d.camera.feature_playlists.domain.GoogleFont
import fr.camera3d.camera.feature_playlists.domain.GoogleFontVariant
import fr.camera3d.camera.feature_playlists.domain.GoogleFontsCatalog
import fr.camera3d.camera.feature_playlists.domain.Playlist
import fr.camera3d.camera.feature_playlists.domain.PlaylistFonts
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

/**
 * Downloads the ttf files of Google fonts with the public Google Fonts CSS API (no API key needed) and
 * keeps them in app folders, so that each one is only downloaded once. Blocking IO.
 * @param fontsDir whole font files, named as in a playlist folder (e.g. "Lobster-Regular.ttf")
 * @param previewsDir small font files limited to the characters of a preview: can be emptied at any time
 */
class GoogleFontsStore(private val fontsDir: File, private val previewsDir: File) {

    /** The font file [filename] if it was already downloaded, else null */
    fun localFile(filename: String): File? = File(fontsDir, filename).takeIf { it.length() > 0 }

    /** The font file [filename], downloaded if needed. Throws an IOException if it cannot be */
    fun getFile(filename: String): File {
        localFile(filename)?.let { return it }
        val (font, variant) = GoogleFontsCatalog.findFile(filename) ?: throw IOException("$filename is not a known Google font")
        return download(cssUrl(font.name, variant), File(fontsDir, filename))
    }

    /** Names of the Google font files [playlist] uses that are neither in its folder ([presentFiles]) nor downloaded yet */
    fun missingFiles(playlist: Playlist, presentFiles: Set<String>): Set<String> =
        (PlaylistFonts.usedGoogleFilenames(playlist) - presentFiles).filter { localFile(it) == null }.toSet()

    /**
     * Downloads the [missingFiles] of [playlist], to display it (e.g. playlist made on another device without
     * embedding its fonts). Never fails: without internet, its texts keep the system font.
     * @param onError called with the failure of each file that can't be downloaded, to log it
     * @return true if a file was downloaded: the fonts must be loaded again
     */
    fun downloadMissingFiles(playlist: Playlist, presentFiles: Set<String>, onError: (Exception) -> Unit): Boolean {
        var downloaded = false
        for (filename in missingFiles(playlist, presentFiles)) {
            try {
                getFile(filename)
                downloaded = true
            } catch (e: Exception) { // maybe only this font, e.g. unknown to the catalog: the others are still tried
                onError(e)
            }
        }
        return downloaded
    }

    private val recentFontsFile get() = File(fontsDir, "recent_fonts.txt")

    /** Names of the last fonts chosen in the font picker, last one first */
    fun recentFonts(): List<String> = try {
        recentFontsFile.readLines().filter { it.isNotBlank() }
    } catch (_: IOException) { // none yet
        emptyList()
    }

    /** Puts [fontName] first in [recentFonts]. Never fails: at worst the list isn't updated */
    fun addRecentFont(fontName: String) {
        try {
            fontsDir.mkdirs()
            recentFontsFile.writeText((listOf(fontName) + (recentFonts() - fontName)).take(MAX_RECENT_FONTS).joinToString("\n"))
        } catch (_: IOException) {
        }
    }

    /**
     * Name identifying the preview file of [font] for [text]: the same one for every text only made of
     * [PREVIEW_CHARS], so that editing the text doesn't download the font again
     */
    fun previewFilename(font: GoogleFont, text: String): String {
        val extra = extraChars(text)
        val base = font.variants.first().file.filename.removeSuffix(".ttf")
        return if (extra.isEmpty()) "$base.ttf" else "$base-${extra.hashCode().toUInt().toString(16)}.ttf"
    }

    /** A light version of the regular file of [font], able to draw [text], downloaded if needed. Throws an IOException if it cannot be */
    fun getPreviewFile(font: GoogleFont, text: String): File {
        val file = File(previewsDir, previewFilename(font, text))
        if (file.length() > 0) return file
        return download(cssUrl(font.name, font.variants.first(), PREVIEW_CHARS + extraChars(text)), file)
    }

    private fun download(cssUrl: String, dest: File): File {
        try {
            val css = open(cssUrl) { it.readBytes().decodeToString() }
            val fontUrl = parseFontUrl(css) ?: throw IOException("no ttf font in the answer to $cssUrl")
            dest.parentFile?.mkdirs()
            // written aside then renamed, so that a failed download never leaves a truncated font behind
            val tmp = File.createTempFile("download", ".tmp", dest.parentFile)
            try {
                open(fontUrl) { input -> tmp.outputStream().use { input.copyTo(it) } }
                // the rename can fail (Windows) if the same font was downloaded twice at the same time
                if (!tmp.renameTo(dest) && dest.length() == 0L) throw IOException("cannot create $dest")
            } finally {
                tmp.delete()
            }
            return dest
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("cannot download ${dest.name}: $e", e)
        }
    }

    private fun <T> open(url: String, read: (InputStream) -> T): T {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            // the API answers with ttf files (not woff2) to browsers it doesn't know
            connection.setRequestProperty("User-Agent", "Mozilla/5.0")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode} for $url")
            return connection.inputStream.use(read)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val MAX_RECENT_FONTS = 8

        /** Characters of every preview: ASCII, accented western letters and a few typographic signs */
        private val PREVIEW_CHARS = ((' '..'~') + ('\u00C0'..'\u00FF') + listOf('\u0152', '\u0153', '\u2019', '\u2026', '\u00AB', '\u00BB', '\u00A0'))
            .joinToString("")

        /** More characters would make the request too long */
        private const val MAX_EXTRA_CHARS = 100

        /**
         * Characters of [text] missing from [PREVIEW_CHARS], sorted and without duplicates: the text itself is
         * never sent to Google
         */
        internal fun extraChars(text: String): String {
            val codePoints = text.codePoints().toArray().distinct()
                .filter { it >= 0x20 && (it > 0xFFFF || it.toChar() !in PREVIEW_CHARS) }.sorted().take(MAX_EXTRA_CHARS)
            return buildString { codePoints.forEach { appendCodePoint(it) } }
        }

        internal fun cssUrl(fontName: String, variant: GoogleFontVariant, chars: String? = null): String =
            "https://fonts.googleapis.com/css2?family=${URLEncoder.encode(fontName, "UTF-8")}" +
                    (if (variant.italic) ":ital,wght@1,${variant.weight}" else ":wght@${variant.weight}") +
                    (if (chars != null) "&text=${URLEncoder.encode(chars, "UTF-8")}" else "")

        /** Address of the font file in the stylesheet returned by the API */
        internal fun parseFontUrl(css: String): String? =
            Regex("""url\((https://fonts\.gstatic\.com/[^)]+)\)\s*format\('(?:truetype|opentype)'\)""").find(css)?.groupValues?.get(1)
    }
}
