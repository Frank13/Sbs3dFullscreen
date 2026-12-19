import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import fr.camera3d.camera.feature_edit.autoalign.globalDisparityAfterCrop
import fr.camera3d.camera.feature_edit.autoalign.globalDisparityAfterCut
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Rect
import java.io.File
import kotlin.math.abs
import androidx.compose.ui.geometry.Rect as ScreenRect

/**
 * A user-drawn crop rectangle, in fractions (0..1) of a single eye-half's width/height - resolution
 * independent, so it survives round-tripping through screen pixels (see ImageScreen.kt's
 * onRectDragEnd) and applies identically to both the left and right half when saved.
 */
data class CropRectFraction(val x: Float, val y: Float, val width: Float, val height: Float)

/** The form factors offered by [CropRatioPicker]: [value] = width / height of one eye's photo as seen, null = any. */
enum class CropRatio(val value: Float?) {
    FREE(null),
    RATIO_4_3(4f / 3f),
    RATIO_16_9(16f / 9f),
}

/**
 * The largest rectangle of the given [ratio] centered inside this one (this one itself if [ratio] is free).
 * [eyeAspect] is the width / height of the whole eye photo as seen, i.e. once half-width content is stretched back.
 */
fun CropRectFraction.fitToRatio(ratio: CropRatio, eyeAspect: Float): CropRectFraction {
    val target = ratio.value ?: return this
    val newWidth = minOf(width, height * target / eyeAspect)
    val newHeight = minOf(height, width * eyeAspect / target)
    return CropRectFraction(x + (width - newWidth) / 2, y + (height - newHeight) / 2, newWidth, newHeight)
}

/**
 * The opposite corners of the [screenRatio] (width / height, in screen px) rectangle drawn by a drag from
 * [start] to [end]: it keeps [start] as its corner, follows whichever of the two directions was dragged
 * farther, and stops at the edges of the photo, [bounds], rather than losing its ratio there.
 */
fun constrainDragToRatio(start: Offset, end: Offset, screenRatio: Float, bounds: ScreenRect): Pair<Offset, Offset> {
    val corner = Offset(start.x.coerceIn(bounds.left, bounds.right), start.y.coerceIn(bounds.top, bounds.bottom))
    val dx = end.x - corner.x
    val dy = end.y - corner.y
    val freeWidth = if (dx < 0) corner.x - bounds.left else bounds.right - corner.x
    val freeHeight = if (dy < 0) corner.y - bounds.top else bounds.bottom - corner.y
    val width = minOf(maxOf(abs(dx), abs(dy) * screenRatio), freeWidth, freeHeight * screenRatio)
    val height = width / screenRatio
    return corner to Offset(corner.x + if (dx < 0) -width else width, corner.y + if (dy < 0) -height else height)
}

/**
 * What a press on the crop area takes hold of: its left (-1) or right (1) edge, its top (-1) or bottom (1)
 * one, one of each at a corner, or the whole area (0, 0), which is then moved.
 */
data class CropGrab(val horizontal: Int, val vertical: Int)

/** What a press [at] grabs of [rect], up to [reachX]/[reachY] away from its edges. Null = off the crop area. */
fun cropGrabAt(rect: ScreenRect, at: Offset, reachX: Float, reachY: Float): CropGrab? {
    fun side(pos: Float, min: Float, max: Float, reach: Float): Int? {
        // Leaves the middle of a small area free, to move it.
        val inside = minOf(reach, (max - min) / 4)
        return when {
            pos < min - reach || pos > max + reach -> null
            pos < min + inside -> -1
            pos > max - inside -> 1
            else -> 0
        }
    }
    val horizontal = side(at.x, rect.left, rect.right, reachX) ?: return null
    val vertical = side(at.y, rect.top, rect.bottom, reachY) ?: return null
    return CropGrab(horizontal, vertical)
}

/**
 * [rect] once what was grabbed of it was dragged [by], kept inside the photo ([bounds]) and no smaller than
 * [minSize]. With a [screenRatio] (width / height, in screen px) the size follows it: the opposite corner
 * stays put, or the middle of the opposite edge.
 */
fun dragCropRect(rect: ScreenRect, grab: CropGrab, by: Offset, screenRatio: Float?, bounds: ScreenRect, minSize: Float): ScreenRect {
    val (horizontal, vertical) = grab
    if (horizontal == 0 && vertical == 0) {
        // Not coerceIn: rounding can make the free space around a full-size area slightly negative, which it rejects.
        val dx = by.x.coerceAtMost(bounds.right - rect.right).coerceAtLeast(bounds.left - rect.left)
        val dy = by.y.coerceAtMost(bounds.bottom - rect.bottom).coerceAtLeast(bounds.top - rect.top)
        return rect.translate(dx, dy)
    }
    val minWidth = minOf(minSize, rect.width)
    val minHeight = minOf(minSize, rect.height)
    val free = ScreenRect(
        left = if (horizontal < 0) (rect.left + by.x).coerceAtMost(rect.right - minWidth).coerceAtLeast(bounds.left) else rect.left,
        top = if (vertical < 0) (rect.top + by.y).coerceAtMost(rect.bottom - minHeight).coerceAtLeast(bounds.top) else rect.top,
        right = if (horizontal > 0) (rect.right + by.x).coerceAtLeast(rect.left + minWidth).coerceAtMost(bounds.right) else rect.right,
        bottom = if (vertical > 0) (rect.bottom + by.y).coerceAtLeast(rect.top + minHeight).coerceAtMost(bounds.bottom) else rect.bottom,
    )
    if (screenRatio == null) return free
    val wantedWidth = when {
        vertical == 0 -> free.width
        horizontal == 0 -> free.height * screenRatio
        // At a corner, dragging along either direction alone must resize too.
        else -> (free.width + free.height * screenRatio) / 2
    }
    fun room(side: Int, min: Float, max: Float, boundsMin: Float, boundsMax: Float) = when {
        side < 0 -> max - boundsMin
        side > 0 -> boundsMax - min
        else -> 2 * minOf((min + max) / 2 - boundsMin, boundsMax - (min + max) / 2)
    }
    val width = minOf(
        wantedWidth,
        room(horizontal, rect.left, rect.right, bounds.left, bounds.right),
        room(vertical, rect.top, rect.bottom, bounds.top, bounds.bottom) * screenRatio,
    )
    val height = width / screenRatio
    fun start(side: Int, min: Float, max: Float, size: Float) = when {
        side < 0 -> max - size
        side > 0 -> min
        else -> (min + max - size) / 2
    }
    return ScreenRect(Offset(start(horizontal, rect.left, rect.right, width), start(vertical, rect.top, rect.bottom, height)), Size(width, height))
}

/**
 * Counterpart to [ManualAlign]/[AutoAlign] for the crop tool (see Exif3dInfoPanel's Crop button):
 * crops both eye-halves to the *same* relative [CropRectFraction] - unlike ManualAlign's per-half
 * offset, a plain crop must stay symmetric between the two eyes or the stereo pair would no longer
 * agree - then hconcats them back together, same "write result" step every align pipeline uses.
 */
object Crop {
    fun saveCrop(file: File, rect: CropRectFraction): SavedFile? {
        val fullMat = AutoAlign.fileToMat(file)
        val w = fullMat.width()
        val h = fullMat.height()
        val halfW = w / 2
        val leftMat = Mat(fullMat, Rect(0, 0, halfW, h)).clone()
        val rightMat = Mat(fullMat, Rect(halfW, 0, w - halfW, h)).clone()
        fullMat.release()

        val rx = (rect.x * halfW).toInt().coerceIn(0, halfW - 1)
        val ry = (rect.y * h).toInt().coerceIn(0, h - 1)
        val rw = (rect.width * halfW).toInt().coerceIn(1, halfW - rx)
        val rh = (rect.height * h).toInt().coerceIn(1, h - ry)

        val leftCrop = Mat(leftMat, Rect(rx, ry, rw, rh)).clone()
        val rightCrop = Mat(rightMat, Rect(rx, ry, rw, rh)).clone()
        leftMat.release()
        rightMat.release()

        val combined = Mat()
        Core.hconcat(listOf(leftCrop, rightCrop), combined)
        // Measured on the result: the crop may have cut out the nearest or farthest point.
        val measured = AutoAlign.measureCropGlobalDisparity(file, leftCrop, rightCrop, halfW, h)
        leftCrop.release()
        rightCrop.release()

        val destFile = AutoAlign.writeAlignedResult(file, combined) { globalDisparityAfterCrop(measured, globalDisparityAfterCut(it, halfW, rw)) }
        combined.release()
        return destFile
    }
}
