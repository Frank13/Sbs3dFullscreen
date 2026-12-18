import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Rect as SkiaRect
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Which eye-half the "Copy from image" tool reads from and which one it paints into. */
enum class CopyDirection {
    LEFT_TO_RIGHT,
    RIGHT_TO_LEFT;

    val targetIsRight: Boolean get() = this == LEFT_TO_RIGHT
}

// Longest side of the brush mask, in mask pixels: above it the mask is stored at a reduced resolution
// (upsampled bilinearly on display and at save time). High enough for the photos this app sees to get a
// full-resolution mask, which the smallest brush (MinCopyBrushDiameterPx) needs to stay a crisp few
// pixels rather than a blurred mask pixel.
private const val MaskMaxSide = 4096

// Side of the square tiles the mask is drawn with, in mask pixels - a power of 2, see TileShift.
private const val TileShift = 8
private const val TileSize = 1 shl TileShift

/**
 * The brushes offered by [CopyBrushPicker]. Inside [hardCoreFraction] of the brush radius the copy is
 * fully opaque; from there to the edge it fades smoothly to 0. Below 1, that limit is also drawn as
 * the inner ring of ImageScreen's CopyBrushOutline.
 */
enum class CopyBrush(val hardCoreFraction: Float) {
    /** Plain round brush, 100% opaque up to its edge. */
    HARD(1f),
    SOFT(0.5f),
}

/**
 * The painted area of the "Copy from image" tool: one alpha byte per mask pixel over the TARGET
 * eye-half (see [CopyDirection]), 255 = fully replaced by the aligned source pixel, 0 = untouched.
 * Kept separate from the photo itself (rather than painting straight into a bitmap copy) so the
 * live preview only needs to update this mask, not the whole full-resolution photo, on every
 * mouse move - see ImageScreen's CopyFromImageHalf, which composites it on the fly. A full-resolution
 * mask is over 10 MB, so it's drawn as small tiles of which only those a stroke changed are rebuilt.
 *
 * Each dab takes the max with what's already there rather than accumulating, so going back over an
 * area within one stroke doesn't harden [CopyBrush.SOFT]'s edge.
 */
class CopyFromImageMask(eyeWidth: Int, eyeHeight: Int) {
    private val scale = min(1f, MaskMaxSide.toFloat() / max(eyeWidth, eyeHeight))
    val width = (eyeWidth * scale).roundToInt().coerceAtLeast(1)
    val height = (eyeHeight * scale).roundToInt().coerceAtLeast(1)
    private val alpha = ByteArray(width * height)

    // Row by row. A null image: nothing painted there yet. Only used on the UI thread, like stamp.
    private val tileColumns = (width + TileSize - 1) / TileSize
    private val tileRows = (height + TileSize - 1) / TileSize
    private val tileImages = arrayOfNulls<Image>(tileColumns * tileRows)
    private val tileDirty = BooleanArray(tileColumns * tileRows)

    // Bumped on every stamp so Compose redraws the preview - the ByteArray itself isn't observable.
    var version by mutableStateOf(0)
        private set

    val isEmpty: Boolean get() = version == 0

    /**
     * Paints a stroke segment from [from] to [to] (fractions of the eye-half, see PointFraction)
     * with dabs spaced a quarter radius apart, [radiusFraction] being a fraction of the eye-half's
     * height. [from] null = the first dab of a new stroke.
     */
    fun stamp(from: PointFraction?, to: PointFraction, radiusFraction: Float, brush: CopyBrush) {
        val r = radiusFraction * height
        if (r <= 0f) return
        val tx = to.x * width
        val ty = to.y * height
        val fx = from?.let { it.x * width } ?: tx
        val fy = from?.let { it.y * height } ?: ty
        val steps = max(1, ceil(hypot(tx - fx, ty - fy) / (r / 4f)).toInt())
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            dab(fx + (tx - fx) * t, fy + (ty - fy) * t, r, brush)
        }
        version++
    }

    private fun dab(cx: Float, cy: Float, r: Float, brush: CopyBrush) {
        val x0 = max(0, floor(cx - r).toInt())
        val x1 = min(width - 1, ceil(cx + r).toInt())
        val y0 = max(0, floor(cy - r).toInt())
        val y1 = min(height - 1, ceil(cy + r).toInt())
        // At least about a pixel, so the hard brush's edge is antialiased rather than jagged.
        val soft = max(r * (1f - brush.hardCoreFraction), min(1f, r / 2f))
        // Squared distances, so the fully opaque core (most of a big dab, at full resolution) needs no sqrt.
        val rSq = r * r
        val coreSq = max(0f, r - soft).let { it * it }
        for (y in y0..y1) {
            val dy = y + 0.5f - cy
            val rowStart = y * width
            val tileRowStart = (y shr TileShift) * tileColumns
            for (x in x0..x1) {
                val dx = x + 0.5f - cx
                val dSq = dx * dx + dy * dy
                if (dSq >= rSq) continue
                val index = rowStart + x
                val value = if (dSq <= coreSq) 255 else {
                    val u = (r - sqrt(dSq)) / soft
                    (u * u * (3f - 2f * u) * 255f).roundToInt()
                }
                if (value > (alpha[index].toInt() and 0xFF)) {
                    alpha[index] = value.toByte()
                    tileDirty[tileRowStart + (x shr TileShift)] = true
                }
            }
        }
    }

    /**
     * Draws the mask's alpha over the [drawnWidth] x [drawnHeight] area at [left], [top] of [canvas], for the live
     * preview's compositing - see ImageScreen's CopyFromImageHalf. Reads [version], so a Compose draw
     * block calling this is redrawn after each stroke segment.
     */
    fun draw(canvas: Canvas, left: Float, top: Float, drawnWidth: Float, drawnHeight: Float) {
        if (isEmpty) return
        canvas.save()
        canvas.translate(left, top)
        canvas.scale(drawnWidth / width, drawnHeight / height)
        // No antialiasing: it would blend the edges shared by two tiles into visible seams.
        Paint().use { paint ->
            paint.isAntiAlias = false
            for (tile in tileImages.indices) {
                val image = tileImage(tile) ?: continue
                val x = (tile % tileColumns * TileSize).toFloat()
                val y = (tile / tileColumns * TileSize).toFloat()
                val w = image.width.toFloat()
                val h = image.height.toFloat()
                canvas.drawImageRect(image, SkiaRect.makeWH(w, h), SkiaRect.makeXYWH(x, y, w, h), SamplingMode.LINEAR, paint, true)
            }
        }
        canvas.restore()
    }

    /** The up-to-date image of [tile]. The replaced one is freed right away: what was already drawn with it keeps its own reference. */
    private fun tileImage(tile: Int): Image? {
        if (!tileDirty[tile]) return tileImages[tile]
        val x0 = tile % tileColumns * TileSize
        val y0 = tile / tileColumns * TileSize
        val w = min(TileSize, width - x0)
        val h = min(TileSize, height - y0)
        val bytes = ByteArray(w * h)
        for (row in 0 until h) alpha.copyInto(bytes, row * w, (y0 + row) * width + x0, (y0 + row) * width + x0 + w)
        val image = Image.makeRaster(ImageInfo(w, h, ColorType.ALPHA_8, ColorAlphaType.PREMUL), bytes, w)
        tileImages[tile]?.close()
        tileImages[tile] = image
        tileDirty[tile] = false
        return image
    }

    /** Single-channel 8-bit Mat of the mask at its own (reduced) resolution - see [CopyFromImage.saveCopyFromImage]. */
    internal fun toMat(): Mat {
        val mat = Mat(height, width, CvType.CV_8UC1)
        mat.put(0, 0, alpha)
        return mat
    }
}

/**
 * What was painted with one alignment of the "Copy from image" tool. The confirmed ones are its
 * restore points (see PhotoToolsState.copyLayers). The source eye is never modified, so each layer
 * can be applied, or dropped again, on its own from the original photo.
 */
class CopyLayer(val left: PointFraction, val right: PointFraction, val mask: CopyFromImageMask, val direction: CopyDirection)

/** Upper limit of PhotoToolsState.copyBrushRadius, a fraction of the eye-half's height. */
const val MaxCopyBrushRadius = 0.3f

/** Smallest brush diameter, in the photo's pixels - see [minCopyBrushRadius]. */
private const val MinCopyBrushDiameterPx = 3f

/**
 * Lower limit of PhotoToolsState.copyBrushRadius for an eye-half [eyeHeight] pixels high: a fixed size in
 * the photo's pixels (rather than a fraction like [MaxCopyBrushRadius]), for retouching fine details once zoomed in.
 */
fun minCopyBrushRadius(eyeHeight: Int): Float =
    (MinCopyBrushDiameterPx / 2f / eyeHeight.coerceAtLeast(1)).coerceAtMost(MaxCopyBrushRadius)

/**
 * "Copy from image" tool (see AlignButtonsRow's "Copy from image" submenu): repairs one eye-half by
 * painting over it with the matching area of the other eye-half. The user first clicks one matching
 * point on each eye (same as ClickAlign) - that translation is only used to line the source up with
 * the target while painting, and is NOT applied to the saved photo: [saveCopyFromImage] keeps both
 * eye-halves at their original framing and only replaces the painted pixels of the target half.
 */
object CopyFromImage {
    /**
     * Offset (fraction of the eye-half's width/height) from a target-eye position to the source-eye
     * position it copies from - the two clicked points must land on each other, so a target pixel at
     * the target's own point reads the source's point.
     */
    fun sourceOffset(direction: CopyDirection, left: PointFraction, right: PointFraction): PointFraction =
        if (direction.targetIsRight) PointFraction(left.x - right.x, left.y - right.y)
        else PointFraction(right.x - left.x, right.y - left.y)

    /**
     * Applies [layers] in order, so a later one wins where they overlap - like the live preview. Each one reads
     * its source eye from the original photo, also like the live preview, even if an earlier layer (painted
     * with the other side, see [CopyLayer.direction]) repainted that eye.
     */
    fun saveCopyFromImage(file: File, layers: List<CopyLayer>): SavedFile? {
        if (layers.all { it.mask.isEmpty }) return null
        val fullMat = AutoAlign.fileToMat(file)
        val original = if (layers.map { it.direction }.distinct().size > 1) fullMat.clone() else fullMat
        for (layer in layers) applyLayer(fullMat, original, layer)
        if (original !== fullMat) original.release()
        val saved = AutoAlign.writeAlignedResult(file, fullMat)
        fullMat.release()
        return saved
    }

    /** Replaces the area painted in [layer] in the target half of [fullMat], in place, with pixels read from [original]. */
    private fun applyLayer(fullMat: Mat, original: Mat, layer: CopyLayer) {
        val direction = layer.direction
        val w = fullMat.width()
        val h = fullMat.height()
        val halfW = w / 2
        val offset = sourceOffset(direction, layer.left, layer.right)
        val sx = (offset.x * halfW).toDouble()
        val sy = (offset.y * h).toDouble()
        val targetX = if (direction.targetIsRight) halfW else 0
        val sourceX = if (direction.targetIsRight) 0 else halfW
        val target = fullMat.submat(Rect(targetX, 0, halfW, h))
        val source = original.submat(Rect(sourceX, 0, halfW, h))

        // dst(x) = src(x + s): a forward translation by -s. Pixels with no source counterpart (shifted
        // in from outside the source eye) are excluded via the warped "valid" mask, so they keep the
        // target's own pixel instead of turning black.
        val translation = Mat(2, 3, CvType.CV_64F)
        translation.put(0, 0, 1.0, 0.0, -sx, 0.0, 1.0, -sy)
        val shiftedSource = Mat()
        Imgproc.warpAffine(source, shiftedSource, translation, Size(halfW.toDouble(), h.toDouble()), Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, Scalar.all(0.0))
        val validSrc = Mat(h, halfW, CvType.CV_32FC1, Scalar(1.0))
        val valid = Mat()
        Imgproc.warpAffine(validSrc, valid, translation, Size(halfW.toDouble(), h.toDouble()), Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, Scalar.all(0.0))
        translation.release()
        validSrc.release()

        val maskSmall = layer.mask.toMat()
        val mask8 = Mat()
        Imgproc.resize(maskSmall, mask8, Size(halfW.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
        maskSmall.release()
        val alpha = Mat()
        mask8.convertTo(alpha, CvType.CV_32F, 1.0 / 255.0)
        mask8.release()
        Core.multiply(alpha, valid, alpha)
        valid.release()
        val alpha4 = Mat()
        Core.merge(listOf(alpha, alpha, alpha, alpha), alpha4)
        alpha.release()

        // result = target + (source - target) * alpha
        val target32 = Mat()
        target.convertTo(target32, CvType.CV_32FC4)
        val source32 = Mat()
        shiftedSource.convertTo(source32, CvType.CV_32FC4)
        shiftedSource.release()
        Core.subtract(source32, target32, source32)
        Core.multiply(source32, alpha4, source32)
        Core.add(target32, source32, target32)
        source32.release()
        alpha4.release()
        target32.convertTo(target, CvType.CV_8UC4)
        target32.release()
        target.release()
        source.release()
    }
}
