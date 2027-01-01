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
import kotlin.random.Random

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

object PointDisparity {
    // In fractions of the eye's width, except the vertical tolerance (of its height).
    private const val PatchSize = 0.02
    private const val MaxDisparity = 0.20
    private const val MaxVerticalShift = 0.02
    private const val MinPatchPx = 15

    // See verticalShift.
    private const val MaxOverallVerticalShift = 0.03
    private const val GridColumns = 14
    private const val GridRows = 9
    private const val MinGridMatches = 10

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
        val reachY = maxOf(2, (eyeHeight * MaxVerticalShift).roundToInt())
        val region = { rightEye: Boolean, area: Rect -> grayRegion(bitmap, rightEye, area) }
        val match = match(eyeWidth, eyeHeight, fromRight = false, patch, reachY, region) ?: return DisparityResult.NotFound()
        // The same search from the match must come back to the clicked point, else it is hidden in one eye.
        // With the very area that matched: near an edge, a patch centered there would reach out of the left photo.
        val matched = Rect(
            (patch.x + match.dx.roundToInt()).coerceIn(0, eyeWidth - patch.width),
            (patch.y + match.dy.roundToInt()).coerceIn(0, eyeHeight - patch.height),
            patch.width, patch.height,
        )
        val back = match(eyeWidth, eyeHeight, fromRight = true, matched, reachY, region) ?: return DisparityResult.NotFound()
        if (abs(match.dx + back.dx) > maxOf(2.0, eyeWidth * PatchSize / 8)) return DisparityResult.NotFound()

        return DisparityResult.Found(
            left = left,
            right = PointFraction((left.x + match.dx / eyeWidth).toFloat(), left.y + match.dy.toFloat() / eyeHeight),
            seen = SeenDisparity.of(match.dx * 100 / eyeWidth, eyeWidth, eyeHeight, halfWidth, stereoWindowZPercent),
        )
    }

    private class Match(val dx: Double, val dy: Double)

    /**
     * How much lower the right eye's image is than the left one, at each of its points: yR - yL = [offset] + [perX] x + [perY] y
     * (px), x being in the right eye and y in the left one. [perX] is a rotation, [perY] a difference of size.
     */
    internal class VerticalShift(val offset: Double, val perX: Double, val perY: Double) {
        fun at(x: Double, y: Double) = offset + perX * x + perY * y
    }

    /**
     * Result of looking for a grid of points of the left eye in the right one.
     * @param found (xR, yL, yR - yL) in px of the points with a match, right or wrong
     * @param agreeing those of [found] whose vertical shifts are the ones of a same [VerticalShift]
     * @param absentCount how many points look like nothing in the right eye. Flat areas and repetitive patterns are in neither count.
     */
    internal class GridMatches(val found: List<DoubleArray>, val agreeing: List<DoubleArray>, val absentCount: Int)

    /** Measured on a grid of points: null if too few of them are found in both eyes, or if they disagree. */
    internal fun verticalShift(leftGray: Mat, rightGray: Mat): VerticalShift? {
        val matches = gridMatches(leftGray, rightGray, MaxOverallVerticalShift, tolerance = 1.0)
        val agreeing = matches.agreeing
        return if (agreeing.size >= MinGridMatches && agreeing.size * 2 >= matches.found.size) fit(agreeing) else null
    }

    /**
     * @param maxVerticalShift largest shift looked for, as a fraction of the height
     * @param tolerance how far (px) from the common vertical shift a point still agrees with it
     */
    internal fun gridMatches(leftGray: Mat, rightGray: Mat, maxVerticalShift: Double, tolerance: Double): GridMatches {
        val width = leftGray.cols()
        val height = leftGray.rows()
        val reach = maxOf(MinPatchPx, (width * PatchSize).roundToInt()) / 2
        val reachY = maxOf(2, (height * maxVerticalShift).roundToInt())
        val region = { rightEye: Boolean, area: Rect -> (if (rightEye) rightGray else leftGray).submat(area) }
        var absentCount = 0
        val points = (1..GridRows).flatMap { row ->
            (1..GridColumns).mapNotNull { column ->
                val x = width * column / (GridColumns + 1)
                val y = height * row / (GridRows + 1)
                match(width, height, fromRight = false, regionAround(x, y, reach, reach, width, height), reachY, region, onAbsent = { absentCount++ })
                    ?.let { doubleArrayOf(x + it.dx, y.toDouble(), it.dy) }
            }
        }
        if (points.size < 3) return GridMatches(points, emptyList(), absentCount)
        // Some matches are wrong: keep the shift most of them agree with, among those given by 3 points taken at random.
        val random = Random(1)
        var best = emptyList<DoubleArray>()
        repeat(300) {
            val shift = fit(List(3) { points[random.nextInt(points.size)] }) ?: return@repeat
            val agreeing = points.filter { abs(shift.at(it[0], it[1]) - it[2]) <= tolerance }
            if (agreeing.size > best.size) best = agreeing
        }
        return GridMatches(points, best, absentCount)
    }

    /** Least squares on (x, y, shift) points; null if they are on a line. */
    private fun fit(points: List<DoubleArray>): VerticalShift? {
        val meanX = points.sumOf { it[0] } / points.size
        val meanY = points.sumOf { it[1] } / points.size
        val meanShift = points.sumOf { it[2] } / points.size
        var xx = 0.0
        var xy = 0.0
        var yy = 0.0
        var xs = 0.0
        var ys = 0.0
        for ((x, y, shift) in points) {
            xx += (x - meanX) * (x - meanX)
            xy += (x - meanX) * (y - meanY)
            yy += (y - meanY) * (y - meanY)
            xs += (x - meanX) * (shift - meanShift)
            ys += (y - meanY) * (shift - meanShift)
        }
        val determinant = xx * yy - xy * xy
        if (determinant <= 1e-3 * xx * yy || determinant == 0.0) return null
        val perX = (xs * yy - ys * xy) / determinant
        val perY = (ys * xx - xs * xy) / determinant
        // No photo taken by hand is that badly turned or sized.
        if (abs(perX) > 0.1 || abs(perY) > 0.1) return null
        return VerticalShift(meanShift - perX * meanX - perY * meanY, perX, perY)
    }

    /**
     * Moves the [patch] of one eye over the other eye, up to [reachY] up and down; null without a reliable match.
     * [onAbsent] is called if that is because nothing there looks like the patch.
     */
    private fun match(
        eyeWidth: Int, eyeHeight: Int, fromRight: Boolean, patch: Rect, reachY: Int,
        region: (rightEye: Boolean, Rect) -> Mat, onAbsent: () -> Unit = {},
    ): Match? {
        val reachX = (eyeWidth * MaxDisparity).roundToInt()
        val searchLeft = (patch.x - reachX).coerceAtLeast(0)
        val searchTop = (patch.y - reachY).coerceAtLeast(0)
        val search = Rect(
            searchLeft, searchTop,
            (patch.x + patch.width + reachX).coerceAtMost(eyeWidth) - searchLeft,
            (patch.y + patch.height + reachY).coerceAtMost(eyeHeight) - searchTop,
        )

        val mats = mutableListOf<Mat>()
        try {
            val patchMat = region(fromRight, patch).also { mats += it }
            val mean = MatOfDouble().also { mats += it }
            val deviation = MatOfDouble().also { mats += it }
            Core.meanStdDev(patchMat, mean, deviation)
            if (deviation.toArray()[0] < MinContrast) return null

            val searchMat = region(!fromRight, search).also { mats += it }
            val scores = Mat().also { mats += it }
            Imgproc.matchTemplate(searchMat, patchMat, scores, Imgproc.TM_CCOEFF_NORMED)
            val best = Core.minMaxLoc(scores)
            if (!best.maxVal.isFinite()) return null
            if (best.maxVal < MinScore) {
                onAbsent()
                return null
            }
            val column = best.maxLoc.x.toInt()
            val row = best.maxLoc.y.toInt()
            // Top of the parabola through the best score and its two neighbors.
            fun subPixel(position: Int, count: Int, score: (Int) -> Double): Double {
                if (position == 0 || position == count - 1) return 0.0
                val before = score(position - 1)
                val after = score(position + 1)
                val curve = before - 2 * best.maxVal + after
                return if (curve < 0) ((before - after) / (2 * curve)).coerceIn(-0.5, 0.5) else 0.0
            }
            val subColumn = subPixel(column, scores.cols()) { scores.get(row, it)[0] }
            val subRow = subPixel(row, scores.rows()) { scores.get(it, column)[0] }

            val near = patch.width / 2
            val nearLeft = (column - near).coerceAtLeast(0)
            val nearRight = (column + near + 1).coerceAtMost(scores.cols())
            val nearBest = scores.submat(0, scores.rows(), nearLeft, nearRight).also { mats += it }
            nearBest.setTo(Scalar(-1.0))
            if (Core.minMaxLoc(scores).maxVal > best.maxVal * MaxSecondScoreRatio) return null

            return Match(search.x + column + subColumn - patch.x, search.y + row + subRow - patch.y)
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
    internal fun grayRegion(bitmap: ImageBitmap, rightEye: Boolean, region: Rect): Mat {
        val pixels = IntArray(region.width * region.height)
        bitmap.readPixels(pixels, region.x + (if (rightEye) bitmap.width / 2 else 0), region.y, region.width, region.height)
        val gray = ByteArray(pixels.size) { i ->
            val p = pixels[i]
            (((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000).toByte()
        }
        return Mat(region.height, region.width, CvType.CV_8UC1).also { it.put(0, 0, gray) }
    }
}
