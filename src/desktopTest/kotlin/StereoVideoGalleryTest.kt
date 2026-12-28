import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Covers how the gallery shows the 3 files of a stereo video recorded by CameraSync3D (see VideoNaming). */
class StereoVideoGalleryTest {
    private val dir = createTempDirectory("stereo-video-test").toFile()
    private val left = "2026-12-25_143000_L_0012.mp4"
    private val right = "2026-12-25_143000_R_0012.mp4"
    private val firstFrame = "2026-12-25_143000_0012__video.sbs.jpg"
    private val edited = "2026-12-25_143000_0012_edited.sbs.jpg"

    @AfterTest
    fun deleteDir() {
        dir.deleteRecursively()
    }

    private fun galleryNames(vararg names: String): List<String> {
        names.forEach { File(dir, it).writeBytes(byteArrayOf(1)) }
        return scanGalleryDirectory(dir).flatMap { group -> group.files.map { it.name } }
    }

    @Test
    fun `a stereo video is shown by its first frames only`() {
        assertEquals(listOf(firstFrame, edited, "holiday.mp4"), galleryNames(left, right, firstFrame, edited, "holiday.mp4"))
    }

    @Test
    fun `an incomplete stereo video keeps all its files`() {
        assertEquals(listOf(left, right), galleryNames(left, right))
        File(dir, left).delete()
        assertEquals(listOf(firstFrame, right), galleryNames(firstFrame))
    }

    @Test
    fun `the first frames are labelled video`() {
        assertEquals("video", rawEditedLabel(File(dir, firstFrame)))
        assertEquals("", rawEditedLabel(File(dir, "holiday_video.jpg")))
    }

    @Test
    fun `an edited copy replaces the video marker and is the best version`() {
        val source = File(dir, firstFrame)
        assertEquals(edited, AutoAlign.nextAvailableFile(source).name)
        assertEquals(setOf(File(dir, edited)), bestVersionsOnly(listOf(source, File(dir, edited))))
    }

    @Test
    fun `an aligned video is labelled edited and opens in the video viewer`() {
        val aligned = "2026-12-25_143000_0012_edited2.sbs.mp4"
        assertEquals(listOf(firstFrame, aligned), galleryNames(left, right, firstFrame, aligned))
        assertEquals("edited2", rawEditedLabel(File(dir, aligned)))
        val viewModel = AppViewModel(null)
        val group = scanGalleryDirectory(dir).single()
        viewModel.openGalleryImage(group, 0)
        assertEquals(Screen.ImageView, viewModel.screen)
        if (Vlc.isInstalled()) {
            viewModel.openGalleryImage(group, 1)
            assertEquals(Screen.VideoView, viewModel.screen)
        }
    }
}
