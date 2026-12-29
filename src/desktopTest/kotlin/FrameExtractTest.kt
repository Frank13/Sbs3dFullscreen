import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.apache.commons.imaging.Imaging
import org.apache.commons.imaging.formats.jpeg.JpegImageMetadata
import org.apache.commons.imaging.formats.tiff.constants.ExifTagConstants
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Covers "Extract 3D picture": the name, pixels and EXIF of the photo. */
class FrameExtractTest {
    private val dir = createTempDirectory("vidéo-extract-test").toFile()
    private val video = File(dir, "2026-12-25_143000_0012_edited2.sbs.mp4").apply { writeBytes(byteArrayOf(1)) }

    @AfterTest
    fun deleteDir() {
        dir.deleteRecursively()
    }

    /** Red left half, blue right half. */
    private fun image() = BufferedImage(640, 240, BufferedImage.TYPE_INT_RGB).apply {
        createGraphics().run {
            color = Color(200, 30, 40); fillRect(0, 0, 320, 240)
            color = Color(20, 60, 210); fillRect(320, 0, 320, 240)
            dispose()
        }
    }

    private fun frame(): ImageBitmap = image().toComposeImageBitmap()

    private fun dateOf(photo: File) = (Imaging.getMetadata(photo) as JpegImageMetadata)
        .findExifValueWithExactMatch(ExifTagConstants.EXIF_TAG_DATE_TIME_ORIGINAL)?.stringValue

    @Test
    fun `the time of the video is added to its timestamp`() {
        fun name(video: String, timeMs: Long) = FrameExtract.nameAt(video, timeMs).base
        assertEquals("2026-12-25_143007_0012", name("2026-12-25_143000_0012_edited.sbs.mp4", 7_999))
        assertEquals("2026-12-25_143000_0012", name("2026-12-25_143000_L_0012.mp4", 0))
        assertEquals("2027-01-01_000005_0012", name("2026-12-31_235950_0012_edited3.sbs.mp4", 15_000))
        assertEquals("20260615_122640", name("20260615_122530.mp4", 70_000))
        assertEquals("20260615_122532", name("PXL_20260615_122530123.mp4", 2_000))
        assertEquals("holiday_1m07s", name("holiday.sbs.mp4", 67_000))
        assertEquals("99999999_999999_0m01s", name("99999999_999999.mp4", 1_000))
    }

    @Test
    fun `the photo has the pixels and the date of the frame`() {
        val saved = FrameExtract.save(video, frame(), 7_300)
        assertEquals("2026-12-25_143007_0012__raw.sbs.jpg", saved.file.name)
        assertNull(saved.exifError)
        assertEquals("raw", rawEditedLabel(saved.file))
        assertEquals("2026:12:25 14:30:07", dateOf(saved.file))
        val photo = ImageIO.read(saved.file)
        assertEquals(640 to 240, photo.width to photo.height)
        for ((x, expected) in listOf(100 to Color(200, 30, 40), 500 to Color(20, 60, 210))) {
            val actual = Color(photo.getRGB(x, 120))
            assertTrue(abs(actual.red - expected.red) < 6 && abs(actual.green - expected.green) < 6 && abs(actual.blue - expected.blue) < 6, "$actual")
        }
    }

    @Test
    fun `an existing photo is never overwritten`() {
        val names = List(3) { FrameExtract.save(video, frame(), 7_000 + it * 33L).file.name }
        assertEquals(listOf("", "-2", "-3").map { "2026-12-25_143007_0012${it}__raw.sbs.jpg" }, names)
        assertEquals(listOf("raw", "raw", "raw"), names.map { rawEditedLabel(File(dir, it)) })
    }

    @Test
    fun `the EXIF comes from the first frames, without what only concerns them`() {
        val firstFrames = File(dir, "2026-12-25_143000_0012__video.sbs.jpg")
        ImageIO.write(image(), "jpg", firstFrames)
        assertTrue(Exif.modifyExifList(firstFrames, listOf("ImageDescription" to """{"baseMm":65, "triggerMode":"wifi", "extMode":"none", "deviceCount": "2", "favorite": true}""", "Copyright" to "me")))
        val saved = FrameExtract.save(video, frame(), 7_000)
        assertNull(saved.exifError)
        assertEquals("me", Exif.getExifCopyright(saved.file))
        assertEquals(65, Exif3d.get3dCameraCharacteristics(saved.file)?.baseMm)
        assertEquals(false, Exif3d.getFavoriteFromExif(saved.file))
        assertEquals("2026:12:25 14:30:07", dateOf(saved.file))
    }

    @Test
    fun `a photo that cannot be written is an IOException`() {
        assertFailsWith<IOException> { FrameExtract.save(File(dir, "missing/2026-12-25_143000_0012.mp4"), frame(), 0) }
    }

    @Test
    fun `video times`() {
        assertEquals("0:07", formatVideoTime(7_999, false))
        assertEquals("12:07.03", formatVideoTime(727_033, true))
        assertEquals("1:02:03", formatVideoTime(3_723_000, false))
    }
}
