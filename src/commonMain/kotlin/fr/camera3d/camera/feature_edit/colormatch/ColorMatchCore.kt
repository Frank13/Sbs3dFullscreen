package fr.camera3d.camera.feature_edit.colormatch

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.
// colorMatch.kt is only its Android Bitmap wrapper. No logging here: android.util.Log doesn't exist on the desktop.

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.min

// Statistics are measured on the center of each view: the side borders differ between the 2 views (parallax)
private const val STATS_MARGIN_X = 0.15
private const val STATS_MARGIN_Y = 0.10
// Statistics are measured on a downscaled copy (enough for means and standard deviations)
private const val STATS_MAX_WIDTH = 800
// Near-black pixels (alignment borders, removed background) are ignored by the statistics...
private const val STATS_BLACK_THRESHOLD = 10.0
// ... and pixels darker than this are kept unchanged, so that black borders stay black
private const val KEEP_BLACK_THRESHOLD = 4.0
// Too few measurable pixels: no correction
private const val MIN_STATS_PIXELS = 1000
// Bounds of the per-channel gain, against extreme corrections
private const val MIN_GAIN = 0.5
private const val MAX_GAIN = 2.0
// The correction is applied by horizontal strips to bound the memory of the float Lab images
private const val STRIP_HEIGHT = 256

/** The view whose colors are kept: the other view is corrected to match it */
enum class ColorMatchReference { LEFT, RIGHT }

/**
 * Channel order of the 4-channel images: RGBA for an Android Bitmap (Utils.bitmapToMat),
 * BGRA for an image decoded by OpenCV (desktop)
 */
enum class ColorChannelOrder { RGBA, BGRA }

/** Mean and standard deviation of the L, a, b channels */
private class LabStats(val mean: DoubleArray, val std: DoubleArray)

/** OpenCV conversion codes of a [ColorChannelOrder] */
private class ColorCodes(order: ColorChannelOrder) {
    private val rgb = order == ColorChannelOrder.RGBA
    val fourTo3 = if (rgb) Imgproc.COLOR_RGBA2RGB else Imgproc.COLOR_BGRA2BGR
    val threeTo4 = if (rgb) Imgproc.COLOR_RGB2RGBA else Imgproc.COLOR_BGR2BGRA
    val toLab = if (rgb) Imgproc.COLOR_RGB2Lab else Imgproc.COLOR_BGR2Lab
    val fromLab = if (rgb) Imgproc.COLOR_Lab2RGB else Imgproc.COLOR_Lab2BGR
}

/**
 * Corrects the colors of one view of a side-by-side image so that they match the other view
 * (e.g. 2 phones rendering colors differently): mean and standard deviation transfer in the Lab space
 * (Reinhard et al.), measured on the center of the views.
 * @param sbs side-by-side 8-bit 4-channel image, not released. Each view is width / 2 wide (an odd last column is dropped)
 * @param reference view whose colors are kept
 * @param order channel order of [sbs], kept in the result
 * @return the corrected side-by-side image (a new Mat), or null when there are too few measurable pixels
 */
fun matchColorsSbsMat(sbs: Mat, reference: ColorMatchReference, order: ColorChannelOrder): Mat? {
    val codes = ColorCodes(order)
    val halfW = sbs.cols() / 2
    val left = sbs.submat(Rect(0, 0, halfW, sbs.rows()))
    val right = sbs.submat(Rect(halfW, 0, halfW, sbs.rows()))
    try {
        val (ref, src) = if (reference == ColorMatchReference.LEFT) Pair(left, right) else Pair(right, left)
        val refStats = labStats(ref, codes) ?: return null
        val srcStats = labStats(src, codes) ?: return null
        val corrected = applyLabTransfer(src, srcStats, refStats, codes)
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

/**
 * Lab statistics of the center of the 4-channel [view], without the near-black pixels
 * @return null when there are too few measurable pixels
 */
private fun labStats(view: Mat, codes: ColorCodes): LabStats? {
    val x0 = (view.cols() * STATS_MARGIN_X).toInt()
    val y0 = (view.rows() * STATS_MARGIN_Y).toInt()
    val roiW = view.cols() - 2 * x0
    val roiH = view.rows() - 2 * y0
    if (roiW <= 0 || roiH <= 0) return null
    val roi = view.submat(Rect(x0, y0, roiW, roiH))
    val small = Mat()
    val scale = min(1.0, STATS_MAX_WIDTH.toDouble() / roi.cols())
    if (scale < 1.0) {
        Imgproc.resize(roi, small, Size(), scale, scale, Imgproc.INTER_AREA)
    } else {
        roi.copyTo(small)
    }
    roi.release()
    val color = Mat()
    Imgproc.cvtColor(small, color, codes.fourTo3)
    small.release()
    val mask = Mat()
    Core.inRange(color, Scalar(0.0, 0.0, 0.0), Scalar(STATS_BLACK_THRESHOLD, STATS_BLACK_THRESHOLD, STATS_BLACK_THRESHOLD), mask)
    Core.bitwise_not(mask, mask)
    if (Core.countNonZero(mask) < MIN_STATS_PIXELS) {
        color.release()
        mask.release()
        return null
    }
    val lab = toLabFloat(color, codes)
    color.release()
    val mean = MatOfDouble()
    val std = MatOfDouble()
    Core.meanStdDev(lab, mean, std, mask)
    lab.release()
    mask.release()
    val stats = LabStats(mean.toArray(), std.toArray())
    mean.release()
    std.release()
    return stats
}

/** 8-bit 3-channel → float Lab (L in 0..100, a and b around 0) */
private fun toLabFloat(color: Mat, codes: ColorCodes): Mat {
    val colorF = Mat()
    color.convertTo(colorF, CvType.CV_32FC3, 1.0 / 255.0)
    val lab = Mat()
    Imgproc.cvtColor(colorF, lab, codes.toLab)
    colorF.release()
    return lab
}

/**
 * Applies, on each Lab channel, out = (x - srcMean) * refStd / srcStd + refMean
 * @return the corrected 4-channel view (a new Mat)
 */
private fun applyLabTransfer(src: Mat, srcStats: LabStats, refStats: LabStats, codes: ColorCodes): Mat {
    val gains = DoubleArray(3) { c ->
        if (srcStats.std[c] < 1e-3) 1.0 else (refStats.std[c] / srcStats.std[c]).coerceIn(MIN_GAIN, MAX_GAIN)
    }
    val offsets = DoubleArray(3) { c -> refStats.mean[c] - gains[c] * srcStats.mean[c] }

    val out = Mat(src.rows(), src.cols(), CvType.CV_8UC4)
    var y = 0
    while (y < src.rows()) {
        val h = min(STRIP_HEIGHT, src.rows() - y)
        val strip = src.submat(Rect(0, y, src.cols(), h))
        val color = Mat()
        Imgproc.cvtColor(strip, color, codes.fourTo3)
        strip.release()
        val lab = toLabFloat(color, codes)
        val channels = ArrayList<Mat>(3)
        Core.split(lab, channels)
        for (c in 0 until 3) {
            channels[c].convertTo(channels[c], -1, gains[c], offsets[c])
        }
        Core.merge(channels, lab)
        channels.forEach { it.release() }
        val colorF = Mat()
        Imgproc.cvtColor(lab, colorF, codes.fromLab)
        lab.release()
        val corrected = Mat()
        colorF.convertTo(corrected, CvType.CV_8UC3, 255.0) // saturates to 0..255
        colorF.release()
        // black borders stay black
        val keepMask = Mat()
        Core.inRange(color, Scalar(0.0, 0.0, 0.0), Scalar(KEEP_BLACK_THRESHOLD, KEEP_BLACK_THRESHOLD, KEEP_BLACK_THRESHOLD), keepMask)
        color.copyTo(corrected, keepMask)
        keepMask.release()
        color.release()
        val outStrip = out.submat(Rect(0, y, src.cols(), h))
        Imgproc.cvtColor(corrected, outStrip, codes.threeTo4)
        corrected.release()
        outStrip.release()
        y += h
    }
    return out
}
