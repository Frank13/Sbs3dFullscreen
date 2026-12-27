package fr.camera3d.camera.feature_camera.video

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Names of the 3 files of a stereo video, consistent with the photos (see ImageTransferService.getPhotoName):
 *  - 2026-12-25_143000_L_0012.mp4 : video of the left eye
 *  - 2026-12-25_143000_R_0012.mp4 : video of the right eye
 *  - 2026-12-25_143000_0012__video.sbs.jpg : first frames side by side, shown in the gallery ("__raw" for a photo)
 * The timestamp is the one of the leader in the 3 names.
 * No android.* imports: unit-tested on the JVM.
 */
object VideoNaming {
    const val MIME_TYPE = "video/mp4"
    /** prefix of the video sent by the follower (see ConnectionTransport.sendFile) */
    const val FILE_PREFIX = 'V'
    /** label of the first frames in the gallery, where a photo has "raw" or "edited" */
    const val LABEL = "video"
    private const val TIMESTAMP_FORMAT = "yyyy-MM-dd_HHmmss"
    private val FIRST_FRAME_REGEX = Regex("""^(\d{4}-\d{2}-\d{2}_\d{6})_(\d+)__$LABEL\.sbs\.jpg$""")

    fun timestamp(timeMs: Long): String = SimpleDateFormat(TIMESTAMP_FORMAT, Locale.US).format(timeMs)

    fun eyeVideoName(timestamp: String, frameId: Int, isLeft: Boolean): String =
        "${timestamp}_${if (isLeft) "L" else "R"}_${"%04d".format(Locale.US, frameId)}.mp4"

    fun firstFrameName(timestamp: String, frameId: Int): String =
        "${timestamp}_${"%04d".format(Locale.US, frameId)}__$LABEL.sbs.jpg"

    /** false for an edited copy ("_edited"): it is a photo like any other one */
    fun isFirstFrame(filename: String): Boolean = FIRST_FRAME_REGEX.matches(filename)

    /** names of the left and right videos of a first frame image, empty if [firstFrameName] is not one */
    fun eyeVideoNames(firstFrameName: String): List<String> {
        val (timestamp, frameId) = FIRST_FRAME_REGEX.matchEntire(firstFrameName)?.destructured ?: return emptyList()
        return listOf("${timestamp}_L_$frameId.mp4", "${timestamp}_R_$frameId.mp4")
    }
}
