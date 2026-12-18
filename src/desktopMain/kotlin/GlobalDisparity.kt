import fr.camera3d.camera.feature_edit.autoalign.NearFarDisparity
import kotlin.math.roundToLong

// Global disparity saved in the EXIF (Desc3d.globalDisparityPercent): depth range from the nearest
// point to infinity, in % of the width of one eye's image. Same rules as CameraSync3D's GlobalDisparity.kt,
// except for a crop, measured again here (AutoAlign.measureGlobalDisparity).

/** Global disparity of an aligned pair [width] pixels wide, null when nothing was measured. */
fun globalDisparityPercent(nearFar: NearFarDisparity?, width: Int): Double? =
    if (nearFar == null || width <= 0) null else roundPercent((nearFar.far - nearFar.near) * 100.0 / width)

/**
 * [saved] after a manual align cut each eye from [width] to [keptWidth] pixels. That keeps the
 * disparity in pixels, so the percentage grows as the image gets narrower (the nearest and farthest
 * points are assumed to still be in the image). Null when [saved] is unknown.
 */
fun globalDisparityAfterCut(saved: Double?, width: Int, keptWidth: Int): Double? = when {
    saved == null || width <= 0 || keptWidth <= 0 -> null
    keptWidth == width -> saved
    else -> roundPercent(saved * width / keptWidth)
}

private fun roundPercent(percent: Double): Double? =
    if (percent.isFinite()) (percent * 100).roundToLong() / 100.0 else null
