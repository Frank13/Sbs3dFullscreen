import fr.camera3d.camera.feature_edit.autoalign.AutoAlignOptions
import fr.camera3d.camera.feature_edit.autoalign.EyeDisparityMode
import fr.camera3d.camera.feature_edit.autoalign.InfinityDisparity
import fr.camera3d.camera.feature_edit.autoalign.NearFarDisparity
import fr.camera3d.camera.feature_edit.autoalign.StereoWindowMode
import fr.camera3d.camera.feature_edit.autoalign.globalDisparityAfterCrop
import fr.camera3d.camera.feature_edit.autoalign.globalDisparityAfterCut
import fr.camera3d.camera.feature_edit.autoalign.globalDisparityPercent
import fr.camera3d.camera.shared.Desc3d
import java.awt.Dimension
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Covers the global disparity saved in the Exif3d data of edited photos. */
class GlobalDisparityTest {
    private val dir = createTempDirectory("global-disparity-test").toFile()

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun realJpeg(name: String, width: Int = 400, height: Int = 100): File =
        File(dir, name).also { ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "jpg", it) }

    private fun jpegWithDisparity(name: String, percent: Double): File = realJpeg(name).also {
        assertTrue(Exif3d.setFavoriteInExif(it, true))
        assertTrue(Exif.modifyExif(it, "ImageDescription", assertNotNull(Exif3d.descriptionWithGlobalDisparity(it) { percent })))
    }

    private fun disparityOf(file: File): Double? = Exif3d.get3dCameraCharacteristics(file)?.globalDisparityPercent

    @Test
    fun `measured disparity is a rounded percentage of the eye width`() {
        assertEquals(4.33, globalDisparityPercent(NearFarDisparity(near = -10.0, far = 120.0, count = 60), 3000))
        assertNull(globalDisparityPercent(null, 3000))
    }

    @Test
    fun `cutting the width scales the percentage`() {
        assertEquals(6.0, globalDisparityAfterCut(3.0, width = 3000, keptWidth = 1500))
        assertEquals(3.0, globalDisparityAfterCut(3.0, width = 3000, keptWidth = 3000))
        assertNull(globalDisparityAfterCut(null, width = 3000, keptWidth = 1500))
    }

    @Test
    fun `a crop keeps the measured disparity, at most the original one`() {
        assertEquals(1.1, globalDisparityAfterCrop(measured = 1.1, rescaled = 3.0))
        assertEquals(3.0, globalDisparityAfterCrop(measured = 8.2, rescaled = 3.0))
        assertEquals(8.2, globalDisparityAfterCrop(measured = 8.2, rescaled = null))
        assertNull(globalDisparityAfterCrop(measured = null, rescaled = 3.0))
    }

    @Test
    fun `copyExif writes the new disparity and keeps the other fields`() {
        val source = jpegWithDisparity("source.jpg", 3.0)
        val dest = realJpeg("dest.jpg")

        assertNull(Exif.copyExif(source, dest, Exif3d.descriptionWithGlobalDisparity(source) { 4.5 }))

        assertEquals(4.5, disparityOf(dest))
        assertTrue(Exif3d.getFavoriteFromExif(dest))
        assertEquals(3.0, disparityOf(source), "the original must not change")
    }

    @Test
    fun `copyExif writes the disparity even if the source has no EXIF`() {
        val source = realJpeg("source.jpg")
        val dest = realJpeg("dest.jpg")

        assertNull(Exif.copyExif(source, dest, Exif3d.descriptionWithGlobalDisparity(source) { 4.5 }))

        assertEquals(4.5, disparityOf(dest))
    }

    @Test
    fun `an unchanged disparity keeps a plain text description`() {
        val source = realJpeg("source.jpg")
        assertTrue(Exif.modifyExif(source, "ImageDescription", "My holidays"))
        val dest = realJpeg("dest.jpg")

        assertNull(Exif.copyExif(source, dest, Exif3d.descriptionWithGlobalDisparity(source) { it }))

        assertEquals("My holidays", Exif.getExifTag(dest, "ImageDescription"))
    }

    @Test
    fun `a measured disparity doesn't replace a plain text description`() {
        for (caption in listOf("My holidays", "2024", "{not json")) {
            val source = realJpeg("source.jpg")
            assertTrue(Exif.modifyExif(source, "ImageDescription", caption))
            val dest = realJpeg("dest.jpg")

            assertNull(Exif.copyExif(source, dest, Exif3d.descriptionWithGlobalDisparity(source) { 4.5 }))

            assertEquals(caption, Exif.getExifTag(dest, "ImageDescription"))
        }
    }

    @Test
    fun `manual align and keep half update the saved disparity`() {
        val source = jpegWithDisparity("source.jpg", 3.0)

        // 200 px wide eyes shifted by 50 px: 150 px left
        val nudged = assertNotNull(ManualAlign.saveManualAlign(source, 0.25f, 0f))
        assertEquals(4.0, disparityOf(nudged.file))
        assertTrue(Exif3d.getFavoriteFromExif(nudged.file))

        val half = assertNotNull(KeepHalf.saveHalf(source, keepLeft = true))
        assertNull(disparityOf(half.file))
    }

    /** A stereo pair of [eyeWidth] px wide eyes: horizontal bands of cloudy texture whose xR - xL goes from 10 to 40 px. */
    private fun stereoPair(name: String, eyeWidth: Int, height: Int): File {
        val image = BufferedImage(eyeWidth * 2, height, BufferedImage.TYPE_INT_RGB)
        val random = java.util.Random(1)
        val bands = listOf(10, 20, 30, 40)
        val bandHeight = height / bands.size
        bands.forEachIndexed { i, dx ->
            // The texture is wider than an eye, so both are filled up to their edges.
            val noise = BufferedImage((eyeWidth + 100) / 10, bandHeight / 10, BufferedImage.TYPE_INT_RGB)
            for (x in 0 until noise.width) for (y in 0 until noise.height) noise.setRGB(x, y, random.nextInt(256) * 0x010101)
            for ((eyeX, shift) in listOf(0 to 0, eyeWidth to dx)) {
                val g = image.createGraphics()
                g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                g.clipRect(eyeX, i * bandHeight, eyeWidth, bandHeight)
                g.drawImage(noise, eyeX + shift - 50, i * bandHeight, eyeWidth + 100, bandHeight, null)
                g.dispose()
            }
        }
        return File(dir, name).also { ImageIO.write(image, "jpg", it) }
    }

    @Test
    fun `crop measures the disparity left in the result`() {
        val source = stereoPair("pair.jpg", eyeWidth = 900, height = 800)

        // Same depth range in a narrower image: 30 px of 675
        val narrower = assertNotNull(Crop.saveCrop(source, CropRectFraction(0.125f, 0f, 0.75f, 1f)))
        assertEquals(4.44, assertNotNull(disparityOf(narrower.file)), absoluteTolerance = 0.45)

        // Only the two top bands left: 20 - 10 = 10 px of 900
        val topHalf = assertNotNull(Crop.saveCrop(source, CropRectFraction(0f, 0f, 1f, 0.5f)))
        assertEquals(1.11, assertNotNull(disparityOf(topHalf.file)), absoluteTolerance = 0.3)
    }

    @Test
    fun `a crop that can't be measured drops the old disparity but is still saved`() {
        val source = jpegWithDisparity("source.jpg", 3.0) // plain black: nothing to match

        val cropped = assertNotNull(Crop.saveCrop(source, CropRectFraction(0.25f, 0f, 0.5f, 1f)))

        assertNull(disparityOf(cropped.file))
        assertTrue(Exif3d.getFavoriteFromExif(cropped.file))
    }

    @Test
    fun `auto align saves the disparity it measured`() {
        val source = stereoPair("pair.jpg", eyeWidth = 900, height = 800)

        val saved = assertNotNull(AutoAlign.saveAligned(source, AlignKind.VERTICAL))

        assertNull(saved.exifError)
        // 40 - 10 = 30 px of about 900
        assertEquals(3.33, assertNotNull(disparityOf(saved.file)), absoluteTolerance = 0.35)
        assertNull(disparityOf(source))
    }

    @Test
    fun `auto align saves the custom window and shifts the images accordingly`() {
        val source = stereoPair("pair.jpg", eyeWidth = 900, height = 800)
        val options = AutoAlignOptions(eyeDisparity = EyeDisparityMode.INFINITY, infinity = InfinityDisparity.CUSTOM,
            customInfinityPercent = 3.0, window = StereoWindowMode.CUSTOM, customWindowPercent = -2.0)

        for (kind in AlignKind.entries) {
            // 900 x 800 is narrower than 16:9: the percentages are then the ones of the image with its black stripes
            val on16x9 = assertNotNull(AutoAlign.autoAlign(source, kind, options), "$kind")
            assertTrue(on16x9.target16x9 && on16x9.displayWidth > on16x9.eyeWidth * 1.4, "$kind")
            assertEquals(5.0, assertNotNull(on16x9.nearFar).far * 100 / on16x9.displayWidth, absoluteTolerance = 0.4, "$kind")
        }
        val onImageWidth = options.copy(target16x9 = false)
        for (kind in AlignKind.entries) {
            val result = assertNotNull(AutoAlign.autoAlign(source, kind, onImageWidth), "$kind")
            assertEquals(-2.0, result.stereoWindowPercent, "$kind")
            // 5% in the images - 2% for the window = the 3% asked for
            assertEquals(5.0, assertNotNull(result.nearFar).far * 100 / result.eyeWidth, absoluteTolerance = 0.4, "$kind")

            val saved = assertNotNull(AutoAlign.saveAligned(source, kind, onImageWidth), "$kind")
            assertEquals(-2.0, Exif3d.get3dCameraCharacteristics(saved.file)?.stereoWindowZPercent, "$kind")
        }
    }

    @Test
    fun `16 by 9 disparity counts the black stripes on the sides`() {
        assertEquals(3.0, assertNotNull(globalDisparity16x9Percent(4.0, Dimension(8000, 3000), halfWidth = false)), 1e-9) // 4:3
        assertEquals(4.0, assertNotNull(globalDisparity16x9Percent(4.0, Dimension(3840, 1080), halfWidth = false)), 1e-9)
        assertEquals(4.0, assertNotNull(globalDisparity16x9Percent(4.0, Dimension(1920, 1080), halfWidth = true)), 1e-9)
        assertEquals(4.0, assertNotNull(globalDisparity16x9Percent(4.0, Dimension(6000, 1000), halfWidth = false)), 1e-9) // wider
    }

    @Test
    fun `the size of a photo is read, not the one of an unreadable file`() {
        assertEquals(Dimension(400, 100), Exif.getJpegSize(realJpeg("size.jpg")))
        assertNull(Exif.getJpegSize(File(dir, "empty.jpg").also { it.writeBytes(ByteArray(0)) }))
        assertNull(Exif.getJpegSize(File(dir, "missing.jpg")))
    }

    @Test
    fun `a chosen window replaces a plain text description, no window doesn't`() {
        val source = realJpeg("source.jpg")
        assertTrue(Exif.modifyExif(source, "ImageDescription", "My holidays"))

        assertNull(Exif3d.descriptionWithGlobalDisparity(source, 0.0) { 4.5 })
        assertEquals(-1.5, Desc3d.parse(assertNotNull(Exif3d.descriptionWithGlobalDisparity(source, -1.5) { 4.5 })).stereoWindowZPercent)
    }
}
