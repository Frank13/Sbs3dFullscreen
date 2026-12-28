package fr.camera3d.camera.feature_edit.videoalign

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import fr.camera3d.camera.feature_edit.autoalign.computeNearFarDisparity
import fr.camera3d.camera.feature_edit.autoalign.multiply3x3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The matches of a pair of frames: xL, yL, xR, yR of each point, from the center of the image. As floats and limited
 * to [MAX_POINTS], since those of the whole video are kept in memory.
 */
internal class FrameMatches(val points: FloatArray) {
    val count: Int get() = points.size / 4

    companion object {
        const val MAX_POINTS = 300
    }
}

/**
 * Alignment of every frame of a video whose cameras move separately (each one held by hand).
 *
 * Same corrections as solveSpmAlignment (vertical shift, rotation, size, vertical and horizontal perspective, split
 * between both eyes), but it can't be called on each frame: the perspectives can hardly be measured when the matches
 * don't cover the whole image, so that two consecutive frames can get very different solutions, equally good on the
 * matches, whose corners are 100 pixels apart. Here, the size and the perspectives of a frame are solved with the
 * matches of the frames around it as well, the nearest ones counting most: what a frame can't tell comes from the other
 * ones. The vertical shift and the rotation are always well measured and change quickly: they are its own ones.
 *
 * @param frames : null for a frame without enough matches
 * @param focalPx : focal length, in the unit of the points
 * @param framesPerSecond : for the smoothing, which is a duration
 */
internal class AlignmentTrack(private val frames: List<FrameMatches?>, private val focalPx: Double, framesPerSecond: Double) {
    private val localSigma = max(LOCAL_SMOOTHING_S * framesPerSecond, 0.3)
    private val sharedSigma = max(1.0, SHARED_SMOOTHING_S * framesPerSecond)
    private val depthSigma = max(1.0, DEPTH_SMOOTHING_S * framesPerSecond)

    /** Matrices of a frame, on centered coordinates, and disparities of its nearest and farthest points. */
    class Solution(val left: DoubleArray, val right: DoubleArray, val near: Double, val far: Double)

    /** @return one solution per frame, null if no frame has matches */
    fun solve(): List<Solution>? {
        if (frames.all { it == null }) return null
        var parameters = List(frames.size) { DoubleArray(PARAMETERS) }
        repeat(ITERATIONS) {
            val equations = frames.mapIndexed { i, matches -> matches?.let { equationsOf(it, parameters[i]) } }
            val sharedEquations = equations.map { it?.let(::withoutLocalParameters) }
            parameters = frames.indices.map { i ->
                val shared = solveLinear(weightedSum(i, sharedSigma, sharedEquations).also { sum ->
                    for (r in sum.indices) sum[r][r] += RIDGE
                })
                val sum = weightedSum(i, localSigma, equations)
                solveLinear(Array(LOCAL) { r ->
                    DoubleArray(LOCAL + 1) { c ->
                        if (c < LOCAL) sum[r][c] else sum[r][PARAMETERS] - shared.indices.sumOf { sum[r][LOCAL + it] * shared[it] }
                    }
                }) + shared
            }
        }
        val matrices = parameters.map { matrixOf(it, left = true) to matrixOf(it, left = false) }
        val nearFar = frames.mapIndexed { i, matches ->
            matches?.let { computeNearFarDisparity(horizontalDisparities(it, matrices[i].first, matrices[i].second)) }
        }
        return matrices.mapIndexed { i, (left, right) ->
            var near = 0.0
            var far = 0.0
            var total = 0.0
            forEachNeighbor(i, depthSigma, { nearFar[it] != null }) { j, weight ->
                near += weight * nearFar[j]!!.near
                far += weight * nearFar[j]!!.far
                total += weight
            }
            Solution(left, right, near / total, far / total)
        }
    }

    private fun weightedSum(i: Int, sigma: Double, equations: List<Array<DoubleArray>?>): Array<DoubleArray> {
        val size = equations.firstNotNullOf { it }.size
        val sum = Array(size) { DoubleArray(size + 1) }
        forEachNeighbor(i, sigma, { equations[it] != null }) { j, weight ->
            val e = equations[j]!!
            for (r in 0 until size) for (c in 0..size) sum[r][c] += weight * e[r][c]
        }
        return sum
    }

    /** The equations [e] of a frame on the shared parameters alone, whatever its local ones (Schur complement). */
    private fun withoutLocalParameters(e: Array<DoubleArray>): Array<DoubleArray> {
        val m = Array(PARAMETERS) { e[it].copyOf() }
        for (p in 0 until LOCAL) {
            if (m[p][p] < 1e-9) continue
            for (r in p + 1 until PARAMETERS) {
                val factor = m[r][p] / m[p][p]
                for (c in p..PARAMETERS) m[r][c] -= factor * m[p][c]
            }
        }
        return Array(PARAMETERS - LOCAL) { r -> m[LOCAL + r].copyOfRange(LOCAL, PARAMETERS + 1) }
    }

    /** The frames around [i] accepted by [isKnown], and how much they count; at least the nearest one. */
    private fun forEachNeighbor(i: Int, sigma: Double, isKnown: (Int) -> Boolean, action: (index: Int, weight: Double) -> Unit) {
        val radius = (3 * sigma).toInt()
        var found = false
        for (j in max(0, i - radius)..min(frames.lastIndex, i + radius)) {
            if (!isKnown(j)) continue
            found = true
            val d = (j - i) / sigma
            action(j, exp(-d * d / 2))
        }
        if (!found) action(frames.indices.filter(isKnown).minBy { abs(it - i) }, 1.0)
    }

    /**
     * Normal equations (with their right-hand side in the last column) of the vertical disparities of a frame, linearized
     * around [p]. Weighted for a sum of absolute errors rather than of squares: not driven by the false matches.
     */
    private fun equationsOf(matches: FrameMatches, p: DoubleArray): Array<DoubleArray> {
        val left = matrixOf(p, left = true)
        val right = matrixOf(p, left = false)
        val e = Array(PARAMETERS) { DoubleArray(PARAMETERS + 1) }
        val g = DoubleArray(PARAMETERS)
        val points = matches.points
        for (k in 0 until matches.count) {
            val xL = points[4 * k].toDouble()
            val yL = points[4 * k + 1].toDouble()
            val xR = points[4 * k + 2].toDouble()
            val yR = points[4 * k + 3].toDouble()
            // effect of each parameter on yL - yR, half on each eye
            g[0] = 1.0
            g[1] = (xL + xR) / 2
            g[2] = (yL + yR) / 2
            g[3] = -(yL * yL + yR * yR) / 2 / focalPx
            g[4] = -(xL * yL + xR * yR) / 2 / focalPx
            val residual = yOf(right, xR, yR) - yOf(left, xL, yL)
            var target = residual
            for (r in 0 until PARAMETERS) target += g[r] * p[r]
            val weight = 1 / max(1.0, abs(residual))
            for (r in 0 until PARAMETERS) {
                for (c in 0 until PARAMETERS) e[r][c] += weight * g[r] * g[c]
                e[r][PARAMETERS] += weight * g[r] * target
            }
        }
        return e
    }

    /** @param p : vertical shift, rotation, size, vertical and horizontal perspective (radians, but for the first and third ones) */
    private fun matrixOf(p: DoubleArray, left: Boolean): DoubleArray {
        val half = if (left) 0.5 else -0.5
        val a = p[1] * half
        val s = 1 + p[2] * half
        val shift = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, p[0] * half, 0.0, 0.0, 1.0)
        val rotationAndSize = doubleArrayOf(s * cos(a), -s * sin(a), 0.0, s * sin(a), s * cos(a), 0.0, 0.0, 0.0, 1.0)
        val v = p[3] * half
        val perspectiveV = doubleArrayOf(1.0, 0.0, 0.0, 0.0, cos(v), 0.0, 0.0, sin(v) / focalPx, 1.0)
        val h = p[4] * half
        val perspectiveH = doubleArrayOf(cos(h), 0.0, 0.0, 0.0, 1.0, 0.0, sin(h) / focalPx, 0.0, 1.0)
        return multiply3x3(shift, multiply3x3(rotationAndSize, multiply3x3(perspectiveV, perspectiveH)))
    }

    /** xR - xL of the points well aligned by the matrices. */
    private fun horizontalDisparities(matches: FrameMatches, left: DoubleArray, right: DoubleArray): List<Double> {
        val p = matches.points
        val all = (0 until matches.count).map { k ->
            val xL = p[4 * k].toDouble(); val yL = p[4 * k + 1].toDouble()
            val xR = p[4 * k + 2].toDouble(); val yR = p[4 * k + 3].toDouble()
            abs(yOf(right, xR, yR) - yOf(left, xL, yL)) to xOf(right, xR, yR) - xOf(left, xL, yL)
        }.sortedBy { it.first }
        return all.take(max(1, (all.size * WELL_ALIGNED_SHARE).toInt())).map { it.second }
    }

    private fun xOf(m: DoubleArray, x: Double, y: Double) = (m[0] * x + m[1] * y + m[2]) / (m[6] * x + m[7] * y + m[8])
    private fun yOf(m: DoubleArray, x: Double, y: Double) = (m[3] * x + m[4] * y + m[5]) / (m[6] * x + m[7] * y + m[8])

    companion object {
        private const val PARAMETERS = 5
        /** the first parameters, vertical shift and rotation, are proper to each frame */
        private const val LOCAL = 2
        private const val ITERATIONS = 6
        /** barely smoothed: about one frame */
        private const val LOCAL_SMOOTHING_S = 0.02
        private const val SHARED_SMOOTHING_S = 0.3
        /** the depth of the scene must not be seen moving */
        private const val DEPTH_SMOOTHING_S = 0.5
        /** pulls the angles towards 0 when nothing measures them: as much as an error of 1 pixel for 0.03 radian */
        private const val RIDGE = 1000.0
        private const val WELL_ALIGNED_SHARE = 0.9
    }
}

/** Solves the linear system [m] (its last column being the right-hand side), which is modified. */
private fun solveLinear(m: Array<DoubleArray>): DoubleArray {
    val n = m.size
    for (col in 0 until n) {
        val pivot = (col until n).maxBy { abs(m[it][col]) }
        val row = m[pivot]; m[pivot] = m[col]; m[col] = row
        if (abs(row[col]) < 1e-12) continue
        for (r in 0 until n) if (r != col) {
            val factor = m[r][col] / row[col]
            for (c in col..n) m[r][c] -= factor * row[c]
        }
    }
    return DoubleArray(n) { if (abs(m[it][it]) < 1e-12) 0.0 else m[it][n] / m[it][it] }
}
