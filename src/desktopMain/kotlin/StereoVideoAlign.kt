import fr.camera3d.camera.feature_camera.video.VideoNaming
import fr.camera3d.camera.shared.RawEditedLabel
import fr.camera3d.camera.feature_edit.autoalign.AutoAlignOptions
import fr.camera3d.camera.feature_edit.autoalign.StereoWindowMode
import fr.camera3d.camera.shared.nextAvailableSuffixedFilename
import org.opencv.core.CvException
import fr.camera3d.camera.feature_edit.videoalign.Mp4
import fr.camera3d.camera.feature_edit.videoalign.StereoVideoAligner
import fr.camera3d.camera.feature_edit.videoalign.VideoAlignOptions
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CancellationException

/** The extension of an aligned video, consistent with the photos' ".sbs.jpg". */
const val SbsVideoExtension = RawEditedLabel.SBS_VIDEO_EXTENSION

/**
 * Desktop side of the video alignment: makes "..._0012_editedN.sbs.mp4" from the left and right videos behind a
 * first frames photo (see VideoNaming), with the portable StereoVideoAligner (synced package feature_edit.videoalign). The frames are
 * decoded by VLC, encoded by Windows, and the sound, metadata and date of the left video (or right, if it has none) are copied.
 */
object StereoVideoAlign {
    /** The left and right videos of [photo], null if it isn't the first frames of a video or if one is missing. */
    fun eyeVideosOf(photo: File): Pair<File, File>? {
        val videos = VideoNaming.eyeVideoNames(photo.name).map { File(photo.absoluteFile.parentFile, it) }
        return if (videos.size == 2 && videos.all { it.isFile }) videos[0] to videos[1] else null
    }

    /**
     * Blocking and slow: call it on a background thread.
     * @return the video, null if the frames couldn't be aligned
     * @throws IOException if a video can't be read or the result can't be written
     * @throws CancellationException once [isCancelled] is true
     */
    fun align(photo: File, options: VideoAlignOptions, autoAlignOptions: AutoAlignOptions, onProgress: (Float) -> Unit, isCancelled: () -> Boolean): File? {
        val (left, right) = eyeVideosOf(photo) ?: throw IOException("Missing video for ${photo.name}")
        AutoAlign.ensureOpenCvLoaded()
        val leftInfo = Mp4.readInfo(left)
        val rightInfo = Mp4.readInfo(right)
        // Encoded in the temporary folder: an unfinished video never shows up next to the photos.
        val encoded = File.createTempFile("sbs3d-video", ".mp4")
        var partial: File? = null
        try {
            val aligned = StereoVideoAligner(
                openLeft = { VlcFrameReader(left, leftInfo) },
                openRight = { VlcFrameReader(right, rightInfo) },
                openWriter = { width, height -> MediaFoundationWriter(encoded, width, height, leftInfo.fps) },
                frameCount = minOf(leftInfo.frameCount, rightInfo.frameCount),
                framesPerSecond = leftInfo.fps,
                // The viewer doesn't apply the stereoscopic window to the videos: the chosen disparity must be the one of the images.
                autoAlignOptions = autoAlignOptions.copy(window = StereoWindowMode.ON_SCREEN),
                focal35mm = AutoAlign.focal35mmOf(photo),
                onProgress = onProgress,
                isCancelled = isCancelled,
            ).align(options)
            if (!aligned) return null
            val target = nextAvailableFile(photo)
            // Not an mp4 name until it is complete, so that the gallery ignores it.
            val unfinished = File(target.path + ".part").also { partial = it }
            Mp4.mux(encoded, listOf(left, right), unfinished)
            Files.move(unfinished.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            // Also keeps the 3D characteristics of the photo if the phones didn't write them in their videos.
            AlignedVideoMetadata.update(target) { it.copy(desc3d = it.desc3d.copy(halfWidth = options.halfWidth)) }
            return target
        } catch (e: CancellationException) {
            throw e // an IllegalStateException too
        } catch (e: IllegalStateException) {
            throw IOException("VLC failed on ${photo.name}: ${e.message}", e)
        } catch (e: CvException) {
            throw IOException("OpenCV failed on ${photo.name}: ${e.message}", e)
        } finally {
            encoded.delete()
            partial?.delete()
        }
    }

    /** "2026-12-25_143000_0012_edited.sbs.mp4", then "_edited2", ... */
    internal fun nextAvailableFile(photo: File): File {
        val baseName = photo.name.substringBefore("__${VideoNaming.LABEL}") + "_"
        val (name, _) = nextAvailableSuffixedFilename(photo, baseName, "edited", SbsVideoExtension, currentSuffixNumber = 0)
        return File(photo.absoluteFile.parentFile, name)
    }
}
