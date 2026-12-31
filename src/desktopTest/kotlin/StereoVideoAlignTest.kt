import androidx.compose.ui.graphics.toComposeImageBitmap
import fr.camera3d.camera.feature_edit.autoalign.AutoAlignOptions
import fr.camera3d.camera.feature_edit.autoalign.EyeDisparityMode
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.geometry.Geometry
import org.opencv.imgproc.Imgproc
import fr.camera3d.camera.feature_edit.videoalign.AlignmentTrack
import fr.camera3d.camera.feature_edit.videoalign.FrameMatches
import fr.camera3d.camera.feature_edit.videoalign.Mp4
import fr.camera3d.camera.feature_edit.videoalign.VideoAlignAspect
import fr.camera3d.camera.feature_edit.videoalign.VideoAlignHeight
import fr.camera3d.camera.feature_edit.videoalign.VideoAlignMode
import fr.camera3d.camera.feature_edit.videoalign.VideoAlignOptions
import fr.camera3d.camera.feature_edit.videoalign.VideoEyeLayout
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import kotlin.io.path.createTempDirectory
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Covers the alignment of the left and right videos of a stereo video, on generated ones. Needs VLC, like the feature. */
class StereoVideoAlignTest {
    // é: the paths given to VLC and Media Foundation aren't always plain ASCII
    private val dir = createTempDirectory("vidéo-align-test").toFile()
    private val photo = File(dir, "2026-12-25_143000_0012__video.sbs.jpg")
    private val left = File(dir, "2026-12-25_143000_L_0012.mp4")
    private val right = File(dir, "2026-12-25_143000_R_0012.mp4")

    @AfterTest
    fun deleteDir() {
        dir.deleteRecursively()
    }

    /** Random colored blobs: many features. */
    private fun scene(): Mat {
        val random = Random(1)
        val scene = Mat(500, 700, CvType.CV_8UC3, Scalar(90.0, 120.0, 60.0))
        repeat(500) {
            Imgproc.circle(scene, Point(random.nextDouble(700.0), random.nextDouble(500.0)), 3 + random.nextInt(12),
                Scalar(random.nextDouble(255.0), random.nextDouble(255.0), random.nextDouble(255.0)), -1)
        }
        return scene
    }

    /** @param rotation of the camera in degrees, for each frame */
    private fun writeVideo(file: File, frames: Int, dy: Double, rotation: (Int) -> Double) {
        val scene = scene()
        MediaFoundationWriter(file, Width, Height, 30.0).use { writer ->
            for (i in 0 until frames) {
                val m = Geometry.getRotationMatrix2D(Point(350.0, 250.0), rotation(i), 1.0)
                m.put(0, 2, m.get(0, 2)[0] - 110)
                m.put(1, 2, m.get(1, 2)[0] - 70 + dy)
                val frame = Mat()
                Imgproc.warpAffine(scene, frame, m, Size(Width.toDouble(), Height.toDouble()))
                writer.write(frame, i * 1_000_000L / 30)
                frame.release()
                m.release()
            }
            writer.finish()
        }
        scene.release()
    }

    private fun prepare(frames: Int, rightRotation: (Int) -> Double) {
        assumeTrue(Vlc.isInstalled())
        AutoAlign.ensureOpenCvLoaded()
        photo.writeBytes(byteArrayOf(1))
        writeVideo(left, frames, dy = 0.0) { 0.0 }
        writeVideo(right, frames, dy = 6.0, rightRotation)
    }

    private fun align(mode: VideoAlignMode, onProgress: (Float) -> Unit = {}, isCancelled: () -> Boolean = { false }) =
        align(VideoAlignOptions(mode), onProgress, isCancelled)

    private fun align(options: VideoAlignOptions, onProgress: (Float) -> Unit = {}, isCancelled: () -> Boolean = { false }) =
        StereoVideoAlign.align(photo, options, AutoAlignOptions(eyeDisparity = EyeDisparityMode.UNCHANGED), onProgress, isCancelled)

    /** Mean difference between both halves of each frame: the generated scene is flat, so they match once aligned. */
    private fun halvesDifferences(video: File): List<Double> = VlcFrameReader(video, Mp4.readInfo(video)).use { reader ->
        generateSequence { reader.next() }.map { frame ->
            val half = frame.mat.cols() / 2
            val difference = Mat()
            Core.absdiff(Mat(frame.mat, Rect(0, 0, half, frame.mat.rows())), Mat(frame.mat, Rect(half, 0, half, frame.mat.rows())), difference)
            Core.mean(difference).`val`.take(3).average().also { frame.mat.release(); difference.release() }
        }.toList()
    }

    @Test
    fun `the alignment of the first frame is applied to the whole video`() {
        prepare(frames = 20) { 1.5 }
        val progress = mutableListOf<Float>()
        val result = align(VideoAlignMode.FIRST_FRAME, progress::add)!!
        assertEquals("2026-12-25_143000_0012_edited.sbs.mp4", result.name)
        val differences = halvesDifferences(result)
        assertEquals(20, differences.size)
        assertTrue(differences.max() < 12, "$differences")
        assertEquals(1f, progress.last())
        assertEquals("2026-12-25_143000_0012_edited2.sbs.mp4", StereoVideoAlign.nextAvailableFile(photo).name)
        assertEquals(setOf(photo.name, left.name, right.name, result.name), dir.list()!!.toSet())
    }

    @Test
    fun `each frame gets its own alignment when a camera moves`() {
        prepare(frames = 20) { it * 0.15 }
        val each = halvesDifferences(align(VideoAlignMode.EACH_FRAME)!!)
        val single = halvesDifferences(align(VideoAlignMode.FIRST_FRAME)!!)
        assertEquals(20, each.size)
        assertTrue(each.max() < 12, "$each")
        assertTrue(single.last() > each.last() * 1.5, "single=$single each=$each")
    }

    @Test
    fun `the size of the video follows the options`() {
        fun layout(width: Int, height: Int, aspect: VideoAlignAspect, maxHeight: VideoAlignHeight, halfWidth: Boolean = false) =
            VideoEyeLayout.of(width, height, VideoAlignOptions(aspect = aspect, height = maxHeight, halfWidth = halfWidth))
        val current = VideoAlignAspect.CURRENT
        val full = VideoAlignHeight.CURRENT
        val max1080 = VideoAlignHeight.MAX_1080
        assertEquals(VideoEyeLayout(1880, 1050, 0, 0, 1880, 1050), layout(1881, 1051, current, full))
        assertEquals(VideoEyeLayout(940, 1050, 0, 0, 940, 1050), layout(1881, 1051, current, max1080, halfWidth = true))
        // bars on the sides, then at the top and bottom
        assertEquals(VideoEyeLayout(1920, 1080, 240, 0, 1440, 1080), layout(1440, 1080, VideoAlignAspect.RATIO_16_9, full))
        assertEquals(VideoEyeLayout(960, 1080, 120, 0, 720, 1080), layout(2880, 2160, VideoAlignAspect.RATIO_16_9, max1080, halfWidth = true))
        assertEquals(VideoEyeLayout(1440, 1080, 0, 134, 1440, 810), layout(1920, 1080, VideoAlignAspect.RATIO_4_3, max1080))
        assertEquals(VideoEyeLayout(1920, 1440, 0, 180, 1920, 1080), layout(1920, 1080, VideoAlignAspect.RATIO_4_3, full))
        // the encoders' limits: a 4K eye only fits squeezed
        assertEquals(VideoEyeLayout(1920, 2160, 0, 0, 1920, 2160), layout(3840, 2160, current, full, halfWidth = true))
        assertEquals(VideoEyeLayout(2048, 1152, 0, 0, 2048, 1152), layout(3840, 2160, current, full))
    }

    @Test
    fun `a half width 16-9 video has black bars and tells it is squeezed`() {
        prepare(frames = 3) { 1.5 }
        val result = align(VideoAlignOptions(aspect = VideoAlignAspect.RATIO_16_9, halfWidth = true))!!
        assertEquals(true, isHalfWidth(result))
        assertTrue(Exif3d.setFavoriteInExif(result, true))
        assertEquals(true, isHalfWidth(result))
        assertTrue(halvesDifferences(result).max() < 12)
        VlcFrameReader(result, Mp4.readInfo(result)).use { reader ->
            val mat = reader.next()!!.mat
            val eyeWidth = mat.cols() / 2
            assertEquals(16.0 / 9 / 2, eyeWidth / mat.rows().toDouble(), 0.02)
            fun brightness(x: Int, width: Int) = Core.mean(Mat(mat, Rect(x, 0, width, mat.rows()))).`val`.take(3).average()
            for (eyeX in listOf(0, eyeWidth)) {
                assertTrue(brightness(eyeX, 10) < 5)
                assertTrue(brightness(eyeX + eyeWidth - 10, 10) < 5)
                assertTrue(brightness(eyeX + eyeWidth / 2 - 20, 40) > 50)
            }
            mat.release()
        }
        // a picture extracted from it stays squeezed and tells it, with or without the first frames photo
        val frame = java.awt.image.BufferedImage(200, 100, java.awt.image.BufferedImage.TYPE_INT_RGB)
        fun extract() = FrameExtract.save(result, frame.toComposeImageBitmap(), 0).also { assertNull(it.exifError) }.file
        photo.delete()
        val alone = extract()
        assertEquals(200, javax.imageio.ImageIO.read(alone).width)
        assertEquals(true, isHalfWidth(alone))
        javax.imageio.ImageIO.write(frame, "jpg", photo)
        assertTrue(Exif.modifyExif(photo, "ImageDescription", """{"baseMm":65}"""))
        val picture = extract()
        assertEquals(true, isHalfWidth(picture))
        assertEquals(65, Exif3d.get3dCameraCharacteristics(picture)?.baseMm)
        // kept by the changes made to the picture
        assertTrue(Exif3d.setFavoriteInExif(picture, true))
        assertEquals(true, isHalfWidth(picture))
        assertEquals(false, isHalfWidth(align(VideoAlignMode.FIRST_FRAME)!!))
    }

    private fun isHalfWidth(file: File) = Exif3dFlagsCache.get(file).halfWidth

    @Test
    fun `the colors are kept`() {
        prepare(frames = 3) { 0.0 }
        fun meanColor(file: File) = VlcFrameReader(file, Mp4.readInfo(file)).use { reader ->
            val mat = reader.next()!!.mat
            Core.mean(mat).`val`.take(3).also { mat.release() }
        }
        val scene = scene()
        val expected = Core.mean(Mat(scene, Rect(110, 70, Width, Height))).`val`.take(3)
        val actual = meanColor(left)
        assertTrue(expected.zip(actual).all { (e, a) -> abs(e - a) < 3 }, "expected $expected, was $actual")
    }

    @Test
    fun `nothing is left after a cancellation or a failure`() {
        prepare(frames = 10) { 0.0 }
        val before = dir.list()!!.toSet()
        var calls = 0
        assertFailsWith<CancellationException> { align(VideoAlignMode.FIRST_FRAME, isCancelled = { ++calls > 5 }) }
        right.writeBytes(ByteArray(0))
        assertFailsWith<IOException> { align(VideoAlignMode.FIRST_FRAME) }
        assertEquals(before, dir.list()!!.toSet())
        right.delete()
        assertNull(StereoVideoAlign.eyeVideosOf(photo))
    }

    /** Matches of a camera shifted and rotated, seen in a part of the image only: the perspectives can't be measured. */
    private fun matches(shift: Double, degrees: Double, seed: Int): FrameMatches {
        val random = Random(seed)
        val a = Math.toRadians(degrees)
        return FrameMatches(FloatArray(4 * 100).also { p ->
            for (k in 0 until 100) {
                val x = random.nextDouble(-100.0, 200.0)
                val y = random.nextDouble(-100.0, 150.0)
                p[4 * k] = x.toFloat()
                p[4 * k + 1] = (y + random.nextDouble(-1.0, 1.0)).toFloat()
                p[4 * k + 2] = (x * cos(a) - y * sin(a) + random.nextDouble(0.0, 30.0)).toFloat()
                p[4 * k + 3] = (x * sin(a) + y * cos(a) + shift + random.nextDouble(-1.0, 1.0)).toFloat()
            }
        })
    }

    @Test
    fun `the alignment follows the cameras without any jolt`() {
        val frames = List(60) { i -> if (i in 20..22) null else matches(shift = i * 0.5, degrees = i * 0.03, seed = i) }
        val solutions = AlignmentTrack(frames, focalPx = 1300.0, framesPerSecond = 30.0).solve()!!
        fun y(m: DoubleArray, x: Double, y: Double) = (m[3] * x + m[4] * y + m[5]) / (m[6] * x + m[7] * y + m[8])
        fun error(i: Int, x: Double, y: Double): Double {
            val a = Math.toRadians(i * 0.03)
            return y(solutions[i].right, x * cos(a) - y * sin(a), x * sin(a) + y * cos(a) + i * 0.5) - y(solutions[i].left, x, y)
        }
        // the unmeasured frames get the alignment of the nearest measured one
        for (i in 5..54) assertTrue(abs(error(i, 50.0, 20.0)) < if (i in 20..22) 1.5 else 1.0, "frame $i: ${error(i, 50.0, 20.0)}")
        // far from every match
        val corner = solutions.map { y(it.right, -540.0, -720.0) }
        assertTrue(corner.zipWithNext().all { (a, b) -> abs(a - b) < 3 }, "$corner")
        assertNull(AlignmentTrack(listOf(null, null), 1300.0, 30.0).solve())
    }

    private companion object {
        const val Width = 480
        const val Height = 360
    }
}
