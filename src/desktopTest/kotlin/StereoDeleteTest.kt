import fr.camera3d.camera.shared.EyeSide
import fr.camera3d.camera.shared.StereoDeleteKind
import kotlinx.coroutines.runBlocking
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Covers what is deleted, and what can be kept, for a stereo video and for a photo (see StereoDelete). */
class StereoDeleteTest {
    private val dir = createTempDirectory("stereo-delete-test").toFile()
    private val left = "2026-12-25_143000_L_0012.mp4"
    private val right = "2026-12-25_143000_R_0012.mp4"
    private val firstFrame = "2026-12-25_143000_0012__video.sbs.jpg"
    private val raw = "2026-12-25_143000_0013__raw.sbs.jpg"

    @AfterTest
    fun deleteDir() {
        dir.deleteRecursively()
    }

    private fun names() = dir.list().orEmpty().toSet()

    /** Opens [shown] then deletes it, with a fake Recycle Bin which can't move the [locked] files. */
    private fun delete(shown: String, keep: EyeSide?, vararg others: String, locked: Set<String> = emptySet()): AppViewModel {
        others.forEach { File(dir, it).writeBytes(byteArrayOf(1)) }
        ImageIO.write(BufferedImage(8, 4, BufferedImage.TYPE_INT_RGB), "jpg", File(dir, shown))
        val viewModel = AppViewModel(File(dir, shown))
        viewModel.recycle = { it.name !in locked && it.delete() }
        runBlocking { viewModel.performDeleteCurrentImage(AppViewModel.DeleteSource.BUTTON, keep) }
        return viewModel
    }

    @Test
    fun `deleting a stereo video deletes its 3 files only`() {
        delete(firstFrame, null, left, right, "holiday.mp4")
        assertEquals(setOf("holiday.mp4"), names())
    }

    @Test
    fun `the left or right video can be kept`() {
        delete(firstFrame, EyeSide.LEFT, left, right)
        assertEquals(setOf(left), names())
        delete(firstFrame, EyeSide.RIGHT, left, right)
        assertEquals(setOf(right), names())
    }

    @Test
    fun `a missing video can't be kept, and nothing is deleted`() {
        val viewModel = delete(firstFrame, EyeSide.RIGHT, left)
        assertEquals(setOf(firstFrame, left), names())
        assertEquals(true, viewModel.saveToast?.deleteFailed)
        assertEquals(setOf(EyeSide.LEFT), stereoDeleteOf(File(dir, firstFrame)).keepableEyes)
    }

    @Test
    fun `the first frames stay when a video can't be deleted`() {
        val viewModel = delete(firstFrame, null, left, right, locked = setOf(left))
        assertEquals(setOf(firstFrame, left, right), names())
        assertEquals(listOf(firstFrame), viewModel.imageFiles.map { it.name })
        assertEquals(true, viewModel.saveToast?.deleteFailed)
    }

    @Test
    fun `keeping an eye of an unedited photo saves it before deleting the photo`() {
        val viewModel = delete(raw, EyeSide.LEFT)
        val kept = viewModel.imageFiles.single()
        assertEquals(setOf(kept.name), names())
        assertEquals(4, ImageIO.read(kept).width)
    }

    @Test
    fun `an edited photo or first frames without videos are just deleted`() {
        for (name in listOf("2026-12-25_143000_0013_edited.sbs.jpg", firstFrame)) {
            assertEquals(StereoDeleteKind.PLAIN, stereoDeleteOf(File(dir, name)).kind)
            delete(name, null)
            assertTrue(names().isEmpty())
        }
    }
}
