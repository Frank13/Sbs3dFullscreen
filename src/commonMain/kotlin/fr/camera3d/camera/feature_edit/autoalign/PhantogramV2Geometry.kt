package fr.camera3d.camera.feature_edit.autoalign

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// Diagonal (mm) of the 35mm-equivalent full frame (36x24mm), used to convert the
// FocalLengthIn35mmFilm EXIF tag into a pixel focal length regardless of the actual sensor/crop.
internal const val FULL_FRAME_DIAGONAL_MM = 43.267

// Fallback 35mm-equivalent focal length (typical smartphone wide lens) used when the photo has
// no FocalLengthIn35mmFilm EXIF tag.
const val DEFAULT_FOCAL_35MM = 26f

// Tilt angle (degrees, from horizontal) proposed when aligning a phantogram whose EXIF has no
// tilt measured at capture time.
const val DEFAULT_PHANTOGRAM_TILT_DEGREES = 45f

// Bounds of the output height cap, as a multiple of the source height. The exact ground projection
// of the far part of the photo grows without bound (it reaches infinity at the horizon), so the far
// part is cropped to keep the output — and memory — bounded.
const val MIN_PHANTOGRAM_V2_HEIGHT_RATIO = 0.5
const val MAX_PHANTOGRAM_V2_HEIGHT_RATIO = 4.0
const val DEFAULT_PHANTOGRAM_V2_HEIGHT_RATIO = 3.5

// Output pixel budget per eye, as a multiple of the source pixel count. Keeping the whole width
// makes the far end several times wider than the photo, so the output is scaled down uniformly
// (losing resolution where the photo has the most of it: near the bottom) to stay within memory.
private const val MAX_OUTPUT_PIXELS_RATIO = 4.0

/**
 * Inverse warps of a v2 phantogram: [outToLeft] and [outToRight] are row-major 3x3 homographies
 * mapping an output pixel to the left / right source pixel (for warpPerspective with
 * WARP_INVERSE_MAP), and the output is [outW] x [outH] per eye. [croppedTopFraction] is the
 * fraction of the left photo's height, at its centre column, cut off above the output's far edge.
 */
class PhantogramV2Geometry(val outW: Int, val outH: Int, val outToLeft: DoubleArray, val outToRight: DoubleArray, val croppedTopFraction: Double)

/**
 * Computes the exact ground-plane rectification (inverse perspective mapping) of a stereo pair
 * shot looking down at [tiltDegrees] from horizontal: the photo is projected onto the ground from
 * the camera centre, so a rectangle lying on the ground becomes a rectangle with its true
 * proportions. Seen lying flat from the shooting position, that print reproduces what the camera
 * saw — which is what a phantogram needs. Both the keystone and the depth foreshortening come out
 * of the single projective mapping.
 *
 * With the camera at height 1, pitched down by θ, a ground point (X, Z) (Z = forward distance)
 * projects to the source pixel K·B·(X, Z, 1)ᵀ where K holds the focal length and principal point
 * of the *full* frame and
 *
 *     B = | 1    0     0   |
 *         | 0  -sinθ  cosθ |
 *         | 0   cosθ  sinθ |
 *
 * The output starts at the bottom row of the photo; the far part is cropped at [maxHeightRatio] x
 * the source height, measured at the bottom row's 1:1 horizontal scale (or at the top of the
 * photo, whichever comes first). With [blackCorners], nothing is cropped on the sides: the output
 * is as wide as the widest ground area either eye saw, which is the far end since the photo's
 * footprint on the ground is a trapezoid, and ground not seen by an eye is left black, for the
 * user to crop afterwards. Without it, the output is the largest such rectangle seen by both eyes
 * (about as wide as the photo's bottom row), so it has no black corners.
 * If that rectangle exceeds [MAX_OUTPUT_PIXELS_RATIO] x the source pixels it is scaled down
 * uniformly. [rightToLeft] (the stereo alignment homography, right → left pixels) is folded into
 * the right eye's warp so it is resampled only once.
 * @param maxHeightRatio far cut as a multiple of [sh] (null = [DEFAULT_PHANTOGRAM_V2_HEIGHT_RATIO]),
 *   clamped to [MIN_PHANTOGRAM_V2_HEIGHT_RATIO]..[MAX_PHANTOGRAM_V2_HEIGHT_RATIO]
 * @param blackCorners keep the whole ground area seen by either eye, black where an eye saw nothing
 * @return null if [rightToLeft] cannot be inverted
 */
fun computePhantogramV2Geometry(sw: Int, sh: Int, tiltDegrees: Double, focal35mm: Float, rightToLeft: DoubleArray? = null, maxHeightRatio: Double? = null, blackCorners: Boolean = false): PhantogramV2Geometry? {
    val heightRatio = (maxHeightRatio ?: DEFAULT_PHANTOGRAM_V2_HEIGHT_RATIO)
        .coerceIn(MIN_PHANTOGRAM_V2_HEIGHT_RATIO, MAX_PHANTOGRAM_V2_HEIGHT_RATIO)
    val f = focal35mm.toDouble() * sqrt(sw.toDouble() * sw + sh.toDouble() * sh) / FULL_FRAME_DIAGONAL_MM
    val cx = sw / 2.0
    val cy = sh / 2.0
    val theta = Math.toRadians(tiltDegrees)
    val cosT = cos(theta)
    val sinT = sin(theta)

    val groundToLeft = doubleArrayOf(
        f, cx * cosT, cx * sinT,
        0.0, -f * sinT + cy * cosT, f * cosT + cy * sinT,
        0.0, cosT, sinT
    )
    val leftToRight = rightToLeft?.let { invert3x3(it) ?: return null }
    val groundToRight = leftToRight?.let { multiply3x3(it, groundToLeft) } ?: groundToLeft

    // Ground depth seen on a source row, yRel measured from the principal point (downwards).
    fun depthAtRow(yRel: Double) = (f * cosT - yRel * sinT) / (yRel * cosT + f * sinT)

    // Ground units per output pixel: 1:1 horizontally on the bottom row (before any downscale).
    val denomBottom = cy * cosT + f * sinT
    val pxBottom = 1.0 / denomBottom

    val eyes = listOf(groundToLeft, groundToRight)
    // Ground depths seen at the source corners of both eyes on row [row] (none above the horizon).
    fun cornerDepths(row: Double): List<Double> = if (blackCorners) emptyList() else eyes.flatMap { m ->
        val srcToGround = invert3x3(m) ?: return@flatMap emptyList()
        // the homogeneous scale has the sign of a ground point at the bottom centre (always seen)
        val sign = Math.signum(apply3x3(srcToGround, cx, sh.toDouble()).third)
        listOf(0.0, sw.toDouble()).mapNotNull { col ->
            val (_, z, w) = apply3x3(srcToGround, col, row)
            if (w * sign > 1e-9) z / w else null
        }
    }

    // Without black corners, the near edge is the farthest of both eyes' bottom rows, and the far
    // edge the nearest of their top rows.
    val zNear = (cornerDepths(sh.toDouble()) + depthAtRow(cy)).max()
    var zFar = zNear + sh * heightRatio * pxBottom
    // The top row only bounds the depth when it still looks below the horizon.
    if (-cy * cosT + f * sinT > 1e-9) zFar = min(zFar, depthAtRow(-cy))
    cornerDepths(0.0).minOrNull()?.let { zFar = min(zFar, it) }

    // Ground X where source column [col] of an eye crosses depth [z]: solves sx(X) = col, sx being
    // a ratio of two linear functions of X along that depth line.
    fun groundXAtColumn(m: DoubleArray, col: Double, z: Double): Double? {
        val denom = m[0] - col * m[6]
        return if (abs(denom) < 1e-12) null else (col * (m[7] * z + m[8]) - (m[1] * z + m[2])) / denom
    }
    // The side edges of each eye's footprint are straight lines on the ground, so the widest (or,
    // without black corners, narrowest) extent over [zNear, zFar] is reached at one of the two depths.
    val xs = eyes.flatMap { m -> listOf(zNear, zFar).map { z -> m to z } }
    val leftEdges = xs.mapNotNull { (m, z) -> groundXAtColumn(m, 0.0, z) }
    val rightEdges = xs.mapNotNull { (m, z) -> groundXAtColumn(m, sw.toDouble(), z) }
    val xLeft = (if (blackCorners) leftEdges.minOrNull() else leftEdges.maxOrNull()) ?: -cx * pxBottom
    val xRight = (if (blackCorners) rightEdges.maxOrNull() else rightEdges.minOrNull()) ?: cx * pxBottom

    val fullW = (xRight - xLeft) / pxBottom
    val fullH = (zFar - zNear) / pxBottom
    val budget = MAX_OUTPUT_PIXELS_RATIO * sw * sh
    val px = if (fullW * fullH > budget) pxBottom * sqrt(fullW * fullH / budget) else pxBottom

    val outW = ((xRight - xLeft) / px).roundToInt().coerceAtLeast(1)
    val outH = ((zFar - zNear) / px).roundToInt().coerceAtLeast(1)
    // Output pixel -> ground: x to the right, y downwards from the far edge.
    val outToGround = doubleArrayOf(
        px, 0.0, xLeft,
        0.0, -px, zFar,
        0.0, 0.0, 1.0
    )
    val outToLeft = multiply3x3(groundToLeft, outToGround)
    val (_, topY, topW) = apply3x3(outToLeft, outW / 2.0, 0.0)
    val croppedTopFraction = (topY / topW / sh).coerceIn(0.0, 1.0)
    return PhantogramV2Geometry(outW, outH, outToLeft, multiply3x3(groundToRight, outToGround), croppedTopFraction)
}

/**
 * Useful area of a v2 phantogram in the source frame, as fractions of the frame: [topFraction] is
 * the row (from the top) of its far edge, and the far edge spans [topLeftFraction]..[topRightFraction]
 * of the width. The near edge is the whole bottom row.
 */
class PhantogramUsefulArea(val topFraction: Double, val topLeftFraction: Double, val topRightFraction: Double)

/**
 * Part of a photo shot at [tiltDegrees] that ends up in a rectangular v2 phantogram: the ground
 * rectangle as wide as the photo's bottom row, from the bottom row up to the far cut of
 * [computePhantogramV2Geometry]. Seen from the camera, its sides are straight lines converging
 * towards the horizon, so the area is a trapezoid, full width at the bottom and narrower at the top.
 * Used as a framing guide over the camera preview; the stereo alignment is ignored (left eye).
 * @param maxHeightRatio same as in [computePhantogramV2Geometry]
 */
fun computePhantogramV2UsefulArea(sw: Int, sh: Int, tiltDegrees: Double, focal35mm: Float, maxHeightRatio: Double? = null): PhantogramUsefulArea {
    val heightRatio = (maxHeightRatio ?: DEFAULT_PHANTOGRAM_V2_HEIGHT_RATIO)
        .coerceIn(MIN_PHANTOGRAM_V2_HEIGHT_RATIO, MAX_PHANTOGRAM_V2_HEIGHT_RATIO)
    val f = focal35mm.toDouble() * sqrt(sw.toDouble() * sw + sh.toDouble() * sh) / FULL_FRAME_DIAGONAL_MM
    val cx = sw / 2.0
    val cy = sh / 2.0
    val theta = Math.toRadians(tiltDegrees)
    val cosT = cos(theta)
    val sinT = sin(theta)

    // same depth range as computePhantogramV2Geometry, yRel measured from the principal point (downwards)
    val denomBottom = cy * cosT + f * sinT
    val zNear = (f * cosT - cy * sinT) / denomBottom
    val zFar = zNear + sh * heightRatio / denomBottom
    // source row seeing depth zFar (inverse of depthAtRow), clamped to the top of the photo
    val yTop = (f * (cosT - zFar * sinT) / (zFar * cosT + sinT)).coerceIn(-cy, cy)
    // half-width of the ground rectangle on row yRel: linear in yRel, cx on the bottom row
    val halfWidth = (cx * (yTop * cosT + f * sinT) / denomBottom).coerceIn(0.0, cx)
    return PhantogramUsefulArea((yTop + cy) / sh, (cx - halfWidth) / sw, (cx + halfWidth) / sw)
}

internal fun multiply3x3(a: DoubleArray, b: DoubleArray): DoubleArray = DoubleArray(9) { i ->
    val r = i / 3; val c = i % 3
    a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
}

internal fun invert3x3(m: DoubleArray): DoubleArray? {
    val c00 = m[4] * m[8] - m[5] * m[7]
    val c01 = m[5] * m[6] - m[3] * m[8]
    val c02 = m[3] * m[7] - m[4] * m[6]
    val det = m[0] * c00 + m[1] * c01 + m[2] * c02
    if (abs(det) < 1e-12) return null
    return doubleArrayOf(
        c00 / det, (m[2] * m[7] - m[1] * m[8]) / det, (m[1] * m[5] - m[2] * m[4]) / det,
        c01 / det, (m[0] * m[8] - m[2] * m[6]) / det, (m[2] * m[3] - m[0] * m[5]) / det,
        c02 / det, (m[1] * m[6] - m[0] * m[7]) / det, (m[0] * m[4] - m[1] * m[3]) / det
    )
}

/** Applies homography [m] to (x, y, 1), returning the homogeneous (x', y', w). */
internal fun apply3x3(m: DoubleArray, x: Double, y: Double): Triple<Double, Double, Double> = Triple(
    m[0] * x + m[1] * y + m[2],
    m[3] * x + m[4] * y + m[5],
    m[6] * x + m[7] * y + m[8]
)
