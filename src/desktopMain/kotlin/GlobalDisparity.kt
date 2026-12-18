import fr.camera3d.camera.feature_edit.autoalign.NearFarDisparity
import kotlin.math.roundToLong

// Global disparity saved in the EXIF (Desc3d.globalDisparityPercent): depth range from the nearest
// point to infinity, in % of the width of one eye's image. Same rules as CameraSync3D's GlobalDisparity.kt,
// except for a crop, measured again here (AutoAlign.measureGlobalDisparity).

/** Global disparity of an aligned pair [width] pixels wide, null when nothing was measured. */
fun globalDisparityPercent(nearFar: NearFarDisparity?, width: Int): Double? =
    if (nearFar == null || width <= 0) null else roundPercent((nearFar.far - nearFar.near) * 100.0 / width)

/**
 * [saved] after each eye was cut from [width] to [keptWidth] pixels (manual align). That keeps the
 * disparity in pixels, so the percentage grows as the image gets narrower (the nearest and farthest
 * points are assumed to still be in the image). Null when [saved] is unknown.
 */
fun globalDisparityAfterCut(saved: Double?, width: Int, keptWidth: Int): Double? = when {
    saved == null || width <= 0 || keptWidth <= 0 -> null
    keptWidth == width -> saved
    else -> roundPercent(saved * width / keptWidth)
}

/**
 * Global disparity to save with a crop, from the one [measured] on the result (null if it couldn't be:
 * the crop may have cut out the nearest or farthest point, so [saved] can't be trusted either).
 * A crop can't add depth, so anything above the original's [saved] value comes from false matches.
 */
fun globalDisparityAfterCrop(saved: Double?, measured: Double?, width: Int, keptWidth: Int): Double? {
    if (measured == null) return null
    val max = globalDisparityAfterCut(saved, width, keptWidth) ?: return measured
    return minOf(measured, max)
}

private fun roundPercent(percent: Double): Double? =
    if (percent.isFinite()) (percent * 100).roundToLong() / 100.0 else null
