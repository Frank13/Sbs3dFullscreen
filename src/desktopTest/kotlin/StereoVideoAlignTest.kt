import fr.camera3d.camera.feature_edit.autoalign.SpmWindowMode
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
import fr.camera3d.camera.feature_edit.videoalign.VideoAlignMode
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
        StereoVideoAlign.align(photo, mode, SpmWindowMode.UNCHANGED, onProgress, isCancelled)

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
