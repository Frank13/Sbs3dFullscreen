import androidx.compose.ui.graphics.ImageBitmap
import fr.camera3d.camera.feature_edit.autoalign.DEFAULT_FOCAL_35MM
import fr.camera3d.camera.feature_edit.autoalign.AutoAlignOptions
import fr.camera3d.camera.feature_edit.autoalign.autoAlignSpmMats
import fr.camera3d.camera.feature_edit.autoalign.computeValidCropRect
import fr.camera3d.camera.feature_edit.autoalign.computeWindowCrop
import fr.camera3d.camera.feature_edit.autoalign.windowShiftFor
import fr.camera3d.camera.feature_edit.autoalign.computeZoomRotationCrop
import fr.camera3d.camera.feature_edit.autoalign.detectFeaturesFromColorMats
import fr.camera3d.camera.feature_edit.autoalign.estimateMatrix
import fr.camera3d.camera.feature_edit.autoalign.extractParametersFromMatrix
import fr.camera3d.camera.feature_edit.autoalign.findRightToLeftHomographyFromFeatures
import fr.camera3d.camera.feature_edit.autoalign.NearFarDisparity
import fr.camera3d.camera.feature_edit.autoalign.globalDisparityPercent
import fr.camera3d.camera.feature_edit.autoalign.measureCropGlobalDisparity
import fr.camera3d.camera.feature_edit.autoalign.nearFarAfterHomography
import fr.camera3d.camera.feature_edit.autoalign.nearFarAfterTransforms
import fr.camera3d.camera.shared.RawEditedLabel
import fr.camera3d.camera.shared.nextAvailableSuffixedFilename
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.opencv.core.Core
import org.opencv.core.CvException
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.IOException
import kotlin.math.roundToLong

/** A feature match (left point, right point) in pixels, as the shared autoalign core passes them around. */
private typealias MatchPair = Pair<Pair<Double, Double>, Pair<Double, Double>>

/**
 * Which of CameraSync3D's stereo auto-align algorithms to run - see AutoAlign.kt's header.
 * AFFINE = "Correct Zoom Issues"; HOMOGRAPHY and VERTICAL = the "Auto Align" dropdown's two choices
 * ("Homography auto align" / "Vertical auto align"). VERTICAL is the shared SPM-like solver
 * (SpmAlignCore.kt's autoAlignSpmMats): it only cancels the vertical disparity, leaving depth untouched.
 */
enum class AlignKind { AFFINE, HOMOGRAPHY, VERTICAL }

/**
 * The result of any align/crop/spot-issues/keep-half save (see [AutoAlign.writeAlignedResult]):
 * [file] always holds valid saved pixels, but [exifError] can be non-null even then - [Exif.copyExif]
 * catches and logs its own failures rather than throwing, since by the time it runs [file]'s pixel
 * bytes are already on disk (see writeAlignedResult) and a metadata-copy hiccup shouldn't discard a
 * successful pixel edit. Callers surface [exifError] via AppViewModel.SaveToast so a save that lost
 * the original's EXIF (in particular the Exif3d "3D characteristics" packed into ImageDescription)
 * isn't silently reported as a plain success.
 */
data class SavedFile(val file: File, val exifError: String? = null)

/**
 * Desktop wrapper around the Mat-in/Mat-out core synced from CameraSync3D
 * (feature_edit/autoalign/AutoAlignCore.kt): loads OpenCV's native library, does File <-> Mat
 * I/O (Android's org.opencv.android.Utils.bitmapToMat/matToBitmap equivalent), and re-derives the
 * warp+crop math from Android's autoAlign2d/autoAlignHomography in Mat/Rect terms (those functions
 * themselves weren't synced - only the feature-detection/matrix-estimation core was - since
 * they're saturated with Bitmap calls).
 *
 * [alignAndCrop]/[alignAndCropHomography] are hand-ported copies of CameraSync3D's
 * autoalign2d.kt/autoalignByHomography.kt, not verbatim syncs (they can't be - see above). To
 * catch drift, tools/sync-from-android.ps1 hashes the live Android files and compares them
 * against the SOURCE_HASH values below; it warns if they no longer match, meaning the Android
 * side changed and this file needs to be hand-updated (and the hash refreshed) to match.
 * SOURCE_HASH autoalign2d.kt: D57D5ECD45E00C1A2C980114A46D400F2CF282B67EDD2FC8C94CCB5E5C8BAB35
 *   (its zoom + rotation + crop geometry now lives in the shared AutoAlignCore.kt's computeZoomRotationCrop,
 *   which [alignAndCrop] calls too - only the Bitmap/Mat plumbing is ported by hand.)
 * SOURCE_HASH autoalignByHomography.kt: 87EBF6434654A93616AEA7D7E4FAFF32CE63C5B2627277EF407D112977120793
 *   (Android 7507da2 "phantogram v2" only extracted findRightToLeftHomography/homographyParamsOf out of
 *   autoAlignHomography - same matching, RANSAC and crop math - so the port below didn't need to change.
 *   Android 796dc26 added the inlier mask (explicit 3.0 = the default RANSAC threshold) to compute
 *   HomographyParams.nearFar for its "infinity disparity" message; its matching + findHomography then moved
 *   to the shared AutoAlignCore.kt's findRightToLeftHomographyFromFeatures, which the port below calls too.)
 */
object AutoAlign {
    @Volatile
    private var openCvLoaded = false

    internal fun ensureOpenCvLoaded() {
        if (!openCvLoaded) {
            synchronized(this) {
                if (!openCvLoaded) {
                    // Packaged app: the DLL ships in Compose's resources dir. Dev runs have no such
                    // property and fall back to -Djava.library.path (set by build.gradle.kts).
                    val bundled = System.getProperty("compose.application.resources.dir")
                        ?.let { File(it, System.mapLibraryName(Core.NATIVE_LIBRARY_NAME)) }
                        ?.takeIf { it.exists() }
                    if (bundled != null) System.load(bundled.absolutePath)
                    else System.loadLibrary(Core.NATIVE_LIBRARY_NAME)
                    openCvLoaded = true
                }
            }
        }
    }

    /**
     * Decodes a file straight to a 4-channel Mat (BGRA) regardless of source format/channel count.
     * Reads the bytes via Java's File I/O and decodes with [Imgcodecs.imdecode] rather than calling
     * [Imgcodecs.imread] directly - imread takes a narrow (non-Unicode) path on Windows, so it
     * silently fails to open any path containing non-ASCII characters (e.g. accented folder/file
     * names), returning an empty Mat that then blows up downstream in cvtColor.
     * imdecode itself also returns an empty Mat rather than throwing on undecodable bytes (truncated/
     * corrupt file, 0-byte cloud placeholder, unsupported format), so that - and any read error,
     * e.g. an online-only OneDrive file while OneDrive isn't running - is turned into a
     * [PhotoReadException] here, which callers treat as a plain "couldn't read this photo" failure.
     */
    internal fun fileToMat(file: File): Mat {
        ensureOpenCvLoaded()
        if (Mpo.isMpoFile(file)) return mpoToMat(file)
        val bytes = readPhotoBytes(file)
        val decoded = decodeOrThrow(bytes, file)
        val withAlpha = Mat()
        Imgproc.cvtColor(decoded, withAlpha, Imgproc.COLOR_BGR2BGRA)
        decoded.release()
        return withAlpha
    }

    /**
     * Composes an .mpo's two stereo frames (see [Mpo.splitFrames]) into one side-by-side Mat,
     * entirely in memory - mirrors [Mpo.decodeComposedImage] but via OpenCV's Mat/hconcat instead
     * of AWT's Graphics2D, since this is the read side of the align/crop/manual-align/spot-issues
     * pipeline, which works in Mat throughout. Never touches disk itself (see Mpo.kt's doc
     * comment) - a real .sbs.jpg only appears once [writeAlignedResult] actually writes an edited
     * result under [nextAvailableFile]'s ".sbs.jpg" naming for an MPO source.
     */
    private fun mpoToMat(file: File): Mat {
        val frames = Mpo.splitFrames(readPhotoBytes(file))
        require(frames.size >= 2) { "MPO file has fewer than 2 frames: ${file.name}" }
        val left = decodeOrThrow(frames[0], file)
        val right = try {
            decodeOrThrow(frames[1], file)
        } catch (e: PhotoReadException) {
            left.release()
            throw e
        }
        val combined = Mat()
        Core.hconcat(listOf(left, right), combined)
        left.release()
        right.release()
        val withAlpha = Mat()
        Imgproc.cvtColor(combined, withAlpha, Imgproc.COLOR_BGR2BGRA)
        combined.release()
        return withAlpha
    }

    /** The photo couldn't be read from disk or decoded - see [fileToMat]. */
    class PhotoReadException(message: String, cause: Throwable? = null) : IOException(message, cause)

    private fun readPhotoBytes(file: File): ByteArray =
        try {
            file.readBytes()
        } catch (e: IOException) {
            throw PhotoReadException("Cannot read ${file.name}: ${e.message}", e)
        }

    /**
     * [Imgcodecs.imdecode] to BGR, throwing [PhotoReadException] instead of OpenCV's two failure
     * modes - see [fileToMat]: an empty buffer (0-byte file) makes imdecode itself throw a
     * CvException ("!buf.empty()" assertion), while undecodable bytes return an empty Mat.
     */
    private fun decodeOrThrow(bytes: ByteArray, file: File): Mat {
        if (bytes.isEmpty()) throw PhotoReadException("Empty file (0 bytes): ${file.name}")
        val decoded = try {
            Imgcodecs.imdecode(MatOfByte(*bytes), Imgcodecs.IMREAD_COLOR)
        } catch (e: CvException) {
            throw PhotoReadException("Cannot decode image (${bytes.size} bytes): ${file.name}", e)
        }
        if (decoded.empty()) {
            decoded.release()
            throw PhotoReadException("Cannot decode image (${bytes.size} bytes): ${file.name}")
        }
        return decoded
    }

    internal fun matToImageBitmap(mat: Mat): ImageBitmap {
        val buf = MatOfByte()
        Imgcodecs.imencode(".png", mat, buf)
        val bytes = buf.toArray()
        buf.release()
        return bytes.decodeToImageBitmap()
    }

    /**
     * Classic full-color anaglyph: [leftBgr]'s red channel combined with [rightBgr]'s green and
     * blue channels (both must already be 3-channel BGR, OpenCV's channel order throughout this
     * codebase). Shared by [Share.buildAnaglyph] and ClickAlign's Shift-held full-width preview
     * (see CLAUDE.md's Shift-preview note) so both anaglyph renderers agree.
     */
    internal fun mergeAnaglyphBgr(leftBgr: Mat, rightBgr: Mat): Mat {
        val leftChannels = ArrayList<Mat>(3)
        Core.split(leftBgr, leftChannels)
        val rightChannels = ArrayList<Mat>(3)
        Core.split(rightBgr, rightChannels)
        val anaglyph = Mat()
        Core.merge(listOf(rightChannels[0], rightChannels[1], leftChannels[2]), anaglyph)
        (leftChannels + rightChannels).forEach { it.release() }
        return anaglyph
    }

    /**
     * [AlignKind.AFFINE]'s detected zoom ratio (1.0 = no zoom difference between the two eyes) and
     * rotation in degrees between the two eyes, alongside the recombined preview - surfaced so the
     * "Correct Zoom" toast can report what was actually detected/corrected. Null for
     * [AlignKind.HOMOGRAPHY], which doesn't decompose its warp into a single scale+rotation pair.
     * [nearFar]: both kinds' near/infinity horizontal disparities after alignment, in pixels of an
     * aligned eye-half [eyeWidth] pixels wide (null if no inlier match was available) - for the
     * "infinity disparity" toast, same as CameraSync3D's.
     * [displayWidth]: width the percentages of that toast refer to, for a 16:9 display if [target16x9] - see AutoAlignOptions.displayWidth.
     * [stereoWindowPercent]: see [AlignedPair].
     */
    data class AutoAlignResult(
        val bitmap: ImageBitmap,
        val zoomScale: Float?,
        val rotationDegrees: Float?,
        val nearFar: NearFarDisparity? = null,
        val eyeWidth: Int = 0,
        val stereoWindowPercent: Double? = null,
        val displayWidth: Double = 0.0,
        val target16x9: Boolean = false,
    )

    /**
     * Splits [file]'s side-by-side stereo photo into left/right, auto-aligns them per [kind], and
     * returns the recombined side-by-side preview - or null if not enough features were found.
     * Features are always OpenCV 5's SIFT (CameraSync3D's useNewOpenCv5 = true; the old ORB path
     * is no longer offered). The affine fit (AutoAlignCore's estimateMatrix) stays RANSAC, since
     * estimateAffinePartial2D doesn't support USAC; the homography fit below uses USAC_MAGSAC.
     * [options] places the stereo window afterwards, for every [kind] - see [placeWindow].
     */
    fun autoAlign(
        file: File,
        kind: AlignKind,
        options: AutoAlignOptions = AutoAlignOptions(),
    ): AutoAlignResult? {
        val outcome = computeAligned(file, kind, options) ?: return null
        val bitmap = matToImageBitmap(outcome.mat)
        outcome.mat.release()
        return AutoAlignResult(
            bitmap, outcome.zoomScale, outcome.rotationDegrees, outcome.nearFar, outcome.eyeWidth, outcome.stereoWindowPercent,
            displayWidth = options.displayWidth(outcome.eyeWidth.toDouble(), bitmap.height.toDouble()),
            target16x9 = options.target16x9,
        )
    }

    /**
     * Redoes the [kind] alignment against the original [file] on disk (not a cached preview, to
     * avoid re-compressing an already-lossy preview - mirrors CameraSync3D's save flow, which
     * reapplies the pending align to the original at save time) and writes the result under a new
     * filename next to it, copying [file]'s entire EXIF metadata across. Returns null if alignment
     * itself failed; see [SavedFile] for what a non-null result guarantees.
     */
    fun saveAligned(
        file: File,
        kind: AlignKind,
        options: AutoAlignOptions = AutoAlignOptions(),
    ): SavedFile? {
        val outcome = computeAligned(file, kind, options) ?: return null
        // Measured again here, so it replaces the original's value - with null (unknown) if it couldn't be.
        val saved = writeAlignedResult(file, outcome.mat, stereoWindowPercent = outcome.stereoWindowPercent) { globalDisparityPercent(outcome.nearFar, outcome.eyeWidth) }
        outcome.mat.release()
        return saved
    }

    /**
     * Converts [combinedBgra] to BGR, writes it under [file]'s next available "_<suffix>N" name (see
     * [nextAvailableFile]), and copies [file]'s entire EXIF metadata across (including the Exif3d
     * data packed into ImageDescription - see Exif.copyExif). Shared by [saveAligned], ManualAlign's
     * saveManualAlign, Crop's saveCrop and SpotStereoIssues' saveSpotIssues so every save path
     * writes results the same way; [suffix] defaults to "edited" (CameraSync3D's own suffix word)
     * but SpotStereoIssues passes "stereo_issues" instead, so those files are distinguishable from a
     * plain align/crop/manual-nudge edit at a glance. Encodes with [Imgcodecs.imencode] and writes
     * the bytes via Java's File I/O rather than calling [Imgcodecs.imwrite] directly - like
     * [fileToMat]'s imread, imwrite takes a narrow (non-Unicode) path on Windows and silently fails
     * to write anywhere under a non-ASCII folder/file name.
     * [updateGlobalDisparity] gets the global disparity (%) saved in [file]'s Exif3d data and returns
     * the one to save with the result (null = unknown); by default it's copied as is.
     * [stereoWindowPercent]: Desc3d.stereoWindowZPercent to save, null to copy [file]'s.
     */
    internal fun writeAlignedResult(
        file: File,
        combinedBgra: Mat,
        suffix: String = "edited",
        stereoWindowPercent: Double? = null,
        updateGlobalDisparity: (Double?) -> Double? = { it },
    ): SavedFile {
        val bgr = Mat()
        Imgproc.cvtColor(combinedBgra, bgr, Imgproc.COLOR_BGRA2BGR)
        val destFile = nextAvailableFile(file, suffix)
        val buf = MatOfByte()
        Imgcodecs.imencode("." + destFile.extension, bgr, buf)
        destFile.writeBytes(buf.toArray())
        buf.release()
        bgr.release()
        val exifError = Exif.copyExif(file, destFile, Exif3d.descriptionWithGlobalDisparity(file, stereoWindowPercent, updateGlobalDisparity))
        return SavedFile(destFile, exifError)
    }

    /** CameraSync3D's own double-extension convention for SBS/JPS stereo photos (see ImageProcessing.kt). */
    private val sbsDoubleExtensions = listOf(".sbs.jpg", ".jps.jpg")

    /**
     * "name_<suffix>.ext", incrementing to "name_<suffix>2.ext", "name_<suffix>3.ext", ... until a
     * name that doesn't already exist on disk is found - [suffix] defaults to "edited"
     * (CameraSync3D's own suffix word, see ImageProcessing.kt's getEditedFilenameAndShift), not one
     * of this app's own; SpotStereoIssues passes "stereo_issues" instead (this app's own word, no
     * Android counterpart). Delegates to the shared nextAvailableSuffixedFilename (synced verbatim
     * from CameraSync3D's fr.camera3d.camera.shared.FilenameIncrement.kt, which
     * getEditedFilenameAndShift also calls) - [source]'s extension is matched against
     * [sbsDoubleExtensions] first (so the suffix lands before ".sbs.jpg"/".jps.jpg" as a whole, not
     * before just ".jpg"), falling back to the plain single extension for arbitrarily-named JPEGs
     * Windows can open. Any existing marker (see [RawEditedLabel]) is stripped from the base name first, so
     * re-editing an already-marked file replaces its marker instead of stacking one on top of
     * another; currentSuffixNumber is always 0 since [source] is always the original file on disk
     * (see [saveAligned]'s doc comment) with whatever marker it already carries removed, not a
     * number to continue from.
     */
    internal fun nextAvailableFile(source: File, suffix: String = "edited"): File {
        val parent = source.absoluteFile.parentFile
        val name = source.name
        val matchedExt = sbsDoubleExtensions.firstOrNull { name.endsWith(it, ignoreCase = true) }
        val ext = when {
            matchedExt != null -> matchedExt
            // An .mpo source's two frames are composed into a plain side-by-side Mat by fileToMat
            // (see mpoToMat) before any edit runs, so the saved result is a normal SBS JPEG - never
            // written back out as .mpo itself.
            Mpo.isMpoFile(source) -> ".sbs.jpg"
            else -> "." + source.extension.ifEmpty { "jpg" }
        }
        val strippedBaseName = RawEditedLabel.withoutMarker(name)
        val baseName = if (strippedBaseName.endsWith("_")) strippedBaseName else "${strippedBaseName}_"
        val (filenameNew, _) = nextAvailableSuffixedFilename(
            existingFile = source,
            baseName = baseName,
            suffix = suffix,
            ext = ext,
            currentSuffixNumber = 0,
        )
        return File(parent, filenameNew)
    }

    /**
     * [computeAligned]'s result: the recombined Mat plus [AlignKind.AFFINE]'s detected zoom/rotation
     * (null for HOMOGRAPHY) and the near/infinity disparities - see [AutoAlignResult].
     */
    private data class ComputedAlignment(
        val mat: Mat,
        val zoomScale: Float?,
        val rotationDegrees: Float?,
        val nearFar: NearFarDisparity?,
        val eyeWidth: Int,
        val stereoWindowPercent: Double?,
    )

    /** One [when] branch's aligned left/right pair, plus [AlignKind.AFFINE]'s zoom/rotation (null for HOMOGRAPHY) and its near/infinity disparities.
     *  [stereoWindowPercent]: Desc3d.stereoWindowZPercent the pair is to be shown at, null to keep the one of the source photo. */
    private data class AlignedPair(
        val left: Mat,
        val right: Mat,
        val zoomScale: Float? = null,
        val rotationDegrees: Float? = null,
        val nearFar: NearFarDisparity? = null,
        val stereoWindowPercent: Double? = null,
    )


    /**
     * Splits [file] into left/right Mats, aligns them per [kind], places the stereo window per
     * [options], and hconcats the result back together.
     */
    private fun computeAligned(file: File, kind: AlignKind, options: AutoAlignOptions): ComputedAlignment? {
        val fullMat = fileToMat(file)
        val w = fullMat.width()
        val h = fullMat.height()
        val halfW = w / 2
        val leftMat = Mat(fullMat, Rect(0, 0, halfW, h)).clone()
        val rightMat = Mat(fullMat, Rect(halfW, 0, w - halfW, h)).clone()
        fullMat.release()

        try {
            val sourceWindow = Exif3d.get3dCameraCharacteristics(file)?.stereoWindowZPercent ?: 0.0
            val alignedPair = when (kind) {
                // The shared SPM solver places the window itself.
                AlignKind.VERTICAL -> alignVertical(file, leftMat, rightMat, options, sourceWindow)
                AlignKind.AFFINE, AlignKind.HOMOGRAPHY ->
                    alignByFeatures(leftMat, rightMat, kind)?.let { placeWindow(it, options, sourceWindow) }
            } ?: return null

            val eyeWidth = alignedPair.left.width()
            val combined = Mat()
            Core.hconcat(listOf(alignedPair.left, alignedPair.right), combined)
            alignedPair.left.release()
            alignedPair.right.release()
            return ComputedAlignment(combined, alignedPair.zoomScale, alignedPair.rotationDegrees, alignedPair.nearFar, eyeWidth, alignedPair.stereoWindowPercent)
        } finally {
            leftMat.release()
            rightMat.release()
        }
    }

    /** [AlignKind.AFFINE]/[AlignKind.HOMOGRAPHY]: SIFT features, then each kind's own fit + crop. */
    private fun alignByFeatures(leftMat: Mat, rightMat: Mat, kind: AlignKind): AlignedPair? {
        val (leftFeatures, rightFeatures) = detectFeaturesFromColorMats(leftMat, rightMat, useNewOpenCv5 = true)
        val (kp1, des1) = leftFeatures
        val (kp2, des2) = rightFeatures
        if (des1.empty() || des2.empty()) {
            kp1.release(); des1.release(); kp2.release(); des2.release()
            return null
        }
        return if (kind == AlignKind.AFFINE) {
            val inlierPairs = ArrayList<MatchPair>()
            val m = estimateMatrix(kp1, des1, kp2, des2, useNewOpenCv5 = true, inlierPairs = inlierPairs)
            kp1.release(); des1.release(); kp2.release(); des2.release()
            if (m == null) return null
            val (scale, rotation) = extractParametersFromMatrix(m)
            m.release()
            alignAndCrop(leftMat, rightMat, scale, rotation, inlierPairs)
        } else {
            alignAndCropHomography(leftMat, rightMat, kp1, des1, kp2, des2)
        }
    }

    /**
     * Stereo window placement for [AlignKind.AFFINE]/[AlignKind.HOMOGRAPHY], same as CameraSync3D's
     * Auto 1/Auto 2 (its autoalignWindow.kt): the shared windowShiftFor/computeWindowCrop
     * (SpmAlignCore.kt) turn [pair]'s own near/infinity disparities and [options] into a shift done by
     * cropping opposite sides of the two eyes (no black border). [alignVertical] doesn't need it: the
     * shared autoAlignSpmMats places its window itself. Left as is, with the window where it was ([sourceWindow]), when nothing was
     * measured or for an absurd shift.
     */
    private fun placeWindow(pair: AlignedPair, options: AutoAlignOptions, sourceWindow: Double): AlignedPair {
        val nearFar = pair.nearFar ?: return pair
        val w = minOf(pair.left.width(), pair.right.width())
        val h = minOf(pair.left.height(), pair.right.height())
        val shift = windowShiftFor(nearFar, w.toDouble(), h.toDouble(), options, sourceWindow)
        val crop = computeWindowCrop(shift, w)
            ?: return pair.copy(stereoWindowPercent = options.windowPercent.takeIf { shift.roundToLong() == 0L })
        val left = Mat(pair.left, Rect(crop.leftX, 0, crop.width, h)).clone()
        val right = Mat(pair.right, Rect(crop.rightX, 0, crop.width, h)).clone()
        pair.left.release()
        pair.right.release()
        return pair.copy(left = left, right = right, nearFar = crop.shifted(nearFar), stereoWindowPercent = options.windowPercent)
    }

    /**
     * [AlignKind.VERTICAL]: the shared SPM-like solver (its own SIFT matching), with the stereo window placed
     * per [options] and [file]'s EXIF 35mm focal length for the perspective corrections, same as
     * CameraSync3D's alignSpmCurrentImage. The returned disparities are the output images' own
     * (after the window shift), in pixels of the aligned eye-half.
     */
    private fun alignVertical(file: File, leftMat: Mat, rightMat: Mat, options: AutoAlignOptions, sourceWindow: Double): AlignedPair? {
        val (mats, r) = autoAlignSpmMats(leftMat, rightMat, options, focal35mmOf(file), sourceWindow) ?: return null
        return AlignedPair(mats.first, mats.second, nearFar = NearFarDisparity(r.near, r.infinity, r.inliers), stereoWindowPercent = options.windowPercent)
    }

    /**
     * The shared measureCropGlobalDisparity (GlobalDisparity.kt) with [file]'s focal length, for an eye
     * pair cropped out of its [fullWidth] x [fullHeight] eyes. Null if it can't be measured (e.g. too few
     * matches) - never throws, so a failed measure doesn't cost the user their save.
     */
    internal fun measureCropGlobalDisparity(file: File, leftCrop: Mat, rightCrop: Mat, fullWidth: Int, fullHeight: Int): Double? =
        try {
            measureCropGlobalDisparity(leftCrop, rightCrop, fullWidth, fullHeight, focal35mmOf(file))
        } catch (e: Exception) {
            System.err.println("AutoAlign.measureCropGlobalDisparity: failed for '${file.path}': ${e.message}")
            null
        }

    /**
     * [file]'s FocalLengthIn35mmFilm EXIF tag, or [DEFAULT_FOCAL_35MM] when it's missing (MPO, no
     * EXIF) or unreadable - never throws: the pixels were already read, so a metadata hiccup (e.g. an
     * online-only OneDrive file) only costs the perspective corrections their exact focal length.
     */
    internal fun focal35mmOf(file: File): Float =
        try {
            Exif.getExifFocalLengthIn35mmFilm(file)?.takeIf { it > 0 }?.toFloat()
        } catch (e: Exception) {
            null
        } ?: DEFAULT_FOCAL_35MM

    /**
     * Aligns left/right by reducing the bigger one (zoom + rotation) and cropping the other -
     * Mat/Rect counterpart of Android's autoAlign2d (feature_edit/autoalign/autoalign2d.kt), which
     * is Bitmap-saturated and wasn't synced; the geometry itself is the shared
     * computeZoomRotationCrop. [inlierPairs] (estimateMatrix's inlier matches, original pixels) are
     * mapped through that very same rotation + crop to measure the near/infinity disparities of the
     * result with the shared nearFarAfterTransforms.
     */
    private fun alignAndCrop(leftMat: Mat, rightMat: Mat, scale: Float, rotation: Float, inlierPairs: List<MatchPair>): AlignedPair {
        val crop = computeZoomRotationCrop(leftMat.width(), leftMat.height(), rightMat.width(), rightMat.height(), scale, rotation)
        val srcMat = if (crop.applyToLeft) leftMat else rightMat

        val rotMat = crop.rotationMat()
        val dstMat = Mat(srcMat.size(), srcMat.type())
        Imgproc.warpAffine(srcMat, dstMat, rotMat, srcMat.size())
        rotMat.release()

        val croppedTransformed = Mat(dstMat, crop.transformedCrop).clone()
        dstMat.release()
        val otherMat = if (crop.applyToLeft) rightMat else leftMat
        val croppedOther = Mat(otherMat, crop.otherCrop).clone()

        val nearFar = nearFarAfterTransforms(crop.leftToOut, crop.rightToOut, inlierPairs)
        return if (crop.applyToLeft) {
            AlignedPair(croppedTransformed, croppedOther, scale, rotation, nearFar)
        } else {
            AlignedPair(croppedOther, croppedTransformed, scale, rotation, nearFar)
        }
    }

    /**
     * Warps the right image into the left's coordinate system via a full homography (perspective
     * transform, correcting perspective distortion rather than just scale+rotation+translation
     * like [alignAndCrop]), then crops both to the region [computeValidCropRect] guarantees is
     * valid - re-derivation of Android's autoAlignHomography
     * (feature_edit/autoalign/autoalignByHomography.kt) in Mat/Rect terms instead of Bitmap, since
     * that function itself is Bitmap-saturated and wasn't synced. The matching + findHomography
     * step is the shared findRightToLeftHomographyFromFeatures, which releases kp1/des1/kp2/des2.
     */
    private fun alignAndCropHomography(
        leftMat: Mat,
        rightMat: Mat,
        kp1: org.opencv.core.MatOfKeyPoint,
        des1: Mat,
        kp2: org.opencv.core.MatOfKeyPoint,
        des2: Mat,
    ): AlignedPair? {
        val inlierPairs = ArrayList<MatchPair>()
        // H maps right -> left coordinate system.
        val H = findRightToLeftHomographyFromFeatures(kp1, des1, kp2, des2, useNewOpenCv5 = true, inlierPairs = inlierPairs) ?: return null
        // The crop below shifts both eyes by the same amount, so it doesn't change the disparities.
        val nearFar = nearFarAfterHomography(DoubleArray(9).also { H.get(0, 0, it) }, inlierPairs)

        val w = leftMat.width().toDouble()
        val h = leftMat.height().toDouble()
        val size = Size(w, h)
        val warpedRight = Mat(size, rightMat.type())
        Imgproc.warpPerspective(rightMat, warpedRight, H, size)

        val cropRect = computeValidCropRect(H, w, h)
        H.release()

        return if (cropRect != null) {
            val cx = cropRect.x.coerceAtLeast(0)
            val cy = cropRect.y.coerceAtLeast(0)
            val cw = minOf(cropRect.width, w.toInt() - cx).coerceAtLeast(1)
            val ch = minOf(cropRect.height, h.toInt() - cy).coerceAtLeast(1)
            val croppedLeft = Mat(leftMat, Rect(cx, cy, cw, ch)).clone()
            val croppedRight = Mat(warpedRight, Rect(cx, cy, cw, ch)).clone()
            warpedRight.release()
            AlignedPair(croppedLeft, croppedRight, nearFar = nearFar)
        } else {
            AlignedPair(leftMat.clone(), warpedRight, nearFar = nearFar)
        }
    }
}
