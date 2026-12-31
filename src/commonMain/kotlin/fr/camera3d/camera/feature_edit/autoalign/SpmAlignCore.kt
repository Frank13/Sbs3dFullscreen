package fr.camera3d.camera.feature_edit.autoalign

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDMatch
import org.opencv.core.MatOfKeyPoint
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.features.BFMatcher
import org.opencv.features.SIFT
import org.opencv.imgproc.Imgproc
import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Stereo auto-alignment for PARALLEL left/right pairs, built on the ideas of StereoPhoto Maker's
 * auto-alignment:
 *  - only the VERTICAL disparity is minimised (horizontal disparity = depth, left untouched),
 *    with an L1 cost: sum |y'R - y'L| over the inlier matches;
 *  - one parameter at a time (vertical shift, rotation, size, vertical perspective, horizontal
 *    perspective), each by an exhaustive 1-D search over 201 candidates, each correction split
 *    between the two images; rounds and passes are repeated until the mean vertical error is stable;
 *  - outliers rejected at the end of each pass by a tightening vertical gate and by a gap test on
 *    the histogram of horizontal disparities;
 *  - near / infinity disparities taken from the sorted horizontal disparities with trimmed extremes
 *    (mean of 5, skipping the outermost one), then a horizontal shift places the stereo window.
 *
 * Differences with SPM: OpenCV SIFT + ratio test for the matches, a 1600 px working size
 * (SPM: 800 px), a finer search (0.01°/0.01 %) in the last pass of each loop, the focal length from
 * EXIF (SPM: hard-coded), and a safer dx-gap rejection: never on a side with 10 points or fewer,
 * and only of a tail of at most 5 % of the points (SPM also rejects a real foreground object
 * separated from the rest of the scene by an empty band of disparities).
 *
 * Coordinates of the solver are centered on the image center, y down.
 * Horizontal disparity dx = xR - xL: for parallel images, nearest point = smallest dx,
 * infinity = largest dx.
 */

// SPM works on images of this size: its pixel thresholds are scaled from it.
private const val SPM_REFERENCE_SIZE = 800.0
// Largest side of the image used for feature detection.
private const val WORK_SIZE = 1600.0
private const val SIFT_FEATURES = 4000
private const val LOWE_RATIO = 0.75f
private const val MAX_MATCHES = 1500
private const val MIN_POINTS = 12

// Search: k in [-SEARCH_HALF, SEARCH_HALF] steps of COARSE_STEP (degrees or percent), FINE_STEP in the last pass.
private const val SEARCH_HALF = 100
private const val COARSE_STEP = 0.1
private const val FINE_STEP = 0.01
private const val ROUNDS_PER_PASS = 5
private const val PASSES = 3
private const val MAX_LOOPS = 10

// Outlier rejection (in SPM pixels, i.e. for an 800 px image)
private const val VERTICAL_GATE = 25.0
private const val VERTICAL_GATE_DECREMENT = 10.0
private const val MIN_HISTOGRAM_BIN = 5.0
private const val HISTOGRAM_BINS = 100
private const val HISTOGRAM_MIN_SIDE_POINTS = 10
private const val HISTOGRAM_GAP_COUNT = 3
// Largest fraction of a side's points that the gap test may reject (not in SPM).
private const val HISTOGRAM_MAX_TAIL_FRACTION = 0.05

// Near / infinity: trimmed extremes when there are more than this number of points.
private const val TRIM_MIN_POINTS = 50
private const val TRIM_COUNT = 5

/**
 * Stop rule of the solver for the global disparity measures (after a join or a crop): they only need the
 * near / far disparities to 0.1 % of the width, not a precise alignment. The image alignment keeps [SpmLoopStop.DEFAULT].
 * On 14 real photos (SpmSolverBenchmarkInstrumentedTest), the default rule needs 2 to 10 loops; with at most 3,
 * 12 photos keep the same disparity at 0.1 % and 2 change by 0.1 and 0.3 %, for a solver at most 1 s instead of 2 s.
 * 2 loops would be enough on these photos: the third one is a margin for the scenes that settle slowly.
 */
private val DISPARITY_MEASURE_STOP = SpmLoopStop(maxLoops = 3)

/** Near and infinity horizontal disparities (dx = xR - xL) of [count] matched points. */
data class NearFarDisparity(val near: Double, val far: Double, val count: Int)

/**
 * Near and infinity disparities from horizontal disparities dx = xR - xL of a parallel pair.
 * With more than 50 points: near = mean of the 5 smallest dx skipping the smallest one,
 * infinity = mean of the 5 largest dx skipping the largest one (protects against one bad match).
 * Otherwise the raw min / max.
 */
fun computeNearFarDisparity(dx: List<Double>): NearFarDisparity? {
    if (dx.isEmpty()) return null
    val s = dx.sorted()
    val n = s.size
    return if (n > TRIM_MIN_POINTS) {
        NearFarDisparity(
            near = (1..TRIM_COUNT).sumOf { s[it] } / TRIM_COUNT,
            far = (n - 1 - TRIM_COUNT until n - 1).sumOf { s[it] } / TRIM_COUNT,
            count = n,
        )
    } else {
        NearFarDisparity(s.first(), s.last(), n)
    }
}

/** A match: left (xL, yL) and right (xR, yR) positions, centered coordinates. */
class SpmPoint(val xL: Double, val yL: Double, val xR: Double, val yR: Double)

/**
 * Result of [solveSpmAlignment]. [hLeft] / [hRight] map the centered coordinates of each image to the
 * aligned centered coordinates. Angles in degrees, [sizePercent] = relative size correction,
 * lengths in pixels of the solver's coordinates. [nearFar] is measured after alignment.
 */
class SpmSolution(
    val hLeft: DoubleArray,
    val hRight: DoubleArray,
    val inliers: BooleanArray,
    val rotationDeg: Double,
    val sizePercent: Double,
    val perspectiveVDeg: Double,
    val perspectiveHDeg: Double,
    val verticalShift: Double,
    val meanVerticalError: Double,
    val nearFar: NearFarDisparity,
    /** number of loops run before the mean vertical error was stable (at most MAX_LOOPS), for profiling */
    val loops: Int = 0,
)

/**
 * When [solveSpmAlignment] stops looping: after [maxLoops] loops at most, or when the mean vertical error
 * changes by less than [minErrorChange] pixels (of the solver) from one loop to the next. A null
 * [minErrorChange] keeps the original test: same error rounded to 0.0001 px.
 */
data class SpmLoopStop(val maxLoops: Int = MAX_LOOPS, val minErrorChange: Double? = null) {
    companion object {
        /** the original rule, used to align the images */
        val DEFAULT = SpmLoopStop()
    }
}

/**
 * Kind of the correction tried by a 1-D search: the cost of a candidate only needs the y' of its matrices,
 * which is computed by a formula specialized for each kind (see [solveSpmAlignment]).
 */
private enum class SpmStepKind { ROTATION, SCALE, PERSPECTIVE_V, PERSPECTIVE_H }

private fun identity3x3() = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)

private fun translation3x3(tx: Double, ty: Double) = doubleArrayOf(1.0, 0.0, tx, 0.0, 1.0, ty, 0.0, 0.0, 1.0)

private fun rotation3x3(deg: Double): DoubleArray {
    val a = Math.toRadians(deg); val c = cos(a); val s = sin(a)
    return doubleArrayOf(c, -s, 0.0, s, c, 0.0, 0.0, 0.0, 1.0)
}

private fun scale3x3(s: Double) = doubleArrayOf(s, 0.0, 0.0, 0.0, s, 0.0, 0.0, 0.0, 1.0)

/** Tilt (rotation around the horizontal axis) keeping the center fixed: y' = f·y·cos a / (f + y·sin a). */
private fun perspectiveV3x3(deg: Double, f: Double): DoubleArray {
    val a = Math.toRadians(deg); val c = cos(a); val s = sin(a)
    return doubleArrayOf(1.0, 0.0, 0.0, 0.0, c, 0.0, 0.0, s / f, 1.0)
}

/** Yaw (rotation around the vertical axis) keeping the center fixed: x' = f·x·cos a / (f + x·sin a). */
private fun perspectiveH3x3(deg: Double, f: Double): DoubleArray {
    val a = Math.toRadians(deg); val c = cos(a); val s = sin(a)
    return doubleArrayOf(c, 0.0, 0.0, 0.0, 1.0, 0.0, s / f, 0.0, 1.0)
}

/**
 * SPM-like vertical alignment of matched [points] (centered coordinates) of a [width] x [height]
 * parallel pair whose focal length is [focalPx] pixels.
 * @param stop : when to stop looping, see [SpmLoopStop]
 * @return the solution, or null if there are not enough matches
 */
fun solveSpmAlignment(points: List<SpmPoint>, width: Int, height: Int, focalPx: Double, stop: SpmLoopStop = SpmLoopStop.DEFAULT): SpmSolution? {
    val n = points.size
    if (n < MIN_POINTS) return null
    val spmPixel = max(width, height) / SPM_REFERENCE_SIZE

    var hL = identity3x3()
    var hR = identity3x3()
    // aligned positions: xL, yL, xR, yR
    val cxL = DoubleArray(n); val cyL = DoubleArray(n); val cxR = DoubleArray(n); val cyR = DoubleArray(n)
    val rejected = BooleanArray(n)

    fun refresh() {
        for (i in 0 until n) {
            val p = points[i]
            val (lx, ly, lw) = apply3x3(hL, p.xL, p.yL)
            val (rx, ry, rw) = apply3x3(hR, p.xR, p.yR)
            cxL[i] = lx / lw; cyL[i] = ly / lw; cxR[i] = rx / rw; cyR[i] = ry / rw
        }
    }

    fun meanVerticalDisparity(): Double {
        var sum = 0.0; var count = 0
        for (i in 0 until n) if (!rejected[i]) { sum += cyR[i] - cyL[i]; count++ }
        return if (count > 0) sum / count else 0.0
    }

    fun meanAbsVerticalError(): Double {
        var sum = 0.0; var count = 0
        for (i in 0 until n) if (!rejected[i]) { sum += abs(cyR[i] - cyL[i]); count++ }
        return if (count > 0) sum / count else 0.0
    }

    // aligned positions of the points not rejected, packed, for the searches
    val axL = DoubleArray(n); val ayL = DoubleArray(n); val axR = DoubleArray(n); val ayR = DoubleArray(n)

    // sum |y'R - y'L| over the [m] packed points, y' = (h3·x + h4·y + h5) / (h6·x + h7·y + h8) of the step
    // matrices [sL] / [sR]. Each kind drops the terms its matrices have at 0 (and the division by 1), which
    // gives exactly the same doubles: adding ±0 or dividing by 1 is exact, only the sign of a zero may change,
    // and abs() removes it. The points are summed in the same order, so the costs are bit-identical too.
    fun stepCost(kind: SpmStepKind, sL: DoubleArray, sR: DoubleArray, m: Int): Double {
        var cost = 0.0
        when (kind) {
            SpmStepKind.ROTATION -> { // y' = s·x + c·y
                val aL = sL[3]; val bL = sL[4]; val aR = sR[3]; val bR = sR[4]
                for (j in 0 until m) cost += abs((aR * axR[j] + bR * ayR[j]) - (aL * axL[j] + bL * ayL[j]))
            }
            SpmStepKind.SCALE -> { // y' = s·y
                val bL = sL[4]; val bR = sR[4]
                for (j in 0 until m) cost += abs(bR * ayR[j] - bL * ayL[j])
            }
            SpmStepKind.PERSPECTIVE_V -> { // y' = c·y / ((s/f)·y + 1)
                val bL = sL[4]; val pL = sL[7]; val bR = sR[4]; val pR = sR[7]
                for (j in 0 until m) cost += abs(bR * ayR[j] / (pR * ayR[j] + 1.0) - bL * ayL[j] / (pL * ayL[j] + 1.0))
            }
            SpmStepKind.PERSPECTIVE_H -> { // y' = y / ((s/f)·x + 1)
                val pL = sL[6]; val pR = sR[6]
                for (j in 0 until m) cost += abs(ayR[j] / (pR * axR[j] + 1.0) - ayL[j] / (pL * axL[j] + 1.0))
            }
        }
        return cost
    }

    // Exhaustive search of k in [-SEARCH_HALF, SEARCH_HALF] minimising sum |y'R - y'L|; applies the best step.
    // The candidates are evaluated in parallel, then the best one is picked in order (the first of equal costs,
    // as a sequential search would).
    fun searchAndApply(kind: SpmStepKind, steps: (Int) -> Pair<DoubleArray, DoubleArray>): Int {
        var m = 0
        for (i in 0 until n) if (!rejected[i]) { axL[m] = cxL[i]; ayL[m] = cyL[i]; axR[m] = cxR[i]; ayR[m] = cyR[i]; m++ }
        val candidates = Array(2 * SEARCH_HALF + 1) { steps(it - SEARCH_HALF) }
        val costs = DoubleArray(candidates.size)
        IntStream.range(0, candidates.size).parallel().forEach { costs[it] = stepCost(kind, candidates[it].first, candidates[it].second, m) }
        var bestK = 0
        var bestCost = Double.MAX_VALUE
        for (i in costs.indices) {
            if (costs[i] < bestCost) { bestCost = costs[i]; bestK = i - SEARCH_HALF }
        }
        if (bestK != 0) {
            val (sL, sR) = candidates[bestK + SEARCH_HALF]
            hL = multiply3x3(sL, hL)
            hR = multiply3x3(sR, hR)
            refresh()
        }
        return bestK
    }

    // End of pass p: vertical gate (VERTICAL_GATE - 10·p SPM pixels) then gap test on the dx histogram.
    fun rejectOutliers(pass: Int) {
        val gate = (VERTICAL_GATE - VERTICAL_GATE_DECREMENT * pass) * spmPixel
        val newRejected = BooleanArray(n) { abs(cyR[it] - cyL[it]) > gate }
        val binWidth = max(MIN_HISTOGRAM_BIN * spmPixel, width / HISTOGRAM_BINS.toDouble())
        for (positive in listOf(true, false)) {
            val side = (0 until n).filter { !newRejected[it] && ((cxR[it] - cxL[it] >= 0) == positive) }
            if (side.size <= HISTOGRAM_MIN_SIDE_POINTS) continue
            val bins = IntArray(HISTOGRAM_BINS)
            val binOf = side.associateWith { (abs(cxR[it] - cxL[it]) / binWidth).toInt() }
            binOf.values.forEach { if (it < HISTOGRAM_BINS) bins[it]++ }
            // tail = points in bins >= b (bins beyond the histogram included)
            var tail = side.size
            var cutoff = HISTOGRAM_BINS - 1
            for (b in 0 until HISTOGRAM_BINS) {
                // SPM cuts at the first sparse bin past the median; here only if the tail is small too,
                // so that a real, separate foreground object is not taken for false matches
                if (bins[b] < HISTOGRAM_GAP_COUNT && tail - bins[b] < side.size / 2 &&
                    tail <= side.size * HISTOGRAM_MAX_TAIL_FRACTION) { cutoff = b - 1; break }
                tail -= bins[b]
            }
            binOf.forEach { (i, b) -> if (b > cutoff) newRejected[i] = true }
        }
        if (newRejected.count { !it } >= MIN_POINTS) newRejected.copyInto(rejected)
    }

    var rotation = 0.0; var size = 0.0; var perspectiveV = 0.0; var perspectiveH = 0.0; var verticalShift = 0.0
    refresh()
    var previousError = Long.MIN_VALUE // original rule
    var previousMeanError = Double.NaN // minErrorChange rule
    var loops = 0
    for (loop in 0 until stop.maxLoops) {
        loops++
        for (pass in 0 until PASSES) {
            val step = if (pass == PASSES - 1) FINE_STEP else COARSE_STEP
            repeat(ROUNDS_PER_PASS) {
                // 1. vertical shift (right image)
                val d = meanVerticalDisparity()
                hR = multiply3x3(translation3x3(0.0, -d), hR)
                verticalShift -= d
                refresh()
                // 2. rotation, split ±half
                rotation += step * searchAndApply(SpmStepKind.ROTATION) { k ->
                    Pair(rotation3x3(k * step / 2), rotation3x3(-k * step / 2))
                }
                // 3. size, split ±half
                size += step * searchAndApply(SpmStepKind.SCALE) { k ->
                    Pair(scale3x3(1 + k * step / 200), scale3x3(1 - k * step / 200))
                }
                // 4. vertical perspective, opposite on each image
                perspectiveV += step * searchAndApply(SpmStepKind.PERSPECTIVE_V) { k ->
                    Pair(perspectiveV3x3(k * step, focalPx), perspectiveV3x3(-k * step, focalPx))
                }
                // 5. horizontal perspective, opposite on each image
                perspectiveH += step * searchAndApply(SpmStepKind.PERSPECTIVE_H) { k ->
                    Pair(perspectiveH3x3(k * step, focalPx), perspectiveH3x3(-k * step, focalPx))
                }
            }
            rejectOutliers(pass)
        }
        // no logging here: the solver is pure Kotlin, shared with the desktop app and unit-tested on the JVM
        if (stop.minErrorChange == null) {
            val error = (meanAbsVerticalError() * 1e4).roundToLong()
            if (error == previousError) break
            previousError = error
        } else {
            val error = meanAbsVerticalError()
            if (abs(error - previousMeanError) < stop.minErrorChange) break // false for the first loop (NaN)
            previousMeanError = error
        }
    }

    val dx = (0 until n).filter { !rejected[it] }.map { cxR[it] - cxL[it] }
    val nearFar = computeNearFarDisparity(dx) ?: return null
    return SpmSolution(
        hLeft = hL, hRight = hR, inliers = BooleanArray(n) { !rejected[it] },
        rotationDeg = rotation, sizePercent = size, perspectiveVDeg = perspectiveV, perspectiveHDeg = perspectiveH,
        verticalShift = verticalShift, meanVerticalError = meanAbsVerticalError(), nearFar = nearFar, loops = loops,
    )
}

/**
 * Values of an SPM-like alignment, lengths in pixels of the original image.
 * [measuredNear] / [measuredInfinity]: disparities after alignment, before the window shift;
 * [near] / [infinity]: disparities in the output images (after [windowShift]).
 */
data class SpmAlignResult(
    val rotationDeg: Double,
    val sizePercent: Double,
    val perspectiveVDeg: Double,
    val perspectiveHDeg: Double,
    val verticalShift: Double,
    val meanVerticalError: Double,
    val measuredNear: Double,
    val measuredInfinity: Double,
    val windowShift: Double,
    val near: Double,
    val infinity: Double,
    val imageWidth: Int,
    val inliers: Int,
)

/**
 * Input of [solveSpmAlignment] for a pair: the matches in centered working coordinates, the working size,
 * the focal length in working pixels and [scale] (full image pixel -> working pixel factor).
 */
internal class SpmWorkPoints(val points: List<SpmPoint>, val width: Int, val height: Int, val focalPx: Double, val scale: Double)

/** Matches the images (see [detectSpmMatches]) and returns the input of the solver. */
internal fun prepareSpmPoints(leftMat: Mat, rightMat: Mat, focal35mm: Float): SpmWorkPoints {
    val w = leftMat.cols()
    val h = leftMat.rows()
    val k = min(1.0, WORK_SIZE / max(w, h))
    val workW = w * k
    val workH = h * k
    val points = detectSpmMatches(leftMat, rightMat, k)
        .map { (l, r) -> SpmPoint(l.first - workW / 2, l.second - workH / 2, r.first - workW / 2, r.second - workH / 2) }
    val focalPx = focal35mm * sqrt(workW * workW + workH * workH) / FULL_FRAME_DIAGONAL_MM
    return SpmWorkPoints(points, workW.toInt(), workH.toInt(), focalPx, k)
}

/** Matches the images and solves their alignment. Returns the solution and its scale (full image pixel -> working pixel factor). */
private fun solveSpmMats(leftMat: Mat, rightMat: Mat, focal35mm: Float, stop: SpmLoopStop = SpmLoopStop.DEFAULT): Pair<SpmSolution, Double>? {
    val work = prepareSpmPoints(leftMat, rightMat, focal35mm)
    val solution = solveSpmAlignment(work.points, work.width, work.height, work.focalPx, stop)
    return solution?.let { Pair(it, work.scale) }
}

/**
 * Near / infinity disparities of a pair, in pixels of the images, as [autoAlignSpmMats] measures them (after
 * correcting any residual misalignment) but without computing the aligned images. Null if not enough matches were found.
 * Uses the faster [DISPARITY_MEASURE_STOP] rule.
 */
fun measureNearFarMats(leftMat: Mat, rightMat: Mat, focal35mm: Float = DEFAULT_FOCAL_35MM): NearFarDisparity? =
    solveSpmMats(leftMat, rightMat, focal35mm, DISPARITY_MEASURE_STOP)?.let { (solution, k) ->
        NearFarDisparity(solution.nearFar.near / k, solution.nearFar.far / k, solution.nearFar.count)
    }

/**
 * Aligns a PARALLEL left/right pair the SPM way, places the stereo window according to [options],
 * and crops both images to their common valid area.
 * Mat-in/Mat-out core of autoAlignSpm: platform-specific Bitmap/BufferedImage <-> Mat conversion and
 * OpenCV native loading stay in each platform's own wrapper.
 * @param leftMat 4-channel image (RGBA on Android, BGRA on desktop), not modified
 * @param focal35mm 35mm-equivalent focal length of the photo (EXIF), for the perspective corrections
 * @return Pair(Pair(alignedLeft, alignedRight), result) or null if not enough matches were found.
 * The returned Mats are new: the caller releases them.
 * @param sourceWindowPercent see [windowShiftFor]
 */
fun autoAlignSpmMats(leftMat: Mat, rightMat: Mat, options: AutoAlignOptions, focal35mm: Float = DEFAULT_FOCAL_35MM,
                     sourceWindowPercent: Double = 0.0): Pair<Pair<Mat, Mat>, SpmAlignResult>? {
    val w = leftMat.cols()
    val h = leftMat.rows()
    val (solution, k) = solveSpmMats(leftMat, rightMat, focal35mm) ?: return null
    val workW = w * k

    // Stereo window: shifting the right image by -shift makes disparity `shift` the zero parallax plane
    val shift = windowShiftFor(solution.nearFar, workW, h * k, options, sourceWindowPercent)
    val hRight = multiply3x3(translation3x3(-shift, 0.0), solution.hRight)

    // centered working coordinates <-> full image pixels
    val toWork = doubleArrayOf(k, 0.0, -k * w / 2, 0.0, k, -k * h / 2, 0.0, 0.0, 1.0)
    val fromWork = doubleArrayOf(1 / k, 0.0, w / 2.0, 0.0, 1 / k, h / 2.0, 0.0, 0.0, 1.0)
    val pixelL = multiply3x3(fromWork, multiply3x3(solution.hLeft, toWork))
    val pixelR = multiply3x3(fromWork, multiply3x3(hRight, toWork))

    val matL = Mat(3, 3, CvType.CV_64F).apply { put(0, 0, *pixelL) }
    val matR = Mat(3, 3, CvType.CV_64F).apply { put(0, 0, *pixelR) }
    val alignedL = warpMat(leftMat, matL, w, h)
    val alignedR = warpMat(rightMat, matR, w, h)
    val crop = intersect(computeValidCropRect(matL, w.toDouble(), h.toDouble()), computeValidCropRect(matR, w.toDouble(), h.toDouble()))
    matL.release(); matR.release()

    // no crop rect: full size
    val (outL, outR) = if (crop != null) {
        Pair(Mat(alignedL, crop).clone(), Mat(alignedR, crop).clone()).also { alignedL.release(); alignedR.release() }
    } else {
        Pair(alignedL, alignedR)
    }

    val result = SpmAlignResult(
        rotationDeg = solution.rotationDeg,
        sizePercent = solution.sizePercent,
        perspectiveVDeg = solution.perspectiveVDeg,
        perspectiveHDeg = solution.perspectiveHDeg,
        verticalShift = solution.verticalShift / k,
        meanVerticalError = solution.meanVerticalError / k,
        measuredNear = solution.nearFar.near / k,
        measuredInfinity = solution.nearFar.far / k,
        windowShift = shift / k,
        near = (solution.nearFar.near - shift) / k,
        infinity = (solution.nearFar.far - shift) / k,
        imageWidth = outL.cols(),
        inliers = solution.nearFar.count,
    )
    return Pair(Pair(outL, outR), result)
}

/**
 * Near / infinity disparities of a pair aligned by homography [h] (right -> left, 3x3 row-major),
 * from the inlier matches (left point, right point) in pixels.
 */
fun nearFarAfterHomography(h: DoubleArray, inlierPairs: List<Pair<Pair<Double, Double>, Pair<Double, Double>>>): NearFarDisparity? =
    nearFarAfterTransforms(identity3x3(), h, inlierPairs)

/**
 * Near / infinity disparities of a pair whose left / right images were transformed by [hLeft] / [hRight]
 * (3x3 row-major, each mapping that image's original pixels to the aligned output pixels, crop included),
 * from the inlier matches (left point, right point) in original pixels. Works for any alignment
 * (homography, zoom + rotation + crop, ...): only the horizontal output positions are compared.
 */
fun nearFarAfterTransforms(hLeft: DoubleArray, hRight: DoubleArray,
                           inlierPairs: List<Pair<Pair<Double, Double>, Pair<Double, Double>>>): NearFarDisparity? =
    computeNearFarDisparity(inlierPairs.map { (l, r) ->
        val (xr, _, wr) = apply3x3(hRight, r.first, r.second)
        val (xl, _, wl) = apply3x3(hLeft, l.first, l.second)
        xr / wr - xl / wl
    })

/**
 * Horizontal shift (pixels) that places the stereo window of an aligned pair of [width] x [height] pixels with
 * near / infinity disparities [nearFar], per [AutoAlignOptions.eyeDisparity]: infinity at the chosen
 * percentage of [AutoAlignOptions.displayWidth], the nearest point at zero disparity, or no shift. Every disparity dx becomes
 * dx - shift, once [computeWindowCrop] is applied for the zoom + rotation and homography alignments,
 * or by [autoAlignSpmMats] which translates the right image.
 *
 * The viewers add [AutoAlignOptions.windowPercent] (saved in Desc3d.stereoWindowZPercent) to every disparity. It is
 * subtracted here, so that the chosen disparity is the one seen: infinity at 3.5 % with a window at -1 % is at 4.5 % in the
 * images. The nearest point is on the window wherever it is: zero disparity in the images.
 * @param sourceWindowPercent Desc3d.stereoWindowZPercent of the photo before the alignment: "no shift" keeps the depth it was seen at
 */
fun windowShiftFor(nearFar: NearFarDisparity, width: Double, height: Double, options: AutoAlignOptions, sourceWindowPercent: Double = 0.0): Double {
    // The viewers place the window in % of the screen width: same reference as the infinity.
    val displayWidth = options.displayWidth(width, height)
    return when (options.eyeDisparity) {
        EyeDisparityMode.INFINITY -> nearFar.far - displayWidth * (options.infinityPercent - options.windowPercent) / 100
        EyeDisparityMode.NEAR_AT_WINDOW -> nearFar.near
        EyeDisparityMode.UNCHANGED -> displayWidth * (options.windowPercent - sourceWindowPercent) / 100
    }
}

/**
 * Columns kept in each eye to apply a window shift: [leftX] / [rightX] = first column kept in the
 * left / right image, [width] = kept width (same for both), [shift] = the applied shift in pixels.
 */
class WindowCrop(val leftX: Int, val rightX: Int, val width: Int, val shift: Int) {
    /** [nearFar] after this crop. */
    fun shifted(nearFar: NearFarDisparity): NearFarDisparity = nearFar.copy(near = nearFar.near - shift, far = nearFar.far - shift)
}

/**
 * Applies a window shift of [shiftPixels] to an aligned pair [width] pixels wide by cropping, instead
 * of translating the right image: no black border appears. The right image loses its first s columns
 * (s > 0) or the left image its first -s columns (s < 0), both keep the same width, so every
 * disparity dx = xR - xL becomes dx - s.
 * @return null when there is nothing to do (s = 0) or when the shift would remove half the width or
 * more (a bad measurement, not a real scene)
 */
fun computeWindowCrop(shiftPixels: Double, width: Int): WindowCrop? {
    val s = shiftPixels.roundToLong().toInt()
    if (s == 0 || abs(s) >= width / 2) return null
    return WindowCrop(leftX = if (s < 0) -s else 0, rightX = if (s > 0) s else 0, width = width - abs(s), shift = s)
}

/** A disparity of [pixels] in % of [width] (see [AutoAlignOptions.displayWidth]), as a "1.2%" text (current locale), for the infinity disparity toast. */
fun disparityPercentText(pixels: Double, width: Double): String =
    String.format(java.util.Locale.getDefault(), "%.1f%%", pixels * 100.0 / width)

/** SIFT matches (ratio test, one match per right keypoint) between the images, in working pixels (x [scale]). */
private fun detectSpmMatches(leftMat: Mat, rightMat: Mat, scale: Double): List<Pair<Pair<Double, Double>, Pair<Double, Double>>> {
    fun grayWork(color: Mat): Mat {
        val gray = Mat()
        Imgproc.cvtColor(color, gray, Imgproc.COLOR_RGBA2GRAY)
        if (scale < 1.0) {
            val small = Mat()
            Imgproc.resize(gray, small, Size(color.cols() * scale, color.rows() * scale), 0.0, 0.0, Imgproc.INTER_AREA)
            gray.release()
            return small
        }
        return gray
    }

    val sift = SIFT.create(SIFT_FEATURES)
    val grayL = grayWork(leftMat)
    val grayR = grayWork(rightMat)
    val kpL = MatOfKeyPoint(); val desL = Mat()
    val kpR = MatOfKeyPoint(); val desR = Mat()
    sift.detectAndCompute(grayL, Mat(), kpL, desL)
    sift.detectAndCompute(grayR, Mat(), kpR, desR)
    grayL.release(); grayR.release()

    val result = mutableListOf<Pair<Pair<Double, Double>, Pair<Double, Double>>>()
    if (!desL.empty() && !desR.empty()) {
        val knn = mutableListOf<MatOfDMatch>()
        BFMatcher.create(Core.NORM_L2).knnMatch(desL, desR, knn, 2)
        val good = knn.mapNotNull { m ->
            val d = m.toArray()
            m.release()
            if (d.size == 2 && d[0].distance < LOWE_RATIO * d[1].distance) d[0] else null
        }
            .groupBy { it.trainIdx }.map { (_, list) -> list.minBy { it.distance } }
            .sortedBy { it.distance }
            .take(MAX_MATCHES)
        val listL = kpL.toArray()
        val listR = kpR.toArray()
        good.forEach { m ->
            val l = listL[m.queryIdx].pt
            val r = listR[m.trainIdx].pt
            result.add(Pair(Pair(l.x, l.y), Pair(r.x, r.y)))
        }
    }
    kpL.release(); desL.release(); kpR.release(); desR.release()
    return result
}

private fun warpMat(src: Mat, h: Mat, w: Int, hgt: Int): Mat {
    val dst = Mat(Size(w.toDouble(), hgt.toDouble()), src.type())
    Imgproc.warpPerspective(src, dst, h, Size(w.toDouble(), hgt.toDouble()), Imgproc.INTER_LINEAR)
    return dst
}

private fun intersect(a: Rect?, b: Rect?): Rect? {
    if (a == null || b == null) return null
    val x = max(a.x, b.x)
    val y = max(a.y, b.y)
    val right = min(a.x + a.width, b.x + b.width)
    val bottom = min(a.y + a.height, b.y + b.height)
    return if (right > x && bottom > y) Rect(x, y, right - x, bottom - y) else null
}
