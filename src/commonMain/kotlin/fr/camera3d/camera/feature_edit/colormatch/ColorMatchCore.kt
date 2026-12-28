package fr.camera3d.camera.feature_edit.colormatch

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.
// colorMatch.kt is only its Android Bitmap wrapper. No logging here: android.util.Log doesn't exist on the desktop.

import fr.camera3d.camera.feature_edit.autoalign.detectFeaturesFromColorMats
import fr.camera3d.camera.feature_edit.autoalign.findRightToLeftHomographyFromFeatures
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

// Statistics are measured on a downscaled copy of the views (enough for the color fit, and fast feature matching)
private const val STATS_MAX_WIDTH = 800
// The colors are measured where the 2 views show the same content (the right view warped on the left one):
// below this fraction of the view, the alignment is not trusted...
private const val MIN_OVERLAP_FRACTION = 0.3
// ... and the center of each view is measured instead (the side borders differ between the 2 views: parallax)
private const val STATS_MARGIN_X = 0.15
private const val STATS_MARGIN_Y = 0.10
// The border of the overlap is eroded by this size (pixels of the downscaled view): warping interpolation
private const val OVERLAP_ERODE_SIZE = 5.0
// Near-black pixels (alignment borders, removed background) are ignored by the statistics...
private const val STATS_BLACK_THRESHOLD = 10
// ... and pixels darker than this are kept unchanged, so that black borders stay black
private const val KEEP_BLACK_THRESHOLD = 4
// Too few measurable pixels: no correction
private const val MIN_STATS_PIXELS = 1000
// The color matrix is fitted again on this fraction of the pixel pairs that it fits best
// (residual parallax, moving objects, reflections)
private const val MATRIX_INLIER_FRACTION = 0.8
// Bounds of the per-channel gain of the fallback (center statistics) color transform
private const val MIN_CHANNEL_GAIN = 0.5
private const val MAX_CHANNEL_GAIN = 2.0
// Half width of the moving average smoothing the brightness curve (histogram gaps would make steps)
private const val CURVE_SMOOTHING = 3
// Below the level reached by this fraction of the pixels, the brightness curve is not measured
private const val CURVE_DARK_TAIL_FRACTION = 0.001
// Added to the levels in the brightness gain (curve(gray) + k) / (gray + k): avoids a division by 0
private const val GAIN_EPSILON = 0.5f

/** The view whose colors are kept: the other view is corrected to match it */
enum class ColorMatchReference { LEFT, RIGHT }

/**
 * Channel order of the 4-channel images: RGBA for an Android Bitmap (Utils.bitmapToMat),
 * BGRA for an image decoded by OpenCV (desktop).
 * The color transform works on the 3 color channels in their order: only the brightness (gray) weights
 * and the feature detection use it
 */
enum class ColorChannelOrder { RGBA, BGRA }

/**
 * Corrects the colors of one view of a side-by-side image so that they match the other view
 * (e.g. 2 phones rendering colors differently), in 2 steps:
 * 1. a color matrix (3x3 + offset), fitted by least squares on the pixel pairs showing the same content
 *    (the right view is aligned on the left one by a homography): corrects color casts and saturation
 *    without changing the colors independently per channel (no false colors in smooth areas such as the sky);
 * 2. a brightness curve shared by the 3 channels (histogram matching of the gray levels), applied as a gain
 *    that keeps the hue: corrects differences that depend on the level (shadows, highlights) that a matrix can't.
 * When the alignment fails, the matrix is replaced by a per-channel mean / deviation matching
 * measured on the center of the views.
 * @param sbs side-by-side 8-bit 4-channel image, not released. Each view is width / 2 wide (an odd last column is dropped)
 * @param reference view whose colors are kept
 * @param order channel order of [sbs], kept in the result
 * @return the corrected side-by-side image (a new Mat), or null when there are too few measurable pixels
 */
fun matchColorsSbsMat(sbs: Mat, reference: ColorMatchReference, order: ColorChannelOrder): Mat? {
    val halfW = sbs.cols() / 2
    val left = sbs.submat(Rect(0, 0, halfW, sbs.rows()))
    val right = sbs.submat(Rect(halfW, 0, halfW, sbs.rows()))
    try {
        val (leftSamples, rightSamples, paired) = overlapSamples(left, right, order)
            ?: centerSamples(left, right)
            ?: return null
        val (refSamples, srcSamples) = if (reference == ColorMatchReference.LEFT) Pair(leftSamples, rightSamples) else Pair(rightSamples, leftSamples)
        val matrix = if (paired) fitColorMatrix(srcSamples, refSamples) ?: diagonalColorMatrix(srcSamples, refSamples)
            else diagonalColorMatrix(srcSamples, refSamples)
        val weights = grayWeights(order)
        val curve = toneCurve(grayHistogram(applyColorMatrix(srcSamples, matrix), weights), grayHistogram(refSamples, weights))
        val gains = FloatArray(256) { (curve[it] + GAIN_EPSILON) / (it + GAIN_EPSILON) }
        val src = if (reference == ColorMatchReference.LEFT) right else left
        val corrected = applyCorrection(src, matrix, weights, gains)
        return try {
            val result = Mat()
            if (reference == ColorMatchReference.LEFT) Core.hconcat(listOf(left, corrected), result)
            else Core.hconcat(listOf(corrected, right), result)
            result
        } finally {
            corrected.release()
        }
    } finally {
        left.release()
        right.release()
    }
}

/** Measured pixels of a view: 3 color channels per pixel (alpha dropped), in the channel order of the image */
private class ColorSamples(val values: FloatArray) {
    val count get() = values.size / 3
}

/**
 * Pixels of the 2 views on their common content: the right view is warped on the left one (homography
 * of their matching features), both read on the warped area. The 2 samples are pixel pairs (same index, same content)
 * @return (left, right, paired = true), or null when the alignment fails or the common area is too small
 */
private fun overlapSamples(left: Mat, right: Mat, order: ColorChannelOrder): Triple<ColorSamples, ColorSamples, Boolean>? {
    val smallLeft = downscale(left)
    val smallRight = downscale(right)
    try {
        val rgbaLeft = toRgba(smallLeft, order)
        val rgbaRight = toRgba(smallRight, order)
        val (leftFeatures, rightFeatures) = try {
            detectFeaturesFromColorMats(rgbaLeft, rgbaRight)
        } finally {
            if (rgbaLeft !== smallLeft) rgbaLeft.release()
            if (rgbaRight !== smallRight) rgbaRight.release()
        }
        val homography = findRightToLeftHomographyFromFeatures(leftFeatures.first, leftFeatures.second,
            rightFeatures.first, rightFeatures.second) ?: return null
        val warpedRight = Mat()
        val overlap = Mat()
        val ones = Mat(smallRight.size(), CvType.CV_8UC1, Scalar(255.0))
        try {
            Imgproc.warpPerspective(smallRight, warpedRight, homography, smallLeft.size())
            Imgproc.warpPerspective(ones, overlap, homography, smallLeft.size(), Imgproc.INTER_NEAREST)
            val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(OVERLAP_ERODE_SIZE, OVERLAP_ERODE_SIZE))
            Imgproc.erode(overlap, overlap, kernel)
            kernel.release()
            if (Core.countNonZero(overlap) < MIN_OVERLAP_FRACTION * overlap.total()) return null
            // measured on the pixels that are not near-black in both views
            val overlapMask = ByteArray(overlap.total().toInt())
            overlap.get(0, 0, overlapMask)
            val leftPixels = pixels(smallLeft)
            val rightPixels = pixels(warpedRight)
            val selected = ArrayList<Int>()
            for (i in overlapMask.indices) {
                if (overlapMask[i].toInt() != 0 && !isNearBlack(leftPixels, i, STATS_BLACK_THRESHOLD) &&
                    !isNearBlack(rightPixels, i, STATS_BLACK_THRESHOLD)) selected.add(i)
            }
            if (selected.size < MIN_STATS_PIXELS) return null
            return Triple(samples(leftPixels, selected), samples(rightPixels, selected), true)
        } finally {
            homography.release()
            warpedRight.release()
            overlap.release()
            ones.release()
        }
    } finally {
        smallLeft.release()
        smallRight.release()
    }
}

/**
 * Pixels of the center of each view (fallback when the views can't be aligned): not paired
 * @return (left, right, paired = false), or null when there are too few measurable pixels
 */
private fun centerSamples(left: Mat, right: Mat): Triple<ColorSamples, ColorSamples, Boolean>? {
    val leftSamples = centerSample(left) ?: return null
    val rightSamples = centerSample(right) ?: return null
    return Triple(leftSamples, rightSamples, false)
}

private fun centerSample(view: Mat): ColorSamples? {
    val x0 = (view.cols() * STATS_MARGIN_X).toInt()
    val y0 = (view.rows() * STATS_MARGIN_Y).toInt()
    val roiW = view.cols() - 2 * x0
    val roiH = view.rows() - 2 * y0
    if (roiW <= 0 || roiH <= 0) return null
    val roi = view.submat(Rect(x0, y0, roiW, roiH))
    val small = downscale(roi)
    roi.release()
    val viewPixels = try { pixels(small) } finally { small.release() }
    val selected = ArrayList<Int>()
    for (i in 0 until viewPixels.size / 4) {
        if (!isNearBlack(viewPixels, i, STATS_BLACK_THRESHOLD)) selected.add(i)
    }
    if (selected.size < MIN_STATS_PIXELS) return null
    return samples(viewPixels, selected)
}

/** Copy of [view] at most [STATS_MAX_WIDTH] wide (a continuous Mat) */
private fun downscale(view: Mat): Mat {
    val small = Mat()
    val scale = min(1.0, STATS_MAX_WIDTH.toDouble() / view.cols())
    if (scale < 1.0) {
        Imgproc.resize(view, small, Size(), scale, scale, Imgproc.INTER_AREA)
    } else {
        view.copyTo(small)
    }
    return small
}

/** The 4-channel [view] in RGBA order, as the feature detection expects it (same Mat when already RGBA) */
private fun toRgba(view: Mat, order: ColorChannelOrder): Mat {
    if (order == ColorChannelOrder.RGBA) return view
    val rgba = Mat()
    Imgproc.cvtColor(view, rgba, Imgproc.COLOR_BGRA2RGBA)
    return rgba
}

/** The 4-channel bytes of the continuous [view] */
private fun pixels(view: Mat): ByteArray {
    val bytes = ByteArray((view.total() * 4).toInt())
    view.get(0, 0, bytes)
    return bytes
}

/** Whether the 3 color channels of pixel [i] of the 4-channel [bytes] are all <= [threshold] */
private fun isNearBlack(bytes: ByteArray, i: Int, threshold: Int): Boolean {
    val p = i * 4
    return (bytes[p].toInt() and 0xFF) <= threshold && (bytes[p + 1].toInt() and 0xFF) <= threshold &&
        (bytes[p + 2].toInt() and 0xFF) <= threshold
}

/** The 3 color channels of the [selected] pixels of the 4-channel [bytes] */
private fun samples(bytes: ByteArray, selected: List<Int>): ColorSamples {
    val values = FloatArray(selected.size * 3)
    for ((k, i) in selected.withIndex()) {
        for (c in 0 until 3) values[k * 3 + c] = (bytes[i * 4 + c].toInt() and 0xFF).toFloat()
    }
    return ColorSamples(values)
}

/**
 * Color transform: output channel c = m[c][0] * in0 + m[c][1] * in1 + m[c][2] * in2 + m[c][3]
 * (channels in the order of the image)
 */
private typealias ColorMatrix = Array<DoubleArray>

/**
 * Color matrix mapping the [src] pixels onto the [ref] pixels of the same index, by least squares,
 * fitted again on the [MATRIX_INLIER_FRACTION] pairs it fits best
 * @return null when the system is singular (e.g. uniform image)
 */
private fun fitColorMatrix(src: ColorSamples, ref: ColorSamples): ColorMatrix? {
    val all = BooleanArray(src.count) { true }
    val first = leastSquaresColorMatrix(src, ref, all) ?: return null
    val residuals = FloatArray(src.count) { k -> residual(first, src, ref, k) }
    val threshold = residuals.copyOf().also { it.sort() }[((src.count - 1) * MATRIX_INLIER_FRACTION).toInt()]
    val inliers = BooleanArray(src.count) { k -> residuals[k] <= threshold }
    return leastSquaresColorMatrix(src, ref, inliers) ?: first
}

/** Sum over the 3 channels of the absolute difference between the transformed source pixel [k] and the reference one */
private fun residual(m: ColorMatrix, src: ColorSamples, ref: ColorSamples, k: Int): Float {
    val s = src.values
    var sum = 0.0
    for (c in 0 until 3) {
        val v = m[c][0] * s[k * 3] + m[c][1] * s[k * 3 + 1] + m[c][2] * s[k * 3 + 2] + m[c][3]
        sum += abs(v - ref.values[k * 3 + c])
    }
    return sum.toFloat()
}

/** Least squares color matrix on the pairs of [used]: normal equations (4x4, one right-hand side per output channel) */
private fun leastSquaresColorMatrix(src: ColorSamples, ref: ColorSamples, used: BooleanArray): ColorMatrix? {
    val ata = Array(4) { DoubleArray(4) }
    val atb = Array(4) { DoubleArray(3) }
    val x = DoubleArray(4)
    x[3] = 1.0
    for (k in 0 until src.count) {
        if (!used[k]) continue
        for (i in 0 until 3) x[i] = src.values[k * 3 + i].toDouble()
        for (i in 0 until 4) {
            for (j in 0 until 4) ata[i][j] += x[i] * x[j]
            for (c in 0 until 3) atb[i][c] += x[i] * ref.values[k * 3 + c]
        }
    }
    val solution = solveLinearSystem(ata, atb) ?: return null
    // solution[i][c] = coefficient of input i for output channel c
    return Array(3) { c -> DoubleArray(4) { i -> solution[i][c] } }
}

/**
 * Solves a * x = b (a: n x n, b: n x m) by Gauss-Jordan elimination with partial pivoting
 * @return x (n x m), or null when a is singular
 */
private fun solveLinearSystem(a: Array<DoubleArray>, b: Array<DoubleArray>): Array<DoubleArray>? {
    val n = a.size
    val m = b[0].size
    val aa = Array(n) { a[it].copyOf() }
    val bb = Array(n) { b[it].copyOf() }
    val scale = aa.maxOf { row -> row.maxOf { abs(it) } }
    if (scale == 0.0) return null
    for (col in 0 until n) {
        val pivot = (col until n).maxBy { abs(aa[it][col]) }
        if (abs(aa[pivot][col]) < 1e-12 * scale) return null
        aa[col] = aa[pivot].also { aa[pivot] = aa[col] }
        bb[col] = bb[pivot].also { bb[pivot] = bb[col] }
        for (row in 0 until n) {
            if (row == col) continue
            val f = aa[row][col] / aa[col][col]
            if (f == 0.0) continue
            for (j in col until n) aa[row][j] -= f * aa[col][j]
            for (j in 0 until m) bb[row][j] -= f * bb[col][j]
        }
    }
    return Array(n) { i -> DoubleArray(m) { j -> bb[i][j] / aa[i][i] } }
}

/**
 * Per-channel color transform (fallback when the pixels are not paired): each channel of [src] gets
 * the mean and the standard deviation of the same channel of [ref] (gain bounded)
 */
private fun diagonalColorMatrix(src: ColorSamples, ref: ColorSamples): ColorMatrix = Array(3) { c ->
    val (srcMean, srcStd) = meanAndStd(src, c)
    val (refMean, refStd) = meanAndStd(ref, c)
    val gain = (if (srcStd > 0) refStd / srcStd else 1.0).coerceIn(MIN_CHANNEL_GAIN, MAX_CHANNEL_GAIN)
    DoubleArray(4) { i -> if (i == c) gain else if (i == 3) refMean - gain * srcMean else 0.0 }
}

private fun meanAndStd(samples: ColorSamples, c: Int): Pair<Double, Double> {
    var sum = 0.0
    var sum2 = 0.0
    for (k in 0 until samples.count) {
        val v = samples.values[k * 3 + c].toDouble()
        sum += v
        sum2 += v * v
    }
    val mean = sum / samples.count
    return Pair(mean, sqrt(max(0.0, sum2 / samples.count - mean * mean)))
}

/** The [samples] transformed by [m], clamped to 0..255 */
private fun applyColorMatrix(samples: ColorSamples, m: ColorMatrix): ColorSamples {
    val s = samples.values
    val out = FloatArray(s.size)
    for (k in 0 until samples.count) {
        for (c in 0 until 3) {
            out[k * 3 + c] = (m[c][0] * s[k * 3] + m[c][1] * s[k * 3 + 1] + m[c][2] * s[k * 3 + 2] + m[c][3])
                .coerceIn(0.0, 255.0).toFloat()
        }
    }
    return ColorSamples(out)
}

/** Weights of the 3 color channels (in the order of the image) in the gray level (Rec. 601 luma) */
private fun grayWeights(order: ColorChannelOrder): FloatArray =
    if (order == ColorChannelOrder.RGBA) floatArrayOf(0.299f, 0.587f, 0.114f) else floatArrayOf(0.114f, 0.587f, 0.299f)

private fun grayLevel(c0: Float, c1: Float, c2: Float, weights: FloatArray): Int =
    (weights[0] * c0 + weights[1] * c1 + weights[2] * c2).roundToInt().coerceIn(0, 255)

/** Histogram (256 bins) of the gray levels of the [samples] */
private fun grayHistogram(samples: ColorSamples, weights: FloatArray): DoubleArray {
    val hist = DoubleArray(256)
    val s = samples.values
    for (k in 0 until samples.count) hist[grayLevel(s[k * 3], s[k * 3 + 1], s[k * 3 + 2], weights)]++
    return hist
}

/**
 * Tone curve (256 levels) mapping the levels of the source histogram onto the reference one, by their
 * cumulative distributions: a source level is mapped to the reference level of the same rank.
 * The levels darker than the measured ones (they may exist outside of the common content) keep the gain of the
 * darkest measured level: their rank is 0, so they would all become black.
 * Smoothed (histogram gaps) and kept non-decreasing.
 */
internal fun toneCurve(srcHist: DoubleArray, refHist: DoubleArray): FloatArray {
    val srcCdf = cumulative(srcHist)
    val refCdf = cumulative(refHist)
    val curve = DoubleArray(256) { v ->
        // smallest reference level whose cumulative distribution reaches the source one
        var t = 0
        while (t < 255 && refCdf[t] < srcCdf[v]) t++
        val below = if (t > 0) refCdf[t - 1] else 0.0
        if (refCdf[t] <= below) t.toDouble()
        else (t - 1) + ((srcCdf[v] - below) / (refCdf[t] - below)).coerceIn(0.0, 1.0)
    }
    val darkest = srcCdf.indexOfFirst { it >= CURVE_DARK_TAIL_FRACTION }
    val darkGain = (curve[darkest] + GAIN_EPSILON) / (darkest + GAIN_EPSILON)
    for (v in 0 until darkest) curve[v] = max(0.0, darkGain * (v + GAIN_EPSILON) - GAIN_EPSILON)
    val result = FloatArray(256)
    var previous = 0.0
    for (v in 0 until 256) {
        val radius = minOf(CURVE_SMOOTHING, v, 255 - v) // symmetric: a straight curve is not modified at its ends
        val from = v - radius
        val to = v + radius
        var sum = 0.0
        for (i in from..to) sum += curve[i]
        val smoothed = max(previous, sum / (to - from + 1))
        previous = smoothed
        result[v] = smoothed.roundToInt().coerceIn(0, 255).toFloat()
    }
    return result
}

/** Cumulative distribution (0..1) of a histogram */
private fun cumulative(hist: DoubleArray): DoubleArray {
    val total = hist.sum()
    val cdf = DoubleArray(256)
    var sum = 0.0
    for (v in 0 until 256) {
        sum += hist[v]
        cdf[v] = if (total > 0) sum / total else (v + 1) / 256.0
    }
    return cdf
}

/**
 * Applies the color matrix then the brightness gain of the gray level of the result to the 4-channel [src]
 * (alpha unchanged), keeping the near-black pixels. Processed row by row (the full resolution view is large)
 * @return the corrected 4-channel view (a new Mat)
 */
private fun applyCorrection(src: Mat, m: ColorMatrix, weights: FloatArray, gains: FloatArray): Mat {
    val out = Mat(src.size(), src.type())
    val f = Array(3) { c -> FloatArray(4) { m[c][it].toFloat() } }
    val row = ByteArray(src.cols() * 4)
    val transformed = FloatArray(3)
    for (y in 0 until src.rows()) {
        src.get(y, 0, row)
        for (x in 0 until src.cols()) {
            val p = x * 4
            if (isNearBlack(row, x, KEEP_BLACK_THRESHOLD)) continue // black borders stay black
            val c0 = (row[p].toInt() and 0xFF).toFloat()
            val c1 = (row[p + 1].toInt() and 0xFF).toFloat()
            val c2 = (row[p + 2].toInt() and 0xFF).toFloat()
            for (c in 0 until 3) {
                transformed[c] = (f[c][0] * c0 + f[c][1] * c1 + f[c][2] * c2 + f[c][3]).coerceIn(0f, 255f)
            }
            val gain = gains[grayLevel(transformed[0], transformed[1], transformed[2], weights)]
            for (c in 0 until 3) row[p + c] = (transformed[c] * gain).roundToInt().coerceIn(0, 255).toByte()
        }
        out.put(y, 0, row)
    }
    return out
}
