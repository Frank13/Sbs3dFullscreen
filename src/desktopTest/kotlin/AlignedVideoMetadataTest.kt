import fr.camera3d.camera.feature_edit.videoalign.Mp4
import fr.camera3d.camera.shared.Desc3d
import fr.camera3d.camera.shared.Video3dMetadata
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Covers what the info panel of an aligned video reads, writes and deletes. */
class AlignedVideoMetadataTest {
    private val dir = createTempDirectory("vidéo-metadata-test").toFile()
    private val video = File(dir, "2026-12-25_143000_0012_edited.sbs.mp4")

    @AfterTest
    fun deleteDir() {
        dir.deleteRecursively()
    }

    private fun writeVideo() {
        assumeTrue(Vlc.isInstalled())
        AutoAlign.ensureOpenCvLoaded()
        val encoded = File(dir, "encoded.mp4")
        MediaFoundationWriter(encoded, 640, 240, 30.0).use { writer ->
            for (i in 0 until 60) {
                val frame = Mat(240, 640, CvType.CV_8UC3, Scalar(i * 4.0, 100.0, 50.0))
                writer.write(frame, i * 1_000_000L / 30)
                frame.release()
            }
            writer.finish()
        }
        Mp4.mux(encoded, emptyList(), video)
        encoded.delete()
        video.setLastModified(System.currentTimeMillis() - 60_000)
    }

    private fun playing(block: (VlcPlayer) -> Unit) {
        val instance = VlcInstance()
        val player = instance.newPlayer()
        val shown = CountDownLatch(1)
        player.setFrameListener { shown.countDown() }
        player.setRepeat(true)
        player.play(video.absolutePath)
        assertTrue(shown.await(10, TimeUnit.SECONDS))
        try {
            block(player)
        } finally {
            player.release()
            instance.release()
        }
    }

    @Test
    fun `the metadata are written while the video plays`() {
        writeVideo()
        assertEquals(Exif3dFlagsCache.Flags(favorite = false, warning = false), Exif3dFlagsCache.get(video))
        playing {
            assertTrue(Exif3d.setFavoriteInExif(video, true))
            assertTrue(Exif3d.setWarningInExif(video, true, "décalage"))
            assertTrue(Exif3d.setTextLegendInExif(video, "Noël\n2026"))
        }
        val metadata = AlignedVideoMetadata.read(video)
        assertTrue(metadata.desc3d.favorite)
        assertEquals("décalage", metadata.desc3d.warningComment)
        assertEquals("Noël\n2026", metadata.legend)
        assertEquals(Exif3dFlagsCache.Flags(favorite = true, warning = true), Exif3dFlagsCache.get(video))

        assertTrue(Exif3d.setFavoriteInExif(video, false))
        assertFalse(Exif3d.getFavoriteFromExif(video))
        assertEquals("Noël\n2026", AlignedVideoMetadata.read(video).legend)
        assertEquals(60, Mp4.readInfo(video).frameCount)
        playing {} // still a valid video
    }

    @Test
    fun `an unreadable video is left untouched`() {
        for (content in listOf(ByteArray(0), ByteArray(300) { 9 })) {
            video.writeBytes(content)
            assertFailsWith<java.io.IOException> { AlignedVideoMetadata.read(video) }
            assertFalse(Exif3d.setFavoriteInExif(video, true))
            assertFalse(Exif3dFlagsCache.get(video).favorite)
            assertTrue(content.contentEquals(video.readBytes()))
        }
    }

    @Test
    fun `a video is deleted while it plays`() {
        writeVideo()
        val viewModel = AppViewModel(video)
        assertEquals(Screen.VideoView, viewModel.screen)
        // What the Recycle Bin does: a move.
        viewModel.recycle = { it.renameTo(File(dir, "recycled")) }
        playing { runBlocking { viewModel.performDeleteCurrentImage(AppViewModel.DeleteSource.BUTTON) } }
        assertFalse(video.exists())
        assertTrue(viewModel.imageFiles.isEmpty())
    }

    @Test
    fun `the 3D characteristics and copyright come from the first frames if the video has none`() {
        writeVideo()
        val photo = File(dir, "2026-12-25_143000_0012__video.sbs.jpg")
        ImageIO.write(BufferedImage(8, 4, BufferedImage.TYPE_INT_RGB), "jpg", photo)
        val desc = Desc3d(baseMm = 65, triggerMode = "wifi", extMode = "video", favorite = true, warning = true)
        assertTrue(Exif.modifyExifList(photo, listOf("ImageDescription" to desc.toString(), "Copyright" to "Me", "UserComment" to "Christmas")))

        val expected = Video3dMetadata(desc.copy(favorite = false, warning = false), copyright = "Me", legend = "Christmas")
        assertEquals(expected, AlignedVideoMetadata.read(video))
        assertTrue(Exif3d.setTextLegendInExif(video, ""))
        photo.delete()
        assertEquals(expected.copy(legend = ""), AlignedVideoMetadata.read(video))
    }
}
