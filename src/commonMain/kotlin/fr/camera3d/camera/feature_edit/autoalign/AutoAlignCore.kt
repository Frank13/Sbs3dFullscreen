package fr.camera3d.camera.feature_edit.autoalign

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import org.opencv.core.*
import org.opencv.core.MatOfKeyPoint
import org.opencv.imgproc.Imgproc
import org.opencv.features.ORB
import org.opencv.features.SIFT
import org.opencv.features.DescriptorMatcher
import org.opencv.geometry.Geometry
import java.util.ArrayList
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Mat-in/Mat-out core of the stereo auto-align algorithms (autoAlign2d / autoAlignHomography).
 * Platform-specific Bitmap/BufferedImage <-> Mat conversion and OpenCV native loading stay in
 * each platform's own wrapper; this file only ever touches org.opencv.* types.
 */

/**
 * Detects keypoints and descriptors for a color (RGBA) left/right Mat pair.
 * Uses ORB (binary descriptors) by default, or OpenCV 5's SIFT (float descriptors) when
 * [useNewOpenCv5] is true — SIFT is more distinctive on low-texture/repetitive stereo scenes,
 * at the cost of extra CPU time.
 */
fun detectFeaturesFromColorMats(leftMat: Mat, rightMat: Mat, useNewOpenCv5: Boolean = false): Pair<Pair<MatOfKeyPoint, Mat>, Pair<MatOfKeyPoint, Mat>> {
    val grayLeft = Mat()
    val grayRight = Mat()
    Imgproc.cvtColor(leftMat, grayLeft, Imgproc.COLOR_RGBA2GRAY)
    Imgproc.cvtColor(rightMat, grayRight, Imgproc.COLOR_RGBA2GRAY)

    val detector = if (useNewOpenCv5) SIFT.create(5000) else ORB.create(5000)

    val kp1 = MatOfKeyPoint()
    val des1 = Mat()
    detector.detectAndCompute(grayLeft, Mat(), kp1, des1)

    val kp2 = MatOfKeyPoint()
    val des2 = Mat()
    detector.detectAndCompute(grayRight, Mat(), kp2, des2)

    grayLeft.release()
    grayRight.release()

    return Pair(Pair(kp1, des1), Pair(kp2, des2))
}

/**
 * Estimates the alignment matrix between image 1 and 2
 * using keypoint descriptors using planar operations: rotation, scale & translation.
 * @param kp1: Keypoints for image 1
 * @param des1: Descriptors for image 1
 * @param kp2: Keypoints for image 2
 * @param des2: Descriptors for image 2
 * @param useNewOpenCv5: when true, matches SIFT's float descriptors (FLANN, L2 norm) instead of ORB's (Hamming).
 * The affine fit always uses RANSAC (estimateAffinePartial2D does not support USAC methods)
 * @param inlierPairs if not null, receives the RANSAC inlier matches (image 1 point, image 2 point) in pixels,
 * e.g. for [nearFarAfterTransforms]
 * @return M: 3x3 transformation matrix
 */
fun estimateMatrix(kp1: MatOfKeyPoint, des1: Mat, kp2: MatOfKeyPoint, des2: Mat, useNewOpenCv5: Boolean = false,
                   inlierPairs: MutableList<Pair<Pair<Double, Double>, Pair<Double, Double>>>? = null): Mat? {
    // 1. Match descriptors: Brute Force L2 for SIFT's float descriptors, Hamming for ORB's binary ones
    val matcher = DescriptorMatcher.create(if (useNewOpenCv5) DescriptorMatcher.FLANNBASED else DescriptorMatcher.BRUTEFORCE_HAMMING)
    val matches = MatOfDMatch()
    matcher.match(des1, des2, matches)

    // 2. Sort matches by distance and take top 200
    val matchesList = matches.toList()
    val sortedMatches = matchesList.sortedBy { it.distance }
    val goodMatches = if (sortedMatches.size > 200) sortedMatches.take(200) else sortedMatches

    if (goodMatches.size < 4) {
        return null
    }

    // 3. Extract matched points
    val listOfKp1 = kp1.toList()
    val listOfKp2 = kp2.toList()

    val pts1List = ArrayList<Point>()
    val pts2List = ArrayList<Point>()

    for (match in goodMatches) {
        pts1List.add(listOfKp1[match.queryIdx].pt)
        pts2List.add(listOfKp2[match.trainIdx].pt)
    }

    val pts1 = MatOfPoint2f()
    val pts2 = MatOfPoint2f()
    pts1.fromList(pts1List)
    pts2.fromList(pts2List)

    // 4. Estimate affine transform (4 degrees of freedom: translation, rotation, scale)
    // estimateAffinePartial2D only supports RANSAC/LMEDS: USAC_* methods throw "Unknown or unsupported
    // robust estimation method", so RANSAC is used even when useNewOpenCv5 (SIFT + FLANN) is on.
    val inliers = Mat()
    val m = Geometry.estimateAffinePartial2D(pts2, pts1, inliers, Geometry.RANSAC)
    if (inlierPairs != null) collectInlierPairs(pts1List, pts2List, inliers, inlierPairs)

    // Clean up
    pts1.release()
    pts2.release()
    inliers.release()

    // If estimation failed, M will be empty
    if (m.empty()) {
        m.release()
        return null
    }

    return m
}

/** Adds to [out] the matches (image 1 point, image 2 point) whose RANSAC [mask] entry is set. */
private fun collectInlierPairs(pts1List: List<Point>, pts2List: List<Point>, mask: Mat,
                               out: MutableList<Pair<Pair<Double, Double>, Pair<Double, Double>>>) {
    if (mask.empty()) return
    for (i in pts1List.indices) {
        if (mask.get(i, 0)[0] != 0.0) {
            out.add(Pair(Pair(pts1List[i].x, pts1List[i].y), Pair(pts2List[i].x, pts2List[i].y)))
        }
    }
}

/**
 * Matches the left ([kp1]/[des1]) and right ([kp2]/[des2]) features and estimates the full
 * homography mapping the right image into the left image's coordinate system.
 * Releases kp1/des1/kp2/des2. The caller owns (and must release) the result.
 * @param useNewOpenCv5 SIFT descriptors (FLANN) + USAC_MAGSAC instead of ORB (Hamming) + RANSAC
 * @param inlierPairs if not null, receives the inlier matches (left point, right point) in pixels,
 * e.g. for [nearFarAfterHomography]
 * @return the 3x3 homography (right -> left), or null if not enough features were found
 */
fun findRightToLeftHomographyFromFeatures(kp1: MatOfKeyPoint, des1: Mat, kp2: MatOfKeyPoint, des2: Mat, useNewOpenCv5: Boolean = false,
                                          inlierPairs: MutableList<Pair<Pair<Double, Double>, Pair<Double, Double>>>? = null): Mat? {
    if (des1.empty() || des2.empty()) {
        kp1.release(); des1.release(); kp2.release(); des2.release()
        return null
    }

    val matcher = DescriptorMatcher.create(if (useNewOpenCv5) DescriptorMatcher.FLANNBASED else DescriptorMatcher.BRUTEFORCE_HAMMING)
    val matches = MatOfDMatch()
    matcher.match(des1, des2, matches)
    val goodMatches = matches.toList().sortedBy { it.distance }.let {
        if (it.size > 200) it.take(200) else it
    }
    matches.release()

    if (goodMatches.size < 4) {
        kp1.release(); des1.release(); kp2.release(); des2.release()
        return null
    }

    val listKp1 = kp1.toList()
    val listKp2 = kp2.toList()
    val pts1List = ArrayList<Point>()
    val pts2List = ArrayList<Point>()
    for (m in goodMatches) {
        pts1List.add(listKp1[m.queryIdx].pt)
        pts2List.add(listKp2[m.trainIdx].pt)
    }
    kp1.release(); des1.release(); kp2.release(); des2.release()

    val pts1 = MatOfPoint2f().apply { fromList(pts1List) }
    val pts2 = MatOfPoint2f().apply { fromList(pts2List) }
    // H maps right -> left coordinate system
    // 3.0 = default reprojection threshold of the 3-argument overload
    val mask = Mat()
    val H = Geometry.findHomography(pts2, pts1, if (useNewOpenCv5) Geometry.USAC_MAGSAC else Geometry.RANSAC, 3.0, mask)
    pts1.release(); pts2.release()
    if (inlierPairs != null) collectInlierPairs(pts1List, pts2List, mask, inlierPairs)
    mask.release()

    if (H == null || H.empty()) {
        H?.release()
        return null
    }
    return H
}

/**
 * Geometry of the zoom + rotation alignment (autoAlign2d): the bigger image (left if [applyToLeft]) is
 * reduced and rotated around its center by [rotationMatrix] (2x3 row-major, as for warpAffine), then
 * cropped to [transformedCrop]; the other image is cropped to [otherCrop], same size, centered.
 */
class ZoomRotationCrop(
    val applyToLeft: Boolean,
    val rotationMatrix: DoubleArray,
    val transformedCrop: Rect,
    val otherCrop: Rect,
) {
    /** Width of each aligned output image, in pixels. */
    val outWidth: Int get() = transformedCrop.width

    /** [rotationMatrix] as a 2x3 CV_64F Mat for warpAffine. The caller must release it. */
    fun rotationMat(): Mat = Mat(2, 3, CvType.CV_64F).apply { put(0, 0, *rotationMatrix) }

    private val transformedToOut: DoubleArray get() = doubleArrayOf(
        rotationMatrix[0], rotationMatrix[1], rotationMatrix[2] - transformedCrop.x,
        rotationMatrix[3], rotationMatrix[4], rotationMatrix[5] - transformedCrop.y,
        0.0, 0.0, 1.0,
    )
    private val otherToOut: DoubleArray get() =
        doubleArrayOf(1.0, 0.0, -otherCrop.x.toDouble(), 0.0, 1.0, -otherCrop.y.toDouble(), 0.0, 0.0, 1.0)

    /** 3x3 row-major matrices mapping the left / right original pixels to the output pixels (for [nearFarAfterTransforms]). */
    val leftToOut: DoubleArray get() = if (applyToLeft) transformedToOut else otherToOut
    val rightToOut: DoubleArray get() = if (applyToLeft) otherToOut else transformedToOut
}

/**
 * Computes the [ZoomRotationCrop] that aligns a left / right pair by reducing the bigger one and cropping the other.
 * The matrix M (right->left) has scale s and rotation theta:
 *   - scale >= 1: left is bigger -> apply (1/scale, -rotation) to left
 *   - scale < 1:  right is bigger -> apply (scale, rotation) to right
 * Both outputs are cropped to the largest valid axis-aligned rectangle.
 * @param scale scale factor from estimateAffinePartial2D (right->left transform)
 * @param rotation rotation angle in degrees from the transform
 */
fun computeZoomRotationCrop(leftWidth: Int, leftHeight: Int, rightWidth: Int, rightHeight: Int,
                            scale: Float, rotation: Float): ZoomRotationCrop {
    val applyToLeft = scale >= 1f
    val reduceFactor = if (applyToLeft) 1.0 / scale.toDouble() else scale.toDouble()
    val angle = if (applyToLeft) -rotation.toDouble() else rotation.toDouble()

    val srcWidth = if (applyToLeft) leftWidth else rightWidth
    val srcHeight = if (applyToLeft) leftHeight else rightHeight
    val w = srcWidth.toDouble()
    val h = srcHeight.toDouble()

    // Rotation + scale around center
    val rotMat = Geometry.getRotationMatrix2D(Point(w / 2, h / 2), angle, reduceFactor)
    val rot = DoubleArray(6).also { rotMat.get(0, 0, it) }
    rotMat.release()

    // Largest axis-aligned inscribed rectangle in the rotated content.
    // For content of size (W*reduceFactor) x (H*reduceFactor) rotated by |angle|:
    //   cropW = reduceFactor * (W * cosT - H * sinT) / cos(2T)
    //   cropH = reduceFactor * (H * cosT - W * sinT) / cos(2T)
    val thetaRad = abs(Math.toRadians(angle))
    val cosT = cos(thetaRad)
    val sinT = sin(thetaRad)
    val cos2T = cos(2 * thetaRad)

    val cropW: Int
    val cropH: Int
    if (cos2T > 0.001 &&
        reduceFactor * (w * cosT - h * sinT) / cos2T > 0 &&
        reduceFactor * (h * cosT - w * sinT) / cos2T > 0) {
        cropW = (reduceFactor * (w * cosT - h * sinT) / cos2T).toInt()
        cropH = (reduceFactor * (h * cosT - w * sinT) / cos2T).toInt()
    } else {
        // Fallback: use the largest inscribed square for large rotation angles
        val r = reduceFactor * minOf(w, h) / sqrt(2.0)
        cropW = r.toInt()
        cropH = r.toInt()
    }

    // Crop of the transformed image: the valid center region
    val cropX = ((w - cropW) / 2).toInt().coerceAtLeast(0)
    val cropY = ((h - cropH) / 2).toInt().coerceAtLeast(0)
    val finalCropW = minOf(cropW, srcWidth - cropX).coerceAtLeast(1)
    val finalCropH = minOf(cropH, srcHeight - cropY).coerceAtLeast(1)

    // Crop of the other (untransformed) image: same dimensions, from center
    val otherWidth = if (applyToLeft) rightWidth else leftWidth
    val otherHeight = if (applyToLeft) rightHeight else leftHeight
    val otherCropX = ((otherWidth - finalCropW) / 2).coerceAtLeast(0)
    val otherCropY = ((otherHeight - finalCropH) / 2).coerceAtLeast(0)

    return ZoomRotationCrop(
        applyToLeft = applyToLeft,
        rotationMatrix = rot,
        transformedCrop = Rect(cropX, cropY, finalCropW, finalCropH),
        otherCrop = Rect(otherCropX, otherCropY, finalCropW, finalCropH),
    )
}

fun extractParametersFromMatrix(transformationMatrix: Mat): Pair<Float, Float> {
    val m00 = transformationMatrix.get(0, 0)[0]
    val m10 = transformationMatrix.get(1, 0)[0]

    // Calculate scale: sqrt(a^2 + b^2)
    val scale = sqrt(m00.pow(2.0) + m10.pow(2.0)).toFloat()

    // Calculate rotation in degrees: atan2(sin_component, cos_component)
    val rotation = Math.toDegrees(atan2(m10, m00)).toFloat()
    return Pair(scale, rotation)
}

/**
 * Computes the largest axis-aligned rectangle guaranteed to lie inside the quadrilateral
 * formed by projecting the right image corners through H into the left image space,
 * clipped to the left image bounds.
 */
fun computeValidCropRect(H: Mat, w: Double, h: Double): Rect? {
    val srcCorners = MatOfPoint2f(
        Point(0.0, 0.0), Point(w, 0.0), Point(w, h), Point(0.0, h)
    )
    val dstCorners = MatOfPoint2f()
    Core.perspectiveTransform(srcCorners, dstCorners, H)
    srcCorners.release()

    val pts = dstCorners.toList()
    dstCorners.release()
    if (pts.size < 4) return null

    // Split corners into left/right halves (by x) then top/bottom (by y)
    val sorted = pts.sortedBy { it.x }
    val leftPts = sorted.take(2).sortedBy { it.y }   // [TL, BL]
    val rightPts = sorted.drop(2).sortedBy { it.y }  // [TR, BR]

    // Inner bounding box: guaranteed to be inside the (possibly tilted) quadrilateral
    val xLeft  = maxOf(leftPts[0].x,  leftPts[1].x ).coerceAtLeast(0.0)
    val xRight = minOf(rightPts[0].x, rightPts[1].x).coerceAtMost(w)
    val yTop   = maxOf(leftPts[0].y,  rightPts[0].y).coerceAtLeast(0.0)
    val yBottom= minOf(leftPts[1].y,  rightPts[1].y).coerceAtMost(h)

    if (xLeft >= xRight || yTop >= yBottom) return null

    return Rect(
        xLeft.toInt(), yTop.toInt(),
        (xRight - xLeft).toInt(), (yBottom - yTop).toInt()
    )
}
