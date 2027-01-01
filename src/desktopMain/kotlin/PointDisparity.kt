import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import fr.camera3d.camera.feature_edit.autoalign.AutoAlignOptions
import fr.camera3d.camera.shared.HomologousPoints
import fr.camera3d.camera.shared.SbsPixels
import org.opencv.core.Rect
import kotlin.math.abs
import kotlin.math.roundToInt

// Alt+click in ImageScreen: horizontal disparity of the point under the cursor.

/** Where ImageScreen's StereoImage draws the photo of each eye in its half of the window: same math, both ways. */
class EyePhotoLayout(
    private val boxWidth: Float,
    private val boxHeight: Float,
    eyeWidth: Int,
    eyeHeight: Int,
    scaleX: Float,
    /** Desc3d.stereoWindowZPercent / 100 */
    private val windowShift: Float,
    private val zoom: Float,
    private val pan: Offset,
) {
    private val scale = minOf(boxWidth * (1 - abs(windowShift)) / (eyeWidth * scaleX), boxHeight / eyeHeight)
    private val photoWidth = eyeWidth * scaleX * scale
    private val photoHeight = eyeHeight * scale

    private fun photoLeft(rightEye: Boolean) =
        (boxWidth - photoWidth) / 2 + boxWidth * (if (rightEye) windowShift else -windowShift) / 2 / zoom

    private val photoTop = (boxHeight - photoHeight) / 2

    /** The point of the photo drawn at [pos] (half-local px), null outside the photo. */
    fun toFraction(pos: Offset, rightEye: Boolean): PointFraction? {
        val x = ((pos.x - pan.x) / zoom - photoLeft(rightEye)) / photoWidth
        val y = ((pos.y - pan.y) / zoom - photoTop) / photoHeight
        return if (x in 0f..1f && y in 0f..1f) PointFraction(x, y) else null
    }

    /** Inverse of [toFraction]. */
    fun toPixel(point: PointFraction, rightEye: Boolean) = Offset(
        (photoLeft(rightEye) + point.x * photoWidth) * zoom + pan.x,
        (photoTop + point.y * photoHeight) * zoom + pan.y,
    )
}

/** Result of an Alt+click. Not a data class: the same point measured twice is a new result. */
sealed interface DisparityResult {
    class Found(val left: PointFraction, val right: PointFraction, val seen: SeenDisparity) : DisparityResult
    /** No reliable match in the right eye. */
    class NotFound : DisparityResult
}

/**
 * A disparity as seen on the screen. Percentages of the width of one eye's image, and of the width it has once widened to
 * 16:9. Positive = behind the screen.
 */
data class SeenDisparity(val percent: Double, val percent16x9: Double) {
    companion object {
        /**
         * @param imagePercent xR - xL in the image, in % of the width of one eye
         * @param halfWidth each eye is squeezed to half its width in the image, [eyeWidth] pixels wide
         * @param stereoWindowZPercent depth the photo is shown at (Desc3d.stereoWindowZPercent), added to the result
         */
        fun of(imagePercent: Double, eyeWidth: Int, eyeHeight: Int, halfWidth: Boolean, stereoWindowZPercent: Double): SeenDisparity {
            val realWidth = eyeWidth.toDouble() * (if (halfWidth) 2 else 1)
            val width16x9 = AutoAlignOptions(target16x9 = true).displayWidth(realWidth, eyeHeight.toDouble())
            // The stereo window is in % of the screen's width, taken as a 16:9 one (or as wide as a wider photo).
            val percent16x9 = imagePercent * realWidth / width16x9 + stereoWindowZPercent
            return SeenDisparity(percent16x9 * width16x9 / realWidth, percent16x9)
        }
    }
}

/** For the code shared with Android. */
internal fun ImageBitmap.sbsPixels() = SbsPixels(width, height) { pixels, x, y, width, height -> readPixels(pixels, x, y, width, height) }

object PointDisparity {
    /** Fraction of the eye's height. */
    private const val MaxVerticalShift = 0.02

    /**
     * Finds in the right eye the point [left] of the left eye of the side-by-side [bitmap].
     * @param halfWidth each eye is squeezed to half its width in the bitmap
     * @param stereoWindowZPercent depth the photo is shown at (Desc3d.stereoWindowZPercent), added to the result
     */
    fun measure(bitmap: ImageBitmap, left: PointFraction, halfWidth: Boolean, stereoWindowZPercent: Double = 0.0): DisparityResult {
        val eyeWidth = bitmap.width / 2
        val eyeHeight = bitmap.height
        if (eyeWidth < HomologousPoints.MinPatchPx || eyeHeight < HomologousPoints.MinPatchPx) return DisparityResult.NotFound()
        AutoAlign.ensureOpenCvLoaded()
        val x = (left.x * eyeWidth).toInt().coerceIn(0, eyeWidth - 1)
        val y = (left.y * eyeHeight).toInt().coerceIn(0, eyeHeight - 1)
        val patchWidth = maxOf(HomologousPoints.MinPatchPx, (eyeWidth * HomologousPoints.PatchSize).roundToInt())
        val patchHeight = if (halfWidth) patchWidth * 2 else patchWidth
        // Cut at the edges of the photo.
        val patch = HomologousPoints.regionAround(x, y, patchWidth / 2, patchHeight / 2, eyeWidth, eyeHeight)
        val reachY = maxOf(2, (eyeHeight * MaxVerticalShift).roundToInt())
        val photo = bitmap.sbsPixels()
        val region = { rightEye: Boolean, area: Rect -> photo.grayRegion(rightEye, area) }
        val match = HomologousPoints.match(eyeWidth, eyeHeight, fromRight = false, patch, reachY, region) ?: return DisparityResult.NotFound()
        // The same search from the match must come back to the clicked point, else it is hidden in one eye.
        // With the very area that matched: near an edge, a patch centered there would reach out of the left photo.
        val matched = Rect(
            (patch.x + match.dx.roundToInt()).coerceIn(0, eyeWidth - patch.width),
            (patch.y + match.dy.roundToInt()).coerceIn(0, eyeHeight - patch.height),
            patch.width, patch.height,
        )
        val back = HomologousPoints.match(eyeWidth, eyeHeight, fromRight = true, matched, reachY, region) ?: return DisparityResult.NotFound()
        if (abs(match.dx + back.dx) > maxOf(2.0, eyeWidth * HomologousPoints.PatchSize / 8)) return DisparityResult.NotFound()

        return DisparityResult.Found(
            left = left,
            right = PointFraction((left.x + match.dx / eyeWidth).toFloat(), left.y + match.dy.toFloat() / eyeHeight),
            seen = SeenDisparity.of(match.dx * 100 / eyeWidth, eyeWidth, eyeHeight, halfWidth, stereoWindowZPercent),
        )
    }
}
