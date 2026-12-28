package fr.camera3d.camera.feature_edit.videoalign

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * How the YUV values of a video are to be read. OpenCV's own conversions only know BT.601 limited range, which
 * shifts the colors of an HD video (BT.709, sometimes in full range on phones).
 */
data class VideoColors(val bt601: Boolean = false, val fullRange: Boolean = false) {

    private val kr get() = if (bt601) 0.299 else 0.2126
    private val kb get() = if (bt601) 0.114 else 0.0722
    private val yScale get() = if (fullRange) 1.0 else 219.0 / 255
    private val cScale get() = if (fullRange) 1.0 else 224.0 / 255
    private val yOffset get() = if (fullRange) 0.0 else 16.0

    /** @param i420 : 1-channel image, [height] * 3 / 2 rows: Y, then U, then V. The caller releases the result */
    fun i420ToBgr(i420: ByteArray, width: Int, height: Int): Mat {
        val ySize = width * height
        val cSize = ySize / 4
        val size = Size(width.toDouble(), height.toDouble())
        val y = Mat(height, width, CvType.CV_8UC1).apply { put(0, 0, i420, 0, ySize) }
        val u = plane(i420, ySize, cSize, width / 2, height / 2, size)
        val v = plane(i420, ySize + cSize, cSize, width / 2, height / 2, size)
        val yuv = Mat()
        Core.merge(listOf(y, u, v), yuv)
        val r = 2 * (1 - kr) / cScale
        val b = 2 * (1 - kb) / cScale
        val kg = 1 - kr - kb
        val gu = -b * kb / kg
        val gv = -r * kr / kg
        val l = 1 / yScale
        val bgr = transformed(yuv, doubleArrayOf(
            l, b, 0.0, -l * yOffset - b * 128,
            l, gu, gv, -l * yOffset - (gu + gv) * 128,
            l, 0.0, r, -l * yOffset - r * 128,
        ))
        listOf(y, u, v, yuv).forEach { it.release() }
        return bgr
    }

    private fun plane(data: ByteArray, offset: Int, length: Int, width: Int, height: Int, fullSize: Size): Mat {
        val small = Mat(height, width, CvType.CV_8UC1).apply { put(0, 0, data, offset, length) }
        val full = Mat()
        Imgproc.resize(small, full, fullSize, 0.0, 0.0, Imgproc.INTER_LINEAR)
        small.release()
        return full
    }

    /** NV12 (Y, then U and V interleaved) image of [bgr], whose size must be even, in [out] (width * height * 3 / 2 bytes). */
    fun bgrToNv12(bgr: Mat, out: ByteArray) {
        val kg = 1 - kr - kb
        val u = cScale / (2 * (1 - kb))
        val v = cScale / (2 * (1 - kr))
        val yuv = transformed(bgr, doubleArrayOf(
            yScale * kb, yScale * kg, yScale * kr, yOffset,
            u * (1 - kb), -u * kg, -u * kr, 128.0,
            -v * kb, -v * kg, v * (1 - kr), 128.0,
        ))
        val y = Mat()
        Core.extractChannel(yuv, y, 0)
        val small = Mat()
        Imgproc.resize(yuv, small, Size(bgr.cols() / 2.0, bgr.rows() / 2.0), 0.0, 0.0, Imgproc.INTER_AREA)
        val uv = Mat(small.size(), CvType.CV_8UC2)
        Core.mixChannels(listOf(small), listOf(uv), org.opencv.core.MatOfInt(1, 0, 2, 1))
        val ySize = bgr.cols() * bgr.rows()
        val chroma = ByteArray(ySize / 2)
        y.get(0, 0, out) // only fills the size of y
        uv.get(0, 0, chroma)
        chroma.copyInto(out, ySize)
        listOf(yuv, y, small, uv).forEach { it.release() }
    }

    private fun transformed(source: Mat, matrix3x4: DoubleArray): Mat {
        val m = Mat(3, 4, CvType.CV_64F).apply { put(0, 0, *matrix3x4) }
        val result = Mat()
        Core.transform(source, result, m)
        m.release()
        return result
    }
}
