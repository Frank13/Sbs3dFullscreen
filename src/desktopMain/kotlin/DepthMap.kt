import androidx.compose.ui.graphics.ImageBitmap
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.stereo.Stereo
import org.opencv.stereo.StereoSGBM
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Depth map of a side-by-side photo, shown in place of it (the D key in ImageScreen). */
object DepthMap {
    /** Size the maps are computed at, for one eye at its real proportions. */
    private const val MaxWidth = 1200
    private const val MaxHeight = 1200
    private const val MinSize = 32

    /** Largest disparity looked for, both in front of and behind the screen, as a fraction of the eye's width. */
    private const val MaxDisparity = 0.20
    private const val BlockSize = 5

    /** How far apart (px) the left-to-right and right-to-left results may be. */
    private const val MaxDisagreement = 1.5f

    /** Gray levels (0..255) around a pixel: below, it is a flat area, where any match would be a guess. */
    private const val MinContrast = 1.0
    private const val ContrastWindow = 15.0

    /** Spots up to this fraction of the map are removed: most of them are errors. */
    private const val MaxRemovedSpot = 0.0005

    /** Largest difference (px) between two neighbors of the same spot. */
    private const val SpotMaxStep = 2

    /** Holes up to this fraction of the map are filled. */
    private const val MaxFilledHole = 0.0005

    /** The farthest gray: lighter than the black of the areas without a match. */
    private const val FarGray = 40
    private const val NearGray = 255

    /** Below this share of matched pixels, the photo is probably not aligned (or has little texture). */
    private const val MinMatchedFraction = 0.3

    /** Thickness of the edges of the photo in [edgeDisparities], as a fraction of the eye's width. */
    private const val EdgeThickness = 0.01

    /** Share of an edge that must be at least as near as its minimum disparity, so that a few wrong matches don't make it. */
    private const val MinEdgeFraction = 0.01

    /**
     * A point only counts in [edgeDisparities] if at least [MinSupport] of the square around it, [SupportSquare] of the height
     * of the photo wide, has about its disparity: the thin lines are mostly errors.
     */
    private const val SupportSquare = 0.03
    private const val MinSupport = 0.4

    /** "About the same disparity", as a fraction of the eye's width. */
    private const val SupportTolerance = 0.0025

    /** A minimum disparity (xR - xL, in % of the eye's width), and a point of each eye's photo that has it. */
    class EdgeMinimum(val percent: Double, val left: PointFraction, val right: PointFraction)

    /**
     * Minimum disparities along the edges of the photo, so of what is the nearest there. Null where too little is matched.
     * @param others top, left and right edges
     */
    class EdgeDisparities(val bottom: EdgeMinimum?, val others: EdgeMinimum?)

    /**
     * @param bitmap gray map of each eye, side by side, with the proportions of the photo: light = near, black = no match
     * @param reliable false if too little of the photo could be matched
     */
    class Result internal constructor(
        val bitmap: ImageBitmap,
        val reliable: Boolean,
        val edges: EdgeDisparities,
        private val left: FloatArray,
        private val width: Int,
    ) {
        /** xR - xL at a [point] of the left eye, in % of the eye's width; null where the map is black. */
        fun disparityPercentAt(point: PointFraction): Double? {
            val height = left.size / width
            val x = (point.x * width).toInt().coerceIn(0, width - 1)
            val y = (point.y * height).toInt().coerceIn(0, height - 1)
            return left[y * width + x].takeUnless { it.isNaN() }?.let { -it * 100.0 / width }
        }
    }

    /** One eye: xL - xR of each pixel, NaN without a match. */
    internal class Disparities(val values: FloatArray, val width: Int, val height: Int)

    /**
     * Slow (a second or so). [checkActive] is called between the steps, and throws to stop there.
     * @param halfWidth each eye is squeezed to half its width in [photo]
     * @return null if the photo is too small
     */
    fun compute(photo: ImageBitmap, halfWidth: Boolean, checkActive: () -> Unit = {}): Result? {
        val eyeWidth = photo.width / 2
        val eyeHeight = photo.height
        if (eyeWidth < MinSize || eyeHeight < MinSize) return null
        AutoAlign.ensureOpenCvLoaded()
        val realWidth = eyeWidth * (if (halfWidth) 2 else 1)
        val scale = minOf(1.0, MaxWidth.toDouble() / realWidth, MaxHeight.toDouble() / eyeHeight)
        val size = Size((realWidth * scale).roundToInt().coerceAtLeast(1).toDouble(), (eyeHeight * scale).roundToInt().coerceAtLeast(1).toDouble())

        val mats = mutableListOf<Mat>()
        fun Mat.tracked() = also { mats += it }
        try {
            val leftGray = scaledGray(photo, rightEye = false, size).tracked()
            val unshiftedRight = scaledGray(photo, rightEye = true, size).tracked()
            checkActive()
            // SGBM only compares identical rows: level the two eyes first.
            val verticalShift = PointDisparity.verticalShift(leftGray, unshiftedRight) ?: PointDisparity.VerticalShift(0.0, 0.0, 0.0)
            val rightGray = leveled(unshiftedRight, verticalShift).tracked()
            checkActive()
            val rawLeft = disparities(leftGray, rightGray)
            checkActive()
            // SGBM only gives the map of its first image, looking for its points to the left: mirrored, the right eye
            // can be that image, with the same sign.
            val leftFlipped = Mat().tracked()
            val rightFlipped = Mat().tracked()
            Core.flip(leftGray, leftFlipped, 1)
            Core.flip(rightGray, rightFlipped, 1)
            val rawRight = mirrored(disparities(rightFlipped, leftFlipped))
            removeRowsOutside(rawRight, verticalShift)
            checkActive()

            val left = agreeing(rawLeft, rawRight, towardsOther = -1)
            val levelRight = agreeing(rawRight, rawLeft, towardsOther = 1)
            removeFlatAreas(left, leftGray)
            removeFlatAreas(levelRight, rightGray)
            // Back to where the right eye's photo is.
            val right = unleveled(levelRight, verticalShift)
            // Here, and not only in SGBM: agreeing and removeFlatAreas cut larger wrong areas into small spots.
            removeSmallSpots(left)
            removeSmallSpots(right)
            val matched = (left.values.count { !it.isNaN() } + right.values.count { !it.isNaN() }).toDouble() / (left.values.size * 2)
            fillSmallHoles(left)
            fillSmallHoles(right)
            checkActive()

            // The same scale for both eyes, without the few extreme (often wrong) values.
            val sorted = FloatArray(left.values.size + right.values.size).let { all ->
                var n = 0
                for (v in left.values) if (!v.isNaN()) all[n++] = v
                for (v in right.values) if (!v.isNaN()) all[n++] = v
                all.copyOf(n).apply { sort() }
            }
            val far = if (sorted.isEmpty()) 0f else sorted[((sorted.size - 1) * 0.02).toInt()]
            val near = if (sorted.isEmpty()) 0f else sorted[((sorted.size - 1) * 0.98).toInt()]
            val eyes = listOf(left, right).map { grayMap(it, far, near).tracked() }
            val sbs = Mat().tracked()
            Core.hconcat(eyes, sbs)
            if (halfWidth) Imgproc.resize(sbs, sbs, Size(size.width, size.height), 0.0, 0.0, Imgproc.INTER_NEAREST)
            return Result(AutoAlign.matToImageBitmap(sbs), reliable = matched >= MinMatchedFraction, edgeDisparities(left, right, verticalShift), left.values, left.width)
        } finally {
            mats.forEach { it.release() }
        }
    }

    /**
     * Both eyes are needed: what is in front of the screen at the left edge of the right eye is farther from the edge in the
     * left eye, whose own edge shows what the right eye doesn't see. The opposite at the right edge.
     */
    internal fun edgeDisparities(left: Disparities, right: Disparities, shift: PointDisparity.VerticalShift): EdgeDisparities {
        val width = left.width
        val height = left.height
        val thickness = (width * EdgeThickness).roundToInt().coerceIn(1, minOf(width, height))

        val square = (height * SupportSquare).roundToInt().coerceIn(1, minOf(width, height))
        val tolerance = maxOf(2.0, width * SupportTolerance)

        // At the edges of the photo, the square is moved inside rather than cut, or a thin line along the edge would fill it.
        fun isSupported(map: Disparities, index: Int): Boolean {
            val firstX = (index % width - square / 2).coerceIn(0, width - square)
            val firstY = (index / width - square / 2).coerceIn(0, height - square)
            var similar = 0
            for (y in firstY until firstY + square) for (x in firstX until firstX + square) {
                if (abs(map.values[y * width + x] - map.values[index]) <= tolerance) similar++ // never for a NaN
            }
            return similar >= square * square * MinSupport
        }

        fun point(x: Double, y: Double) =
            PointFraction(((x + 0.5) / width).toFloat().coerceIn(0f, 1f), ((y + 0.5) / height).toFloat().coerceIn(0f, 1f))

        fun minimum(rightEye: Boolean, columns: IntRange, rows: IntRange): EdgeMinimum? {
            val map = if (rightEye) right else left
            val needed = (columns.count() * rows.count() * MinEdgeFraction).roundToInt().coerceAtLeast(1)
            val matched = rows.flatMap { y -> columns.map { x -> y * width + x } }.filter { !map.values[it].isNaN() }
            // The values are xL - xR: the largest is the nearest.
            val nearest = matched.sortedByDescending { map.values[it] }.asSequence()
                .filter { isSupported(map, it) }.drop(needed - 1).firstOrNull()?.let { map.values[it] } ?: return null
            // Several points usually have it: the middle one.
            val places = matched.filter { map.values[it] == nearest && isSupported(map, it) }
            val x = (places[places.size / 2] % width).toDouble()
            val y = (places[places.size / 2] / width).toDouble()
            val percent = -nearest * 100.0 / width
            // The same point in the other eye, see PointDisparity.VerticalShift.
            return if (rightEye) EdgeMinimum(percent, point(x + nearest, (y - shift.offset - shift.perX * x) / (1 + shift.perY)), point(x, y))
            else EdgeMinimum(percent, point(x, y), point(x - nearest, y + shift.at(x - nearest, y)))
        }
        fun minimum(columns: IntRange, rows: IntRange) =
            listOfNotNull(minimum(rightEye = false, columns, rows), minimum(rightEye = true, columns, rows)).minByOrNull { it.percent }

        val allColumns = 0 until width
        val allRows = 0 until height
        return EdgeDisparities(
            bottom = minimum(allColumns, height - thickness until height),
            others = listOfNotNull(
                minimum(allColumns, 0 until thickness),
                minimum(0 until thickness, allRows),
                minimum(width - thickness until width, allRows),
            ).minByOrNull { it.percent },
        )
    }

    /** One eye in gray, resized. Read by bands: a whole photo as an IntArray could take 200 MB. */
    internal fun scaledGray(photo: ImageBitmap, rightEye: Boolean, size: Size): Mat {
        val eyeWidth = photo.width / 2
        val full = Mat(photo.height, eyeWidth, CvType.CV_8UC1)
        try {
            for (top in 0 until photo.height step 256) {
                val region = Rect(0, top, eyeWidth, minOf(256, photo.height - top))
                val band = PointDisparity.grayRegion(photo, rightEye, region)
                val target = full.submat(region)
                band.copyTo(target)
                target.release()
                band.release()
            }
            return Mat().also { Imgproc.resize(full, it, size, 0.0, 0.0, Imgproc.INTER_AREA) }
        } finally {
            full.release()
        }
    }

    /** The right eye's [image] with its points on the rows of the left one. Only moved vertically: the disparities stay as seen. */
    private fun leveled(image: Mat, shift: PointDisparity.VerticalShift): Mat {
        val matrix = Mat(2, 3, CvType.CV_64F)
        try {
            matrix.put(0, 0, 1.0, 0.0, 0.0, shift.perX, 1 + shift.perY, shift.offset)
            return Mat().also {
                Imgproc.warpAffine(image, it, matrix, image.size(), Imgproc.INTER_LINEAR or Imgproc.WARP_INVERSE_MAP, Core.BORDER_REPLICATE)
            }
        } finally {
            matrix.release()
        }
    }

    /** Inverse of [leveled], for a map. */
    private fun unleveled(map: Disparities, shift: PointDisparity.VerticalShift) = Disparities(
        FloatArray(map.values.size) { i ->
            val x = i % map.width
            val y = ((i / map.width - shift.offset - shift.perX * x) / (1 + shift.perY)).roundToInt()
            if (y in 0 until map.height) map.values[y * map.width + x] else Float.NaN
        },
        map.width, map.height,
    )

    /** Removes from the [leveled] right eye's [map] the rows that aren't in its photo: [leveled] repeated its top or bottom row there. */
    private fun removeRowsOutside(map: Disparities, shift: PointDisparity.VerticalShift) {
        for (i in map.values.indices) {
            val y = i / map.width
            if ((y + shift.at((i % map.width).toDouble(), y.toDouble())).roundToInt() !in 0 until map.height) map.values[i] = Float.NaN
        }
    }

    private fun disparities(reference: Mat, other: Mat): Disparities {
        val width = reference.cols()
        val height = reference.rows()
        // SGBM wants a multiple of 16.
        val reach = ceil(width * MaxDisparity / 8).toInt() * 8
        val mats = mutableListOf<Mat>()
        try {
            // SGBM leaves out the columns whose whole search range isn't in the image: extend them.
            val (paddedReference, paddedOther) = listOf(reference, other).map { eye ->
                Mat().also {
                    mats += it
                    Core.copyMakeBorder(eye, it, 0, 0, reach, reach, Core.BORDER_REPLICATE)
                }
            }
            val sgbm = StereoSGBM.create(
                -reach, reach * 2, BlockSize, 8 * BlockSize * BlockSize, 32 * BlockSize * BlockSize,
                -1, 31, 5, 150, 2, StereoSGBM.MODE_SGBM_3WAY,
            )
            val result = Mat().also { mats += it }
            sgbm.compute(paddedReference, paddedOther, result)
            val raw = ShortArray(result.cols() * height)
            result.get(0, 0, raw)
            val unmatched = -reach * 16 // and below
            val values = FloatArray(width * height) { i ->
                val v = raw[i / width * result.cols() + reach + i % width].toInt()
                if (v < unmatched) Float.NaN else v / 16f
            }
            return Disparities(values, width, height)
        } finally {
            mats.forEach { it.release() }
        }
    }

    private fun mirrored(map: Disparities) = Disparities(
        FloatArray(map.values.size) { i -> map.values[i / map.width * map.width + map.width - 1 - i % map.width] }, map.width, map.height,
    )

    /** [map] without the points the other eye's map sends elsewhere: most of them are hidden in one eye. */
    private fun agreeing(map: Disparities, other: Disparities, towardsOther: Int) = Disparities(
        FloatArray(map.values.size) { i ->
            val value = map.values[i]
            if (value.isNaN()) return@FloatArray Float.NaN
            val x = i % map.width + (towardsOther * value).roundToInt()
            val back = if (x in 0 until map.width) other.values[i / map.width * map.width + x] else Float.NaN
            if (!back.isNaN() && abs(back - value) <= MaxDisagreement) value else Float.NaN
        },
        map.width, map.height,
    )

    private fun removeFlatAreas(map: Disparities, gray: Mat) {
        val mats = List(4) { Mat() }
        try {
            val (values, mean, squares, meanSquares) = mats
            val window = Size(ContrastWindow, ContrastWindow)
            gray.convertTo(values, CvType.CV_32F)
            Core.multiply(values, values, squares)
            Imgproc.blur(values, mean, window)
            Imgproc.blur(squares, meanSquares, window)
            val means = FloatArray(map.values.size).also { mean.get(0, 0, it) }
            val meansOfSquares = FloatArray(map.values.size).also { meanSquares.get(0, 0, it) }
            for (i in map.values.indices) {
                if (meansOfSquares[i] - means[i] * means[i] < MinContrast * MinContrast) map.values[i] = Float.NaN
            }
        } finally {
            mats.forEach { it.release() }
        }
    }

    internal fun removeSmallSpots(map: Disparities) {
        val removed = Short.MIN_VALUE
        val values = ShortArray(map.values.size) { i -> map.values[i].let { if (it.isNaN()) removed else (it * 16).roundToInt().toShort() } }
        val mat = Mat(map.height, map.width, CvType.CV_16SC1)
        try {
            mat.put(0, 0, values)
            Stereo.filterSpeckles(mat, removed.toDouble(), (map.values.size * MaxRemovedSpot).toInt(), SpotMaxStep * 16.0)
            mat.get(0, 0, values)
            for (i in values.indices) if (values[i] == removed) map.values[i] = Float.NaN
        } finally {
            mat.release()
        }
    }

    /** Each row of a small hole gets the farther of the depths at its two ends: what is hidden is behind. */
    private fun fillSmallHoles(map: Disparities) {
        val width = map.width
        val mats = List(4) { Mat() }
        try {
            val (holes, labels, stats, centers) = mats
            holes.create(map.height, width, CvType.CV_8UC1)
            holes.put(0, 0, ByteArray(map.values.size) { if (map.values[it].isNaN()) 1 else 0 })
            val count = Imgproc.connectedComponentsWithStats(holes, labels, stats, centers, 4, CvType.CV_32S)
            val maxArea = map.values.size * MaxFilledHole
            val small = BooleanArray(count) { it != 0 && stats.get(it, Imgproc.CC_STAT_AREA)[0] <= maxArea }
            val labelOf = IntArray(map.values.size).also { labels.get(0, 0, it) }
            for (y in 0 until map.height) {
                var x = 0
                while (x < width) {
                    val start = y * width + x
                    if (!small[labelOf[start]]) { x++; continue }
                    var end = x
                    while (end < width && small[labelOf[y * width + end]]) end++
                    val before = if (x > 0) map.values[start - 1] else Float.NaN
                    val after = if (end < width) map.values[y * width + end] else Float.NaN
                    val value = if (before.isNaN()) after else if (after.isNaN()) before else minOf(before, after)
                    map.values.fill(value, start, y * width + end)
                    x = end
                }
            }
        } finally {
            mats.forEach { it.release() }
        }
    }

    private fun grayMap(map: Disparities, far: Float, near: Float): Mat {
        val range = maxOf(near - far, 1f) // a flat scene isn't stretched to its noise
        val gray = ByteArray(map.values.size) { i ->
            val value = map.values[i]
            if (value.isNaN()) 0 else (FarGray + (NearGray - FarGray) * ((value - far) / range).coerceIn(0f, 1f)).roundToInt().toByte()
        }
        return Mat(map.height, map.width, CvType.CV_8UC1).also { it.put(0, 0, gray) }
    }
}
