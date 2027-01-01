import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import fr.camera3d.camera.feature_edit.autoalign.AutoAlignOptions
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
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
    /** Percentages of the width of one eye's image, and of the width it has once widened to 16:9. Positive = behind the screen. */
    class Found(val left: PointFraction, val right: PointFraction, val percent: Double, val percent16x9: Double) : DisparityResult
    /** No reliable match in the right eye. */
    class NotFound : DisparityResult
}

object PointDisparity {
    // In fractions of the eye's width, except the vertical tolerance (of its height).
    private const val PatchSize = 0.02
    private const val MaxDisparity = 0.10
    private const val MaxVerticalShift = 0.02
    private const val MinPatchPx = 15

    /** Gray levels (0..255): below, the patch is a flat area, e.g. a clear sky. */
    private const val MinContrast = 3.0
    private const val MinScore = 0.7
    /** Another place matching nearly as well: a repetitive pattern, or a horizontal line. */
    private const val MaxSecondScoreRatio = 0.98

    /**
     * Finds in the right eye the point [left] of the left eye of the side-by-side [bitmap].
     * @param halfWidth each eye is squeezed to half its width in the bitmap
     * @param stereoWindowZPercent depth the photo is shown at (Desc3d.stereoWindowZPercent), added to the result
     */
    fun measure(bitmap: ImageBitmap, left: PointFraction, halfWidth: Boolean, stereoWindowZPercent: Double = 0.0): DisparityResult {
        val eyeWidth = bitmap.width / 2
        val eyeHeight = bitmap.height
        if (eyeWidth < MinPatchPx || eyeHeight < MinPatchPx) return DisparityResult.NotFound()
        AutoAlign.ensureOpenCvLoaded()
        val x = (left.x * eyeWidth).toInt().coerceIn(0, eyeWidth - 1)
        val y = (left.y * eyeHeight).toInt().coerceIn(0, eyeHeight - 1)
        val patchWidth = maxOf(MinPatchPx, (eyeWidth * PatchSize).roundToInt())
        val patchHeight = if (halfWidth) patchWidth * 2 else patchWidth
        // Cut at the edges of the photo.
        val patch = regionAround(x, y, patchWidth / 2, patchHeight / 2, eyeWidth, eyeHeight)
        val match = match(bitmap, fromRight = false, patch) ?: return DisparityResult.NotFound()
        // The same search from the match must come back to the clicked point, else it is hidden in one eye.
        // With the very area that matched: near an edge, a patch centered there would reach out of the left photo.
        val matched = Rect(
            (patch.x + match.dx.roundToInt()).coerceIn(0, eyeWidth - patch.width),
            (patch.y + match.dy).coerceIn(0, eyeHeight - patch.height),
            patch.width, patch.height,
        )
        val back = match(bitmap, fromRight = true, matched) ?: return DisparityResult.NotFound()
        if (abs(match.dx + back.dx) > maxOf(2.0, eyeWidth * PatchSize / 8)) return DisparityResult.NotFound()

        val realWidth = eyeWidth.toDouble() * (if (halfWidth) 2 else 1)
        val width16x9 = AutoAlignOptions(target16x9 = true).displayWidth(realWidth, eyeHeight.toDouble())
        // The stereo window is in % of the screen's width, taken as a 16:9 one (or as wide as a wider photo).
        val percent16x9 = match.dx * 100 / eyeWidth * realWidth / width16x9 + stereoWindowZPercent
        return DisparityResult.Found(
            left = left,
            right = PointFraction((left.x + match.dx / eyeWidth).toFloat(), left.y + match.dy.toFloat() / eyeHeight),
            percent = percent16x9 * width16x9 / realWidth,
            percent16x9 = percent16x9,
        )
    }

    private class Match(val dx: Double, val dy: Int)

    /** Moves the [patch] of one eye over the other eye; null without a reliable match. */
    private fun match(bitmap: ImageBitmap, fromRight: Boolean, patch: Rect): Match? {
        val eyeWidth = bitmap.width / 2
        val eyeHeight = bitmap.height
        val reachX = (eyeWidth * MaxDisparity).roundToInt()
        val reachY = maxOf(2, (eyeHeight * MaxVerticalShift).roundToInt())
        val searchLeft = (patch.x - reachX).coerceAtLeast(0)
        val searchTop = (patch.y - reachY).coerceAtLeast(0)
        val search = Rect(
            searchLeft, searchTop,
            (patch.x + patch.width + reachX).coerceAtMost(eyeWidth) - searchLeft,
            (patch.y + patch.height + reachY).coerceAtMost(eyeHeight) - searchTop,
        )

        val mats = mutableListOf<Mat>()
        try {
            val patchMat = grayRegion(bitmap, fromRight, patch).also { mats += it }
            val mean = MatOfDouble().also { mats += it }
            val deviation = MatOfDouble().also { mats += it }
            Core.meanStdDev(patchMat, mean, deviation)
            if (deviation.toArray()[0] < MinContrast) return null

            val searchMat = grayRegion(bitmap, !fromRight, search).also { mats += it }
            val scores = Mat().also { mats += it }
            Imgproc.matchTemplate(searchMat, patchMat, scores, Imgproc.TM_CCOEFF_NORMED)
            val best = Core.minMaxLoc(scores)
            if (!best.maxVal.isFinite() || best.maxVal < MinScore) return null
            val column = best.maxLoc.x.toInt()
            val row = best.maxLoc.y.toInt()
            fun score(c: Int) = scores.get(row, c)[0]
            // Top of the parabola through the best score and its two neighbors.
            val subPixel = if (column == 0 || column == scores.cols() - 1) 0.0 else {
                val before = score(column - 1)
                val after = score(column + 1)
                val curve = before - 2 * best.maxVal + after
                if (curve < 0) ((before - after) / (2 * curve)).coerceIn(-0.5, 0.5) else 0.0
            }

            val near = patch.width / 2
            val nearLeft = (column - near).coerceAtLeast(0)
            val nearRight = (column + near + 1).coerceAtMost(scores.cols())
            val nearBest = scores.submat(0, scores.rows(), nearLeft, nearRight).also { mats += it }
            nearBest.setTo(Scalar(-1.0))
            if (Core.minMaxLoc(scores).maxVal > best.maxVal * MaxSecondScoreRatio) return null

            return Match(search.x + column + subPixel - patch.x, search.y + row - patch.y)
        } finally {
            mats.forEach { it.release() }
        }
    }

    private fun regionAround(x: Int, y: Int, reachX: Int, reachY: Int, width: Int, height: Int): Rect {
        val left = (x - reachX).coerceAtLeast(0)
        val top = (y - reachY).coerceAtLeast(0)
        return Rect(left, top, (x + reachX + 1).coerceAtMost(width) - left, (y + reachY + 1).coerceAtMost(height) - top)
    }

    /** Only copies [region] of one eye, not the whole photo. */
    private fun grayRegion(bitmap: ImageBitmap, rightEye: Boolean, region: Rect): Mat {
        val pixels = IntArray(region.width * region.height)
        bitmap.readPixels(pixels, region.x + (if (rightEye) bitmap.width / 2 else 0), region.y, region.width, region.height)
        val gray = ByteArray(pixels.size) { i ->
            val p = pixels[i]
            (((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000).toByte()
        }
        return Mat(region.height, region.width, CvType.CV_8UC1).also { it.put(0, 0, gray) }
    }
}
