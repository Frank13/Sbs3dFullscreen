import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import fr.camera3d.camera.shared.SideBySideLikeliness
import org.opencv.core.Mat
import org.opencv.core.Size
import kotlin.math.roundToInt

/**
 * Is a photo a side-by-side 3D one? [SideBySideLikeliness] only reads the two columns in the middle: it is fast, but suspects
 * any 3D photo whose eyes have similar colors there (sky, dark background, black borders). So the photos it suspects get a
 * second, slower test: are the points of the left half also in the right one?
 *
 * Measured on 2500 side-by-side photos and 400 ordinary ones (not those the thresholds were chosen with): 130 then 2
 * side-by-side photos wrongly suspected, 395 then 390 ordinary ones found.
 */
object SideBySideCheck {
    /** Size the eyes are compared at. */
    private const val MaxSize = 1200
    private const val MinSize = 64

    // Fractions of the height. Larger than for an aligned photo: the unedited ones must pass too.
    private const val MaxVerticalShift = 0.06
    private const val VerticalTolerance = 0.004

    /** Side-by-side: at least this many points with a common vertical shift, and this share of the points found. */
    private const val MinAgreeing = 8
    private const val MinAgreeingShare = 0.5

    /** Points that are absent from the other half, or at a wrong place there: with fewer, nothing can be said (e.g. a dark photo). */
    private const val MinContrary = 20

    /** True only if both tests say so. Takes a few tenths of a second when the first one does. */
    fun isSurelyNotSideBySide(photo: ImageBitmap): Boolean = looksContinuous(photo) && halvesDiffer(photo)

    /** No visible limit between the two halves. */
    internal fun looksContinuous(photo: ImageBitmap): Boolean {
        if (photo.width < 2) return false
        // Only these two columns: a copy of the whole photo would take tens of MB.
        val left = photo.width / 2 - 1
        val pixels = photo.toPixelMap(startX = left, startY = 0, width = 2, height = photo.height)
        return !SideBySideLikeliness.isLikelySideBySide(photo.width, photo.height) { x, y -> pixels[x - left, y].toArgb() }
    }

    /** The two halves don't show the same scene. False when in doubt. */
    internal fun halvesDiffer(photo: ImageBitmap): Boolean {
        val eyeWidth = photo.width / 2
        if (eyeWidth < MinSize || photo.height < MinSize) return false
        AutoAlign.ensureOpenCvLoaded()
        val scale = minOf(1.0, MaxSize.toDouble() / eyeWidth, MaxSize.toDouble() / photo.height)
        val size = Size(
            (eyeWidth * scale).roundToInt().coerceAtLeast(1).toDouble(),
            (photo.height * scale).roundToInt().coerceAtLeast(1).toDouble(),
        )
        // Too long and narrow for the points to be searched.
        if (minOf(size.width, size.height) < MinSize) return false
        val mats = mutableListOf<Mat>()
        try {
            val left = DepthMap.scaledGray(photo, rightEye = false, size).also { mats += it }
            val right = DepthMap.scaledGray(photo, rightEye = true, size).also { mats += it }
            // Template matching and not SIFT, which aborts the process if an auto alignment is using it at the same time.
            val matches = PointDisparity.gridMatches(left, right, MaxVerticalShift, maxOf(1.0, size.height * VerticalTolerance))
            val agreeing = matches.agreeing.size
            if (agreeing >= MinAgreeing && agreeing >= matches.found.size * MinAgreeingShare) return false
            return matches.absentCount + matches.found.size - agreeing >= MinContrary
        } finally {
            mats.forEach { it.release() }
        }
    }
}
