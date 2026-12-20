import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import fr.camera3d.camera.feature_playlists.domain.Playlist
import fr.camera3d.camera.feature_playlists.domain.PlaylistFonts
import fr.camera3d.camera.feature_playlists.service.googleFonts.GoogleFontsStore
import fr.camera3d.camera.feature_playlists.ui.GoogleFontsLoader
import fr.camera3d.camera.feature_playlists.ui.loadPlaylistFonts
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
 * The Google fonts come from [googleFontsStore] instead of the resources, and are displayed even if the
 * playlist doesn't embed its fonts.
 */
object PlaylistEmbeddedFonts {

    /** The downloaded Google fonts, shared by all the playlists (not in a OneDrive-synced folder) */
    private val googleFontsStore: GoogleFontsStore by lazy {
        val appData = System.getenv("LOCALAPPDATA")?.takeIf(String::isNotBlank)?.let(::File)
            ?: File(System.getProperty("user.home"), "AppData/Local")
        val folder = File(appData, "SBS 3D Viewer")
        GoogleFontsStore(fontsDir = File(folder, "google_fonts"), previewsDir = File(folder, "google_fonts_preview"))
    }

    /** Font loader of the font picker and of the text style preview, to provide as LocalGoogleFontsLoader */
    val googleFontsLoader: GoogleFontsLoader by lazy { GoogleFontsLoader(googleFontsStore, ::loadFont) }

    /**
     * Makes the playlist folder hold the font files [playlist] needs, see PlaylistFonts.folderChanges. Never downloads anything: a Google font that isn't in
     * [store] yet is skipped, see [missingEmbeddedFonts]. Blocking IO, throws an IOException if a file
     * can't be written or deleted (e.g. a OneDrive folder offline).
     * @return true if a file was added or deleted
     */
    fun sync(playlist: Playlist, store: GoogleFontsStore = googleFontsStore): Boolean {
        val folder = File(playlist.absolutePath)
        if (!folder.isDirectory) return false
        val present = presentFontFiles(folder)
        val copied = readCopiedFonts(folder)
        val changes = PlaylistFonts.folderChanges(playlist, present, copied)
        val added = mutableSetOf<String>()
        val deleted = mutableSetOf<String>()
        try {
            copyFonts(folder, changes.toAdd, store, added)
            for (filename in changes.toDelete) {
                if (!File(folder, filename).delete()) throw IOException("cannot delete ${File(folder, filename)}")
                deleted += filename
            }
        } finally { // what was done before a failure must be listed too
            val updated = PlaylistFonts.updatedCopiedFiles(copied, present, added, deleted)
            if (updated != copied) writeCopiedFonts(folder, updated)
        }
        return added.isNotEmpty() || deleted.isNotEmpty()
    }

    /** Copies the font files [filenames] into [folder], adding each one copied to [added]. Skips the ones not downloaded yet. */
    private fun copyFonts(folder: File, filenames: Set<String>, store: GoogleFontsStore, added: MutableSet<String>) {
        for (filename in filenames) {
            val tmp = File(folder, "$filename.tmp")
            try {
                val input = if (filename in PlaylistFonts.allFilenames) {
                    PlaylistEmbeddedFonts::class.java.getResourceAsStream("/${PlaylistFonts.RESOURCE_DIR}/$filename")
                        ?: throw IOException("font $filename missing from the app resources")
                } else {
                    store.localFile(filename)?.inputStream() ?: continue
                }
                input.use { tmp.outputStream().use { output -> it.copyTo(output) } }
                // written aside then renamed, so that a failed copy never leaves a truncated font behind
                val dest = File(folder, filename)
                dest.delete()
                if (!tmp.renameTo(dest)) throw IOException("cannot create $dest")
            } catch (e: Exception) {
                tmp.delete()
                throw e as? IOException ?: IOException("cannot copy font $filename: $e", e)
            }
            added += filename
        }
    }

    /** Names listed in [folder]'s PlaylistFonts.COPIED_FONTS_FILENAME. Throws an IOException if it can't be read (OneDrive offline) */
    private fun readCopiedFonts(folder: File): Set<String> {
        val file = File(folder, PlaylistFonts.COPIED_FONTS_FILENAME)
        return if (file.exists()) file.readLines().filter { it.isNotBlank() }.toSet() else emptySet()
    }

    private fun writeCopiedFonts(folder: File, filenames: Set<String>) {
        val file = File(folder, PlaylistFonts.COPIED_FONTS_FILENAME)
        if (filenames.isEmpty()) file.delete() else file.writeText(filenames.sorted().joinToString("\n"))
    }

    /** The Google font files [sync] had to skip: [download] them, then sync again. Blocking IO */
    fun missingEmbeddedFonts(playlist: Playlist, store: GoogleFontsStore = googleFontsStore): Set<String> {
        val folder = File(playlist.absolutePath)
        if (!playlist.embedFonts || !folder.isDirectory) return emptySet()
        return store.missingFiles(playlist, presentFontFiles(folder))
    }

    /**
     * Downloads Google font files into the app folder. Blocking network IO, never throws.
     * @return the failure of each file that couldn't be downloaded
     */
    fun download(filenames: Set<String>): Map<String, IOException> {
        val failures = mutableMapOf<String, IOException>()
        for (filename in filenames) {
            try {
                googleFontsStore.getFile(filename)
            } catch (e: Exception) {
                // the cause alone is often just a host name, meaningless to the user
                failures[filename] = IOException("cannot download the font $filename (${e.message})", e)
            }
        }
        return failures
    }

    /**
     * Downloads the Google fonts missing to display [playlist], see GoogleFontsStore.downloadMissingFiles.
     * Never throws. Blocking network IO.
     * @return true if a file was downloaded: the fonts must be loaded again
     */
    fun downloadMissingGoogleFonts(playlist: Playlist): Boolean =
        googleFontsStore.downloadMissingFiles(playlist, presentFontFiles(File(playlist.absolutePath))) {
            System.err.println("Cannot download the Google fonts of ${playlist.name}: $it")
        }

    private fun presentFontFiles(folder: File): Set<String> =
        folder.list()?.filter { it.endsWith(".ttf") }?.toSet() ?: emptySet()

    /**
     * Font families of the texts of [playlist]: those embedded in its folder and its Google fonts already
     * downloaded, see the shared loadPlaylistFonts. Blocking IO.
     */
    fun load(playlist: Playlist, store: GoogleFontsStore = googleFontsStore): Map<String, FontFamily> {
        val folder = File(playlist.absolutePath)
        return loadPlaylistFonts(
            playlist = playlist,
            presentFiles = presentFontFiles(folder),
            store = store,
            loadEmbedded = { filename, weight, style -> loadFont(File(folder, filename), weight, style) },
            loadFont = ::loadFont,
        )
    }

    /**
     * The font of [file], null if it can't be read or is corrupted. Read into memory: a Font reading its
     * file only when text is first drawn could fail then (OneDrive file offline, playlist renamed or
     * deleted) and crash the window.
     */
    private fun loadFont(file: File, weight: FontWeight, style: FontStyle): Font? = try {
        val bytes = file.readBytes()
        // 0-byte or corrupted file: Skia can't make a typeface of it
        if (bytes.isEmpty() || FontMgr.default.makeFromData(Data.makeFromBytes(bytes)) == null) null
        else Font("${file.absolutePath}:${bytes.size}", bytes, weight, style)
    } catch (e: Exception) {
        System.err.println("Cannot read the font $file: $e")
        null
    }
}

/**
 * Font families of the texts of [playlist] (none for null): those embedded in its folder and its Google
 * fonts, downloaded if needed, to provide as LocalPlaylistFonts. Reloaded when another playlist is shown,
 * when its Google fonts change and whenever [version] changes (fonts copied or deleted).
 */
@Composable
fun rememberPlaylistFonts(playlist: Playlist?, version: Int): Map<String, FontFamily> {
    val googleFilenames = remember(playlist) { playlist?.let { PlaylistFonts.usedGoogleFilenames(it) } ?: emptySet() }
    val fonts by produceState(emptyMap<String, FontFamily>(), playlist?.absolutePath, version, googleFilenames) {
        if (playlist == null) {
            value = emptyMap()
            return@produceState
        }
        // the fonts available at once, then again if some had to be downloaded
        value = withContext(Dispatchers.IO) { PlaylistEmbeddedFonts.load(playlist) }
        if (withContext(Dispatchers.IO) { PlaylistEmbeddedFonts.downloadMissingGoogleFonts(playlist) }) {
            value = withContext(Dispatchers.IO) { PlaylistEmbeddedFonts.load(playlist) }
        }
    }
    return fonts
}
