import fr.camera3d.camera.feature_playlists.domain.Playlist
import fr.camera3d.camera.feature_playlists.domain.PlaylistType
import fr.camera3d.camera.feature_playlists.domain.TextFontFamily
import fr.camera3d.camera.feature_playlists.domain.TextStyleConfig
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
            assertEquals(setOf(TextFontFamily.SERIF), PlaylistEmbeddedFonts.load(dir).keys)

            // a corrupted regular file: the family falls back to the system font instead of crashing when drawn
            File(dir, "NotoSerif-Regular.ttf").writeText("not a font")
            assertTrue(PlaylistEmbeddedFonts.load(dir).isEmpty())

            assertTrue(PlaylistEmbeddedFonts.sync(playlist.copy(embedFonts = false)))
            assertTrue(dir.list()!!.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
