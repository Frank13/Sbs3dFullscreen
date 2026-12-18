package fr.camera3d.camera.feature_edit.autoalign

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import org.opencv.core.Mat
import kotlin.math.hypot
import kotlin.math.roundToLong

// Global disparity saved in the EXIF (Desc3d.globalDisparityPercent): depth range from the nearest
// point to infinity, in % of the width of one eye's image.

/** Global disparity of an aligned pair [width] pixels wide, null when nothing was measured. */
fun globalDisparityPercent(nearFar: NearFarDisparity?, width: Int): Double? =
    if (nearFar == null || width <= 0) null else roundPercent((nearFar.far - nearFar.near) * 100.0 / width)

/**
 * [saved] after each eye was cut from [width] to [keptWidth] pixels, before any resize (manual offset). That
 * keeps the disparity in pixels, so the percentage grows as the image gets narrower (the nearest and farthest
 * points are assumed to still be in the image). Null when [saved] is unknown.
 */
fun globalDisparityAfterCut(saved: Double?, width: Int, keptWidth: Int): Double? = when {
    saved == null || width <= 0 || keptWidth <= 0 -> null
    keptWidth == width -> saved
    else -> roundPercent(saved * width / keptWidth)
}

/**
 * Global disparity to save with a crop.
 * @param measured : measured on the result (see [measureCropGlobalDisparity]). When null the result is null too:
 * the crop may have cut out the nearest or farthest point, so the value from before it can't be trusted
 * @param rescaled : the value from before the crop, see [globalDisparityAfterCut], null if unknown. A crop can't
 * add depth, so anything above it comes from false matches
 */
fun globalDisparityAfterCrop(measured: Double?, rescaled: Double?): Double? =
    if (measured == null || rescaled == null) measured else minOf(measured, rescaled)

/**
 * Measures the global disparity of a cropped pair (4-channel images, not modified), null if not enough matches
 * were found. Slow (feature matching): call it off the UI thread, with OpenCV loaded.
 * @param fullWidth : size of one eye before the crop, with [fullHeight]. The crop narrows the field of view,
 * which lengthens the equivalent focal length
 * @param focal35mm : 35mm-equivalent focal length of the photo before the crop (EXIF)
 */
fun measureCropGlobalDisparity(leftCrop: Mat, rightCrop: Mat, fullWidth: Int, fullHeight: Int, focal35mm: Float = DEFAULT_FOCAL_35MM): Double? {
    val cropFactor = hypot(fullWidth.toDouble(), fullHeight.toDouble()) / hypot(leftCrop.cols().toDouble(), leftCrop.rows().toDouble())
    return globalDisparityPercent(measureNearFarMats(leftCrop, rightCrop, (focal35mm * cropFactor).toFloat()), leftCrop.cols())
}

private fun roundPercent(percent: Double): Double? =
    if (percent.isFinite()) (percent * 100).roundToLong() / 100.0 else null
