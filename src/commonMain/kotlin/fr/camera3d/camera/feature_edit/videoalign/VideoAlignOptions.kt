package fr.camera3d.camera.feature_edit.videoalign

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class VideoAlignMode {
    /** the alignment of the first frames is applied to the whole video */
    FIRST_FRAME,
    /** each pair of frames gets its own alignment */
    EACH_FRAME,
}

/** Aspect ratio of each eye as it is seen, so before the half width squeeze. Reached with black bars, never by cropping. */
enum class VideoAlignAspect(val ratio: Double?) {
    CURRENT(null),
    RATIO_16_9(16.0 / 9),
    RATIO_4_3(4.0 / 3),
}

enum class VideoAlignHeight(val maxHeight: Int?) {
    MAX_1080(1080),
    CURRENT(null),
}

/** What the user chooses in the options panel (PortableVideoAlignOptionsPanel). Each app remembers them. */
data class VideoAlignOptions(
    val mode: VideoAlignMode = VideoAlignMode.FIRST_FRAME,
    val aspect: VideoAlignAspect = VideoAlignAspect.CURRENT,
    val height: VideoAlignHeight = VideoAlignHeight.CURRENT,
    /** each eye is squeezed to half its width (Half-SBS) */
    val halfWidth: Boolean = false,
)

/**
 * Where the aligned image of an eye goes in its half of the video, in pixels: the rest is black.
 * All the values are even: the borders are on whole chroma samples, as the encoders need.
 */
data class VideoEyeLayout(
    val eyeWidth: Int,
    val eyeHeight: Int,
    val imageX: Int,
    val imageY: Int,
    val imageWidth: Int,
    val imageHeight: Int,
) {
    companion object {
        // largest size of the H.264 encoders found everywhere (level 5.1)
        private const val MAX_EYE_WIDTH = 2048
        private const val MAX_HEIGHT = 2176

        /**
         * The image is never enlarged. With [VideoAlignHeight.CURRENT] it isn't reduced either (unless the encoders can't
         * take it), so bars at the top and bottom make the video higher than the image.
         * @param width, height : size of the aligned image of an eye
         */
        fun of(width: Int, height: Int, options: VideoAlignOptions): VideoEyeLayout {
            val squeeze = if (options.halfWidth) 0.5 else 1.0
            val ratio = options.aspect.ratio
            // size with the bars, at the scale of the image
            val fullWidth = if (ratio == null) width.toDouble() else max(width.toDouble(), height * ratio)
            val fullHeight = if (ratio == null) height.toDouble() else fullWidth / ratio
            val maxHeight = min(MAX_HEIGHT, options.height.maxHeight ?: MAX_HEIGHT)
            val scale = min(1.0, min(MAX_EYE_WIDTH / (fullWidth * squeeze), maxHeight / fullHeight))

            val eyeHeight = evenFloor(fullHeight * scale)
            val eyeWidth = if (ratio == null) evenFloor(fullWidth * scale * squeeze)
                else ((eyeHeight * ratio * squeeze / 2).roundToInt() * 2).coerceIn(2, MAX_EYE_WIDTH)
            val imageWidth = min(eyeWidth, evenFloor(width * scale * squeeze))
            val imageHeight = min(eyeHeight, evenFloor(height * scale))
            return VideoEyeLayout(
                eyeWidth, eyeHeight,
                imageX = (eyeWidth - imageWidth) / 4 * 2, imageY = (eyeHeight - imageHeight) / 4 * 2,
                imageWidth, imageHeight,
            )
        }

        /** the epsilon is for the rounding errors: 1079.9999 is 1080 */
        private fun evenFloor(value: Double) = ((value / 2 + 1e-6).toInt() * 2).coerceAtLeast(2)
    }
}
