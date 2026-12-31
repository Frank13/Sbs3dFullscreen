package fr.camera3d.camera.shared

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import fr.camera3d.camera.feature_camera.video.VideoNaming
import fr.camera3d.camera.feature_playlists.domain.isVideoFilename

/**
 * The "raw"/"edited" label of a photo or video in the gallery and in the fullscreen viewer, derived from its filename.
 * The marker is the text in the filename, to be used by the code; the display text is what the user sees.
 */
object RawEditedLabel {
    /** extension of the side-by-side videos made by the alignment of a stereo video */
    const val SBS_VIDEO_EXTENSION = ".sbs.mp4"
    private val DOUBLE_EXTENSIONS = listOf(".sbs.jpg", ".jps.jpg", SBS_VIDEO_EXTENSION)

    /**
     * Marker at the end of a filename without extension. "video" is the one of the first frames of a stereo video
     * (see VideoNaming): only after "<frameId>__", so that it isn't taken for a marker in any other filename.
     */
    private val MARKER_REGEX = Regex("_(raw|edited\\d*|stereo_issues\\d*|(?<=\\d__)${VideoNaming.LABEL})$")

    /** "raw", "edited", "editedN", "stereo_issues", "stereo_issuesN" or "video", "" if [filename] has none */
    fun marker(filename: String): String =
        MARKER_REGEX.find(withoutExtension(filename))?.groupValues?.get(1).orEmpty()

    /** [filename] without its extension nor its marker: "x__raw.sbs.jpg" gives "x_", "x_edited2.sbs.jpg" gives "x" */
    fun withoutMarker(filename: String): String = MARKER_REGEX.replace(withoutExtension(filename), "")

    /** Text shown for a [marker], or for any other text, which is returned as is. */
    fun displayText(marker: String): String = when {
        marker.startsWith("stereo_issues") -> "stereo issues spotting"
        marker == VideoNaming.LABEL -> "L/R videos" // one video per eye
        else -> marker
    }

    /** Text shown for [filename], "" if it has no marker. Of the videos, only the aligned ones have a label. */
    fun displayLabel(filename: String): String =
        if (isVideoFilename(filename) && !filename.endsWith(SBS_VIDEO_EXTENSION, ignoreCase = true)) ""
        else displayText(marker(filename))

    private fun withoutExtension(filename: String): String {
        val doubleExtension = DOUBLE_EXTENSIONS.firstOrNull { filename.endsWith(it, ignoreCase = true) }
        return if (doubleExtension != null) filename.dropLast(doubleExtension.length) else filename.substringBeforeLast('.')
    }
}
