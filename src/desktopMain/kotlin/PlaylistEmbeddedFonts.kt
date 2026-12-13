import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import fr.camera3d.camera.feature_playlists.domain.Playlist
import fr.camera3d.camera.feature_playlists.domain.PlaylistFonts
import fr.camera3d.camera.feature_playlists.domain.TextFontFamily
import fr.camera3d.camera.feature_playlists.ui.buildPlaylistFontFamilies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr
import java.io.File
import java.io.IOException

/**
 * Desktop side of Playlist.embedFonts (see the shared PlaylistFonts): the Android fonts bundled in this
 * app's resources (`resources/playlist_fonts`, the same files as the Android app, so a playlist looks the
 * same on both, and freely redistributable unlike the Windows fonts) are copied into the playlist folder
 * or deleted from it, and the ones found in a playlist folder are loaded as Compose font families.
 */
object PlaylistEmbeddedFonts {

    /**
     * Makes the playlist folder hold exactly the font files [playlist] needs: those of
     * PlaylistFonts.usedFilenames when it embeds its fonts, none otherwise. Blocking IO, throws an
     * IOException if a file can't be written or deleted (e.g. a OneDrive folder offline).
     * @return true if a file was added or deleted
     */
    fun sync(playlist: Playlist): Boolean {
        val folder = File(playlist.absolutePath)
        if (!folder.isDirectory) return false
        val wanted = if (playlist.embedFonts) PlaylistFonts.usedFilenames(playlist) else emptySet()
        val present = presentFontFiles(folder)
        var changed = false
        for (filename in wanted - present) {
            val tmp = File(folder, "$filename.tmp")
            try {
                val input = PlaylistEmbeddedFonts::class.java.getResourceAsStream("/${PlaylistFonts.RESOURCE_DIR}/$filename")
                    ?: throw IOException("font $filename missing from the app resources")
                input.use { tmp.outputStream().use { output -> it.copyTo(output) } }
                // written aside then renamed, so that a failed copy never leaves a truncated font behind
                val dest = File(folder, filename)
                dest.delete()
                if (!tmp.renameTo(dest)) throw IOException("cannot create $dest")
            } catch (e: Exception) {
                tmp.delete()
                throw e as? IOException ?: IOException("cannot copy font $filename: $e", e)
            }
            changed = true
        }
        for (filename in present - wanted) {
            if (!File(folder, filename).delete()) throw IOException("cannot delete ${File(folder, filename)}")
            changed = true
        }
        return changed
    }

    private fun presentFontFiles(folder: File): Set<String> =
        folder.list()?.filter { it in PlaylistFonts.allFilenames }?.toSet() ?: emptySet()

    /**
     * Font families of the font files found in [folder]. Fonts are read into memory: a Font reading its
     * file only when text is first drawn could fail then (OneDrive file offline, playlist renamed or
     * deleted) and crash the window. An unreadable or corrupted file falls back to the system font.
     */
    fun load(folder: File): Map<TextFontFamily, FontFamily> {
        val present = try {
            presentFontFiles(folder)
        } catch (e: Exception) {
            emptySet()
        }
        if (present.isEmpty()) return emptyMap()
        return buildPlaylistFontFamilies(isPresent = { it in present }) { filename, weight, style ->
            try {
                val file = File(folder, filename)
                val bytes = file.readBytes()
                // 0-byte or corrupted file: Skia can't make a typeface of it
                if (bytes.isEmpty() || FontMgr.default.makeFromData(Data.makeFromBytes(bytes)) == null) null
                else Font("${file.absolutePath}:${bytes.size}", bytes, weight, style)
            } catch (e: Exception) {
                System.err.println("Cannot read the playlist font $filename: $e")
                null
            }
        }
    }
}

/**
 * Font families embedded in the folder of [playlist] (none for null), to provide as LocalPlaylistFonts.
 * Reloaded when another playlist is shown and whenever [version] changes (fonts copied or deleted).
 */
@Composable
fun rememberPlaylistFonts(playlist: Playlist?, version: Int): Map<TextFontFamily, FontFamily> {
    val folder = playlist?.absolutePath
    val fonts by produceState(emptyMap(), folder, version) {
        value = if (folder == null) emptyMap() else withContext(Dispatchers.IO) { PlaylistEmbeddedFonts.load(File(folder)) }
    }
    return fonts
}
