import fr.camera3d.camera.feature_playlists.domain.Playlist
import kotlinx.coroutines.runBlocking
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Covers PlaylistEditorState's on-disk CRUD against a temp playlists root (its rootOverride), never
 * the user's real Pictures/SBS 3D Viewer folder.
 */
class PlaylistEditorStateTest {
    private val root = createTempDirectory("playlists-root").toFile()
    private val sources = createTempDirectory("playlist-sources").toFile()

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
        sources.deleteRecursively()
    }

    private fun realJpeg(dir: File, name: String): File {
        val file = File(dir, name)
        ImageIO.write(BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "jpg", file)
        return file
    }

    @Test
    fun `rename moves the folder and re-resolves every photo to it`() = runBlocking<Unit> {
        val editor = PlaylistEditorState(rootOverride = root)
        editor.startCreate("My List")
        editor.addPhotos(listOf(realJpeg(sources, "a.jpg"), realJpeg(sources, "b.jpg")))

        assertTrue(editor.rename("Renamed List"))
        editor.awaitPendingWrites()

        val playlist = assertNotNull(editor.editing)
        val newFolder = File(root, "RenamedList")
        assertEquals(newFolder.absolutePath, playlist.absolutePath)
        assertFalse(File(root, "MyList").exists())
        for ((filename, imageUriString) in playlist.photos) {
            val file = playlistItemFile(imageUriString)
            assertTrue(file.exists(), "$filename should resolve to an existing file after the rename")
            assertEquals(newFolder.canonicalFile, file.parentFile.canonicalFile)
        }
    }

    @Test
    fun `adding a photo whose name is already taken gets a numbered copy`() = runBlocking<Unit> {
        val editor = PlaylistEditorState(rootOverride = root)
        editor.startCreate("Dupes")
        val photo = realJpeg(sources, "photo.jpg")
        editor.addPhotos(listOf(photo))
        editor.addPhotos(listOf(photo))

        assertEquals(listOf("photo.jpg", "photo (2).jpg"), editor.editing?.photos?.map { it.filename })
        assertFalse(editor.isCopying)
    }

    @Test
    fun `a photo that tells it is half-width switches the half-width setting of its item on`() = runBlocking<Unit> {
        val editor = PlaylistEditorState(rootOverride = root)
        editor.startCreate("Widths")
        val halfWidth = realJpeg(sources, "half.jpg")
        assertTrue(Exif.modifyExif(halfWidth, "ImageDescription", """{"halfWidth": true}"""))
        editor.addPhotos(listOf(realJpeg(sources, "a.jpg"), halfWidth))
        assertEquals(listOf(false, true), editor.editing?.photos?.map { it.isHalfWidth })

        // also in an imported folder without an index
        val folder = File(sources, "Folder").apply { mkdirs() }
        realJpeg(folder, "1.jpg")
        halfWidth.copyTo(File(folder, "2.jpg"))
        assertEquals(listOf(false, true), assertNotNull(editor.importFolder(folder)).photos.map { it.isHalfWidth })
    }

    @Test
    fun `importing a folder copies it in, and a second import of the same name is refused`() = runBlocking<Unit> {
        val external = File(sources, "Trip").apply { mkdirs() }
        realJpeg(external, "1.jpg")
        val editor = PlaylistEditorState(rootOverride = root)

        val imported = assertNotNull(editor.importFolder(external))
        assertEquals(listOf("1.jpg"), imported.photos.map { it.filename })
        assertTrue(File(root, "Trip/1.jpg").exists())
        assertTrue(File(external, "1.jpg").exists(), "the source folder must be left untouched")

        assertNull(editor.importFolder(external))
        assertFalse(editor.isCopying)
    }

    @Test
    fun `importing a folder without an index writes one and notifies, but not when it already had one`() = runBlocking<Unit> {
        val plain = File(sources, "Plain").apply { mkdirs() }
        realJpeg(plain, "1.jpg")
        val editor = PlaylistEditorState(rootOverride = root)

        assertNotNull(editor.importFolder(plain))
        val index = File(root, "Plain/playlistIndex.yaml")
        assertTrue(index.exists(), "the index must be written at import time")
        assertEquals(listOf("1.jpg"), Playlist.loadPlaylist(DesktopPlaylistStorage(root), "Plain").photos.map { it.filename })
        assertNotNull(editor.indexCreatedNotice)
        editor.consumeIndexCreatedNotice()

        val withIndex = File(sources, "WithIndex").apply { mkdirs() }
        realJpeg(withIndex, "1.jpg")
        index.copyTo(File(withIndex, "playlistIndex.yaml"))
        assertNotNull(editor.importFolder(withIndex))
        assertNull(editor.indexCreatedNotice)
    }

    @Test
    fun `deleteItem removes the photo from the index and from disk`() = runBlocking<Unit> {
        val editor = PlaylistEditorState(rootOverride = root)
        editor.startCreate("Delete")
        editor.addPhotos(listOf(realJpeg(sources, "a.jpg"), realJpeg(sources, "b.jpg")))
        editor.openItem(0)

        assertTrue(editor.deleteItem())
        editor.awaitPendingWrites()

        assertEquals(listOf("b.jpg"), editor.editing?.photos?.map { it.filename })
        assertFalse(File(root, "Delete/a.jpg").exists())
    }

    @Test
    fun `edits return at once and reach the disk in order`() = runBlocking<Unit> {
        val editor = PlaylistEditorState(rootOverride = root)
        editor.startCreate("Order")
        editor.addPhotos(listOf(realJpeg(sources, "a.jpg")))
        for (i in 1..20) assertTrue(editor.modifySubtitle("subtitle $i"))
        editor.openItem(0)
        assertTrue(editor.modifyItemComment("comment"))
        // Optimistic: already in memory before anything is written.
        assertEquals("subtitle 20", editor.editing?.subtitle)

        editor.awaitPendingWrites()

        val onDisk = Playlist.loadPlaylist(DesktopPlaylistStorage(root), "Order")
        assertEquals("subtitle 20", onDisk.subtitle)
        assertEquals("comment", onDisk.photos.single().comment)
        assertEquals(null, editor.writeError)
    }

    @Test
    fun `a write that fails is reported instead of thrown`() = runBlocking<Unit> {
        val editor = PlaylistEditorState(rootOverride = root)
        editor.startCreate("Gone")
        editor.awaitPendingWrites()
        // The folder disappears behind the app's back (e.g. deleted in Explorer).
        File(root, "Gone").deleteRecursively()

        assertTrue(editor.modifySubtitle("lost"))
        editor.awaitPendingWrites()

        assertNotNull(editor.writeError)
        editor.consumeWriteError()
        assertNull(editor.writeError)
    }

    @Test
    fun `deleting a playlist removes its folder and the rescanned list no longer shows it`() = runBlocking<Unit> {
        val editor = PlaylistEditorState(rootOverride = root)
        editor.startCreate("Keep")
        editor.startCreate("Drop")
        editor.addPhotos(listOf(realJpeg(sources, "a.jpg")))

        assertTrue(editor.delete())
        assertNull(editor.editing)
        editor.openList()
        editor.awaitPendingWrites()

        assertFalse(File(root, "Drop").exists())
        assertEquals(listOf("Keep"), editor.all.map { it.name })
        assertFalse(editor.isLoadingList)
    }
}
