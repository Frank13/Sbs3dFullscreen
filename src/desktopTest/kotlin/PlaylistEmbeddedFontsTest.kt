import fr.camera3d.camera.feature_playlists.domain.Playlist
import fr.camera3d.camera.feature_playlists.domain.PlaylistType
import fr.camera3d.camera.feature_playlists.domain.TextFontFamily
import fr.camera3d.camera.feature_playlists.domain.TextStyleConfig
import fr.camera3d.camera.feature_playlists.domain.GoogleFontsCatalog
import fr.camera3d.camera.feature_playlists.service.googleFonts.GoogleFontsStore
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaylistEmbeddedFontsTest {

    @Test
    fun `ticking embedFonts copies the fonts used, unticking deletes them`() {
        val dir = createTempDirectory("playlist-fonts-test").toFile()
        try {
            val playlist = Playlist(name = "p", type = PlaylistType.EXTERNAL_STORAGE, absolutePath = dir.absolutePath,
                titleStyle = TextStyleConfig.TITLE_DEFAULT.copy(fontFamily = TextFontFamily.SERIF, bold = true),
                embedFonts = true)

            assertTrue(PlaylistEmbeddedFonts.sync(playlist))
            assertEquals(setOf("NotoSerif-Bold.ttf", "NotoSerif-Regular.ttf"), dir.list()!!.toSet())
            assertFalse(PlaylistEmbeddedFonts.sync(playlist), "nothing left to copy")
            assertEquals(setOf("serif"), PlaylistEmbeddedFonts.load(playlist).keys)

            // a corrupted regular file: the family falls back to the system font instead of crashing when drawn
            File(dir, "NotoSerif-Regular.ttf").writeText("not a font")
            assertTrue(PlaylistEmbeddedFonts.load(playlist).isEmpty())

            assertTrue(PlaylistEmbeddedFonts.sync(playlist.copy(embedFonts = false)))
            assertTrue(dir.list()!!.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `the font catalog is bundled with the app`() {
        assertTrue(GoogleFontsCatalog.fonts.size > 1000)
    }

    /** No network: the "downloaded" Lobster is a copy of a bundled font */
    @Test
    fun `a downloaded Google font is displayed, embedded and deleted like the bundled ones`() {
        val root = createTempDirectory("playlist-google-fonts-test").toFile()
        try {
            val dir = File(root, "playlist").apply { mkdirs() }
            val fontsDir = File(root, "fonts").apply { mkdirs() }
            val store = GoogleFontsStore(fontsDir, File(root, "previews"))
            val playlist = Playlist(name = "p", type = PlaylistType.EXTERNAL_STORAGE, absolutePath = dir.absolutePath,
                titleStyle = TextStyleConfig.TITLE_DEFAULT.copy(googleFont = "Lobster", bold = true))
            val embedding = playlist.copy(embedFonts = true)

            // not downloaded yet: system font, and nothing to copy
            assertTrue(PlaylistEmbeddedFonts.load(playlist, store).isEmpty())
            assertEquals(emptySet(), PlaylistEmbeddedFonts.missingEmbeddedFonts(playlist, store))
            assertEquals(setOf("Lobster-Regular.ttf"), PlaylistEmbeddedFonts.missingEmbeddedFonts(embedding, store))
            PlaylistEmbeddedFonts.sync(embedding, store)
            assertFalse(File(dir, "Lobster-Regular.ttf").exists())

            javaClass.getResourceAsStream("/playlist_fonts/ComingSoon.ttf")!!.use { input ->
                File(fontsDir, "Lobster-Regular.ttf").outputStream().use { input.copyTo(it) }
            }
            assertEquals(setOf("Lobster"), PlaylistEmbeddedFonts.load(playlist, store).keys)
            assertTrue(PlaylistEmbeddedFonts.sync(embedding, store))
            assertTrue(File(dir, "Lobster-Regular.ttf").length() > 0)
            assertEquals(emptySet(), PlaylistEmbeddedFonts.missingEmbeddedFonts(embedding, store))

            // the embedded file is damaged: the downloaded one is used
            File(dir, "Lobster-Regular.ttf").writeText("not a font")
            assertEquals(setOf("Lobster"), PlaylistEmbeddedFonts.load(embedding, store).keys)

            // a font file of the user's own is never deleted
            File(dir, "MyOwnFont.ttf").writeText("mine")
            assertTrue(PlaylistEmbeddedFonts.sync(playlist, store))
            assertEquals(setOf("MyOwnFont.ttf"), dir.list()!!.toSet())

            // neither is one named like a Google font, even once the playlist has embedded that font
            File(dir, "Lobster-Regular.ttf").writeText("mine too")
            assertFalse(PlaylistEmbeddedFonts.sync(playlist, store))
            assertFalse(PlaylistEmbeddedFonts.sync(embedding, store))
            assertFalse(PlaylistEmbeddedFonts.sync(playlist, store))
            assertEquals("mine too", File(dir, "Lobster-Regular.ttf").readText())
        } finally {
            root.deleteRecursively()
        }
    }
}
