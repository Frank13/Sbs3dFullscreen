package fr.camera3d.camera.feature_edit.videoalign

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.
// Only the decoder, the encoder and the file handling are
// platform-specific, behind VideoFrameReader / VideoFrameWriter (Android: MediaCodec + MediaMuxer).

import fr.camera3d.camera.feature_edit.autoalign.AutoAlignOptions
import fr.camera3d.camera.feature_edit.autoalign.DEFAULT_FOCAL_35MM
import fr.camera3d.camera.feature_edit.autoalign.NearFarDisparity
import fr.camera3d.camera.feature_edit.autoalign.SpmLoopStop
import fr.camera3d.camera.feature_edit.autoalign.computeValidCropRect
import fr.camera3d.camera.feature_edit.autoalign.multiply3x3
import fr.camera3d.camera.feature_edit.autoalign.prepareSpmPoints
import fr.camera3d.camera.feature_edit.autoalign.solveSpmAlignment
import fr.camera3d.camera.feature_edit.autoalign.windowShiftFor
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A decoded frame: 3-channel 8-bit image, and its time from the start of the file. Its receiver releases [mat]. */
class VideoFrame(val mat: Mat, val timeUs: Long)

/** Decodes the frames of one eye's video, in display order. */
interface VideoFrameReader : AutoCloseable {
    /** the next frame, null at the end of the video. Throws an IOException if the video can't be read */
    fun next(): VideoFrame?
}

/** Encodes the side-by-side video. [write] doesn't keep the image. */
interface VideoFrameWriter : AutoCloseable {
    fun write(sideBySide: Mat, timeUs: Long)
    /** completes the file; without it, [close] abandons it */
    fun finish()
}

/**
 * Makes one side-by-side video from the videos of the left and right eyes, with the same "vertical auto align" as
 * the photos (SpmAlignCore.kt): the depth isn't changed, except for the position of the stereo window.
 *
 * The crop, hence the size, is common to all the frames, see [VideoEyeLayout] for the size of the video. In [VideoAlignMode.EACH_FRAME], the alignment and the stereo
 * window follow the movements of the cameras smoothly, see [AlignmentTrack].
 *
 * Blocking and slow: to be run on a background thread, with OpenCV loaded.
 *
 * @param frameCount : approximate number of frames, for the progress only
 * @param framesPerSecond : approximate too
 * @param openLeft, openRight : called once per pass on the videos
 * @param onProgress : from 0 to 1
 * @param isCancelled : polled for each frame. [align] then throws a CancellationException
 */
class StereoVideoAligner(
    private val openLeft: () -> VideoFrameReader,
    private val openRight: () -> VideoFrameReader,
    private val openWriter: (width: Int, height: Int) -> VideoFrameWriter,
    private val frameCount: Int,
    private val framesPerSecond: Double,
    private val autoAlignOptions: AutoAlignOptions,
    private val focal35mm: Float = DEFAULT_FOCAL_35MM,
    private val onProgress: (Float) -> Unit = {},
    private val isCancelled: () -> Boolean = { false },
) {
    /** @return false if the frames couldn't be aligned (not enough matches): nothing is written */
    fun align(options: VideoAlignOptions): Boolean {
        val mode = options.mode
        val measureShare = if (mode == VideoAlignMode.EACH_FRAME) MEASURE_PROGRESS_SHARE else 0f
        val (alignments, width, height) = when (mode) {
            VideoAlignMode.FIRST_FRAME -> measureFirstFrame()
            VideoAlignMode.EACH_FRAME -> measureEachFrame(measureShare)
        } ?: return false
        val warps = alignments.map { Warp(it.left, multiply3x3(translation(-windowShift(it, width, height), 0.0), it.right)) }
        val crop = commonCrop(warps, width, height) ?: return false

        val layout = VideoEyeLayout.of(crop.width, crop.height, options)
        val eyeWidth = layout.eyeWidth
        val outHeight = layout.eyeHeight
        val leftArea = Rect(layout.imageX, layout.imageY, layout.imageWidth, layout.imageHeight)
        val rightArea = Rect(eyeWidth + layout.imageX, layout.imageY, layout.imageWidth, layout.imageHeight)
        val scaleX = layout.imageWidth / crop.width.toDouble()
        val scaleY = layout.imageHeight / crop.height.toDouble()
        // A warp only reads 4 pixels of the source for each one it writes: a much smaller image would flicker. It is then
        // made this many times larger, and averaged.
        val oversampling = Size((1 / scaleX).roundToInt().coerceAtLeast(1).toDouble(), (1 / scaleY).roundToInt().coerceAtLeast(1).toDouble())
        val toOutput = multiply3x3(
            doubleArrayOf(scaleX * oversampling.width, 0.0, 0.0, 0.0, scaleY * oversampling.height, 0.0, 0.0, 0.0, 1.0),
            translation(-crop.x.toDouble(), -crop.y.toDouble()),
        )
        openWriter(eyeWidth * 2, outHeight).use { writer ->
            val sideBySide = Mat(outHeight, eyeWidth * 2, CvType.CV_8UC3, Scalar(0.0, 0.0, 0.0)) // black bars
            try {
                var index = 0
                forEachPair { left, right, timeUs ->
                    val warp = warps[min(index, warps.lastIndex)]
                    warpInto(left, multiply3x3(toOutput, warp.left), sideBySide, leftArea, oversampling)
                    warpInto(right, multiply3x3(toOutput, warp.right), sideBySide, rightArea, oversampling)
                    writer.write(sideBySide, timeUs)
                    index++
                    report(index, measureShare, 1f)
                    true
                }
            } finally {
                sideBySide.release()
            }
            writer.finish()
        }
        return true
    }

    private data class Measures(val alignments: List<FrameAlignment>, val width: Int, val height: Int)

    /** The very same alignment as the photos. */
    private fun measureFirstFrame(): Measures? {
        var result: Measures? = null
        forEachPair { left, right, _ ->
            val work = prepareSpmPoints(left, right, focal35mm)
            solveSpmAlignment(work.points, work.width, work.height, work.focalPx)?.let {
                val alignment = toPixels(it.hLeft, it.hRight, it.nearFar.near, it.nearFar.far, work.scale, left.cols(), left.rows())
                result = Measures(listOf(alignment), left.cols(), left.rows())
            }
            false
        }
        return result
    }

    /**
     * By far the slowest part. One frame at a time on purpose: OpenCV already uses several cores for each one, and
     * measuring several frames at once made it abort the whole process.
     */
    private fun measureEachFrame(progressShare: Float): Measures? {
        var width = 0
        var height = 0
        var scale = 1.0
        var focalPx = 1.0
        val frames = ArrayList<FrameMatches?>()
        forEachPair { left, right, _ ->
            width = left.cols()
            height = left.rows()
            val work = prepareSpmPoints(left, right, focal35mm)
            scale = work.scale
            focalPx = work.focalPx
            // only used to reject the false matches, see AlignmentTrack
            frames += solveSpmAlignment(work.points, work.width, work.height, work.focalPx, ROUGH_SOLVER_STOP)?.let { solution ->
                val inliers = work.points.filterIndexed { i, _ -> solution.inliers[i] }
                val step = max(1.0, inliers.size / FrameMatches.MAX_POINTS.toDouble())
                val kept = List((inliers.size / step).toInt()) { inliers[(it * step).toInt()] }
                FrameMatches(FloatArray(kept.size * 4) { k ->
                    val point = kept[k / 4]
                    when (k % 4) { 0 -> point.xL; 1 -> point.yL; 2 -> point.xR; else -> point.yR }.toFloat()
                })
            }
            report(frames.size, 0f, progressShare)
            true
        }
        val solutions = AlignmentTrack(frames, focalPx, framesPerSecond).solve() ?: return null
        return Measures(solutions.map { toPixels(it.left, it.right, it.near, it.far, scale, width, height) }, width, height)
    }

    /** @param left, right : matrices on the centered coordinates used for the measure, [scale] times smaller than the images */
    private fun toPixels(left: DoubleArray, right: DoubleArray, near: Double, far: Double, scale: Double, width: Int, height: Int): FrameAlignment {
        val toWork = doubleArrayOf(scale, 0.0, -scale * width / 2, 0.0, scale, -scale * height / 2, 0.0, 0.0, 1.0)
        val fromWork = doubleArrayOf(1 / scale, 0.0, width / 2.0, 0.0, 1 / scale, height / 2.0, 0.0, 0.0, 1.0)
        fun convert(m: DoubleArray) = multiply3x3(fromWork, multiply3x3(m, toWork))
        return FrameAlignment(convert(left), convert(right), near / scale, far / scale)
    }

    private fun report(done: Int, from: Float, to: Float) {
        if (frameCount > 0) onProgress(from + (to - from) * (done.toFloat() / frameCount).coerceAtMost(1f))
    }

    /**
     * Calls [action] with the frames taken at the same time by both eyes, until it returns false or one video ends.
     * Both videos start on the same instant, but their frames can't be paired by number: a phone may skip one, and
     * the periods of the two phones differ a little. The time is the one of the left video, from its first frame.
     */
    private fun forEachPair(action: (left: Mat, right: Mat, timeUs: Long) -> Boolean) {
        openLeft().use { leftReader ->
            openRight().use { rightReader ->
                var right: VideoFrame? = null
                var nextRight: VideoFrame? = null
                try {
                    right = rightReader.next()
                    nextRight = rightReader.next()
                    val rightStartUs = right?.timeUs ?: return
                    var leftStartUs: Long? = null
                    while (true) {
                        if (isCancelled()) throw CancellationException("video alignment cancelled")
                        val left = leftReader.next() ?: return
                        try {
                            val timeUs = left.timeUs - (leftStartUs ?: left.timeUs.also { leftStartUs = it })
                            var current = right ?: return
                            while (true) {
                                val candidate = nextRight ?: break
                                val gap = abs(current.timeUs - rightStartUs - timeUs)
                                if (abs(candidate.timeUs - rightStartUs - timeUs) >= gap) break
                                current.mat.release()
                                current = candidate
                                right = candidate
                                nextRight = null
                                nextRight = rightReader.next()
                            }
                            // the right video ended before the left one
                            if (nextRight == null && timeUs - (current.timeUs - rightStartUs) > MAX_PAIR_GAP_US) return
                            if (!withSameSize(left.mat, current.mat) { l, r -> action(l, r, timeUs) }) return
                        } finally {
                            left.mat.release()
                        }
                    }
                } finally {
                    right?.mat?.release()
                    nextRight?.mat?.release()
                }
            }
        }
    }

    /** the phones may not support the same video size: same rule as for the first frames photo */
    private fun withSameSize(left: Mat, right: Mat, action: (Mat, Mat) -> Boolean): Boolean {
        if (left.size() == right.size()) return action(left, right)
        val size = Size(min(left.cols(), right.cols()).toDouble(), min(left.rows(), right.rows()).toDouble())
        val smallLeft = Mat()
        val smallRight = Mat()
        try {
            Imgproc.resize(left, smallLeft, size, 0.0, 0.0, Imgproc.INTER_AREA)
            Imgproc.resize(right, smallRight, size, 0.0, 0.0, Imgproc.INTER_AREA)
            return action(smallLeft, smallRight)
        } finally {
            smallLeft.release()
            smallRight.release()
        }
    }

    /** Horizontal shift of the right eye that places the stereo window, as for the photos. */
    private fun windowShift(alignment: FrameAlignment, width: Int, height: Int): Double =
        windowShiftFor(NearFarDisparity(alignment.near, alignment.far, 0), width.toDouble(), height.toDouble(), autoAlignOptions)

    /** @param matrix : to an image [oversampling] times larger than [area] */
    private fun warpInto(source: Mat, matrix: DoubleArray, sideBySide: Mat, area: Rect, oversampling: Size) {
        val m = matOf(matrix)
        val target = Mat(sideBySide, area) // same size and type as the result: OpenCV writes in place
        val size = Size(area.width * oversampling.width, area.height * oversampling.height)
        if (size == target.size()) {
            Imgproc.warpPerspective(source, target, m, size, Imgproc.INTER_LINEAR)
        } else {
            val large = Mat()
            Imgproc.warpPerspective(source, large, m, size, Imgproc.INTER_LINEAR)
            Imgproc.resize(large, target, target.size(), 0.0, 0.0, Imgproc.INTER_AREA)
            large.release()
        }
        target.release()
        m.release()
    }

    private companion object {
        /** share of the progress bar for the first pass of EACH_FRAME, much slower than the encoding */
        const val MEASURE_PROGRESS_SHARE = 0.85f
        const val MAX_PAIR_GAP_US = 100_000L
        val ROUGH_SOLVER_STOP = SpmLoopStop(maxLoops = 2)
    }
}

/**
 * Alignment of a pair of frames: 3x3 matrices from the pixels of each image to the aligned pixels, and disparities of
 * the nearest and farthest points once aligned, in pixels.
 */
private class FrameAlignment(val left: DoubleArray, val right: DoubleArray, val near: Double, val far: Double)

private class Warp(val left: DoubleArray, val right: DoubleArray)

/** Area covered by both images in all the frames, null if there is none. */
private fun commonCrop(warps: List<Warp>, width: Int, height: Int): Rect? {
    var x0 = 0
    var y0 = 0
    var x1 = width
    var y1 = height
    for (matrix in warps.asSequence().flatMap { sequenceOf(it.left, it.right) }) {
        val m = matOf(matrix)
        val valid = computeValidCropRect(m, width.toDouble(), height.toDouble())
        m.release()
        if (valid == null) return null
        x0 = max(x0, valid.x + 1) // rounded down by computeValidCropRect
        y0 = max(y0, valid.y + 1)
        x1 = min(x1, valid.x + valid.width)
        y1 = min(y1, valid.y + valid.height)
    }
    return if (x1 - x0 >= 2 && y1 - y0 >= 2) Rect(x0, y0, x1 - x0, y1 - y0) else null
}

private fun matOf(matrix: DoubleArray) = Mat(3, 3, CvType.CV_64F).apply { put(0, 0, *matrix) }

private fun translation(tx: Double, ty: Double) = doubleArrayOf(1.0, 0.0, tx, 0.0, 1.0, ty, 0.0, 0.0, 1.0)
