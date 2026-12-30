import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import fr.camera3d.camera.feature_camera.video.VideoNaming
import fr.camera3d.camera.feature_edit.videoalign.Mp4
import fr.camera3d.camera.feature_edit.videoalign.VideoColors
import org.opencv.core.Core
import org.opencv.core.CvException
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

/** "Extract 3D picture": saves the side-by-side frame shown by a paused video as a photo, next to the video. */
object FrameExtract {
    /** Written by CameraSync3D (see VideoNaming), then by most phones, e.g. "20260615_122530.mp4" or "PXL_20260615_122530123.mp4". */
    private val cameraName = Regex("""^(\d{4}-\d{2}-\d{2}_\d{6})(?:_[LR])?(?:_(\d+))?(?!\d)""")
    private val phoneName = Regex("""^(?:[A-Z]+_)?(\d{8}_\d{6})(?:\d{3})?(?!\d)""")
    private val cameraFormat = format("uuuu-MM-dd_HHmmss")
    private val phoneFormat = format("uuuuMMdd_HHmmss")
    private val exifFormat = format("uuuu:MM:dd HH:mm:ss")

    private fun format(pattern: String) = DateTimeFormatter.ofPattern(pattern).withResolverStyle(ResolverStyle.STRICT)

    /** The beginning of the photo's name, before "__raw.sbs.jpg", and when it was taken if the name of the video tells it. */
    internal class Name(val base: String, val takenAt: LocalDateTime?)

    /**
     * "2026-12-25_143000_0012_edited.sbs.mp4" at 7 s: "2026-12-25_143007_0012". Without any date in the name, the time
     * is appended: "holiday.mp4" at 7 s: "holiday_0m07s".
     */
    internal fun nameAt(videoName: String, timeMs: Long): Name {
        for ((regex, format) in listOf(cameraName to cameraFormat, phoneName to phoneFormat)) {
            val match = regex.find(videoName) ?: continue
            val start = try {
                LocalDateTime.parse(match.groupValues[1], format)
            } catch (_: DateTimeParseException) { // digits that aren't a date
                continue
            }
            val takenAt = start + Duration.ofMillis(timeMs)
            val index = match.groupValues.getOrNull(2).orEmpty()
            return Name(takenAt.format(format) + if (index.isEmpty()) "" else "_$index", takenAt)
        }
        val seconds = timeMs / 1000
        val title = videoName.substringBeforeLast('.').removeSuffix(".sbs")
        return Name("${title}_${seconds / 60}m${"%02d".format(seconds % 60)}s", null)
    }

    /** The photo to create: "-2", "-3"... is added to its index if another one was extracted from the same second. */
    internal fun targetFile(video: File, base: String): File =
        generateSequence(1) { it + 1 }
            .map { n -> File(video.absoluteFile.parentFile, "$base${if (n == 1) "" else "-$n"}__raw.sbs.jpg") }
            .first { !it.exists() }

    /**
     * Blocking: call it on a background thread. The photo of a half-width video is half-width too, and its EXIF says so. The EXIF comes from the first frames photo of the video (see
     * VideoNaming), if it is still there.
     * @throws IOException if the photo can't be written
     */
    internal fun save(video: File, frame: ImageBitmap, timeMs: Long): SavedFile {
        val name = nameAt(video.name, timeMs)
        val jpeg = try {
            encode(frame, colorsOf(video))
        } catch (e: CvException) {
            throw IOException("OpenCV failed on a frame of ${video.name}: ${e.message}", e)
        }
        val target = targetFile(video, name.base)
        try {
            Files.write(target.toPath(), jpeg, StandardOpenOption.CREATE_NEW)
        } catch (e: java.nio.file.FileAlreadyExistsException) {
            throw e // someone else's file: not to be deleted
        } catch (e: IOException) {
            target.delete()
            throw e
        }
        val firstFrames = firstFramesOf(video)
        val exifError = Exif.copyExif(
            source = firstFrames ?: video, // no EXIF in a video: only the date is written
            dest = target,
            imageDescription = Exif3d.descriptionForOtherFrame(firstFrames, halfWidth = Exif3dFlagsCache.get(video).halfWidth),
            takenAt = name.takenAt?.format(exifFormat),
        )
        return SavedFile(target, exifError)
    }

    internal fun firstFramesOf(video: File): File? {
        val (timestamp, index) = cameraName.find(video.name)?.destructured ?: return null
        return File(video.absoluteFile.parentFile, "${timestamp}_${index}__${VideoNaming.LABEL}.sbs.jpg").takeIf { it.isFile }
    }

    private fun colorsOf(video: File): VideoColors? = try {
        Mp4.readInfo(video).colors
    } catch (_: IOException) { // not an mp4
        null
    }

    /**
     * libVLC reads the colors of every video as BT.601 ones, although those of an HD video are BT.709: the reds and
     * greens come out up to 20 levels too dark, which a photo would keep forever.
     */
    internal fun correctColors(bgr: Mat, colors: VideoColors) {
        if (colors.bt601) return
        val matrix = Mat(3, 3, CvType.CV_64F).apply { put(0, 0, *Bt601ToBt709) }
        Core.transform(bgr, bgr, matrix)
        matrix.release()
    }

    // B, G, R rows: the YUV values found again with the BT.601 coefficients, then read with the BT.709 ones.
    private val Bt601ToBt709 = doubleArrayOf(
        1.0418, -0.0277, -0.0141,
        0.0584, 0.8451, 0.0965,
        -0.0141, -0.0723, 1.0864,
    )

    private fun encode(frame: ImageBitmap, colors: VideoColors?): ByteArray {
        AutoAlign.ensureOpenCvLoaded()
        val image = frame.toAwtImage()
        val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        // 0xAARRGGBB, little-endian: B, G, R, A
        val bytes = ByteBuffer.allocate(pixels.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { it.asIntBuffer().put(pixels) }.array()
        val bgra = Mat(image.height, image.width, CvType.CV_8UC4)
        val bgr = Mat()
        val jpeg = MatOfByte()
        try {
            bgra.put(0, 0, bytes)
            Imgproc.cvtColor(bgra, bgr, Imgproc.COLOR_BGRA2BGR)
            if (colors != null) correctColors(bgr, colors)
            Imgcodecs.imencode(".jpg", bgr, jpeg)
            return jpeg.toArray()
        } finally {
            bgra.release()
            bgr.release()
            jpeg.release()
        }
    }
}
