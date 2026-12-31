import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import fr.camera3d.camera.feature_edit.autoalign.AutoAlignOptions
import fr.camera3d.camera.shared.Desc3d
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.awt.Dimension
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-file cache of whether the file is half-width (see [rememberRecordedHalfWidth]), of its depth (see
 * [rememberStereoWindowZPercent]) and of the two EXIF3D flags AppViewModel's photo filters (favoritesOnly/
 * excludeStereoIssues) test on every Next/Previous - without it, each key press re-parsed the EXIF
 * of every file in the selection on the UI thread (twice with both filters on). Keyed on the
 * file's lastModified as well as its path, so an EXIF write (InfoPanel's favorite/warning toggles,
 * which replace the file) invalidates its entry by itself. Filled ahead of time by Main.kt's
 * [warm] call on a background thread, so the filters normally only ever hit the cache.
 */
object Exif3dFlagsCache {
    data class Flags(
        val favorite: Boolean,
        val warning: Boolean,
        /** Whether each eye is squeezed to half its width, null if nothing in the file tells it. */
        val halfWidth: Boolean? = null,
        /** Desc3d.stereoWindowZPercent: -10..0, 0 if nothing in the file tells it. */
        val stereoWindowZPercent: Double = 0.0,
    )

    private data class Entry(val lastModified: Long, val flags: Flags)

    private val cache = ConcurrentHashMap<String, Entry>()

    /**
     * Changes each time a value drawn by the viewer was written, for it to read the file again: the info panel may be in
     * another window (see RemoteControlWindow.kt).
     */
    var revision by mutableIntStateOf(0)
        private set

    fun notifyWritten() {
        revision++
    }

    /** What [get] would answer if it needs no reading, else null. */
    fun peek(file: File): Flags? = cache[file.path]?.takeIf { it.lastModified == file.lastModified() }?.flags

    fun get(file: File): Flags {
        // Only the aligned videos have 3D metadata.
        if (file.extension.lowercase() in VideoExtensions && !isAlignedVideo(file)) return Flags(favorite = false, warning = false)
        val lastModified = file.lastModified()
        cache[file.path]?.takeIf { it.lastModified == lastModified }?.let { return it.flags }
        // One parse for all the flags; an unreadable file reads as neither (see Exif3d's error handling).
        val desc = Exif3d.get3dCameraCharacteristics(file)
        val flags = Flags(
            favorite = desc?.favorite == true,
            warning = desc?.warning == true,
            halfWidth = desc?.halfWidth,
            stereoWindowZPercent = desc?.stereoWindowZPercent ?: 0.0,
        )
        cache[file.path] = Entry(lastModified, flags)
        return flags
    }

    /** Reads (or re-validates) every file's flags - call off the UI thread. */
    fun warm(files: List<File>) {
        files.forEach(::get)
    }
}

/**
 * [percent] (Desc3d.globalDisparityPercent, in % of the width of one eye's image) in % of the width that image has once
 * black stripes are added on its sides to reach 16:9. Unchanged for an image already as wide as 16:9 or wider.
 * @param sbsSize of the whole side-by-side picture
 * @param halfWidth each eye is squeezed to half its width in the file
 */
fun globalDisparity16x9Percent(percent: Double, sbsSize: Dimension, halfWidth: Boolean): Double? {
    val eyeWidth = sbsSize.width / 2.0 * (if (halfWidth) 2 else 1)
    if (eyeWidth <= 0 || sbsSize.height <= 0) return null
    return percent * eyeWidth / AutoAlignOptions(target16x9 = true).displayWidth(eyeWidth, sbsSize.height.toDouble())
}

/**
 * File-based counterpart to CameraSync3D's Exif3d.kt: reads/writes the same EXIF3D JSON scheme
 * (Desc3d, synced verbatim from Android) through the "ImageDescription" EXIF tag - or, for an aligned video,
 * through the metadata of the mp4 (see [AlignedVideoMetadata]).
 *
 * Never throws: Commons Imaging throws on a corrupt/truncated JPEG (which the app can be launched
 * on directly via file association), and these are called from UI coroutines (InfoPanel, the photo
 * filters) where an escaping exception would take down the window. A getter on an unreadable file
 * answers as if the tag were absent; a setter returns false without writing anything.
 */
object Exif3d {
    /** The file's Desc3d, null if it has none - or if its EXIF can't be read at all. */
    fun get3dCameraCharacteristics(file: File): Desc3d? = readDesc(file).getOrNull()

    fun getFavoriteFromExif(file: File): Boolean = get3dCameraCharacteristics(file)?.favorite == true

    fun setFavoriteInExif(file: File, favorite: Boolean): Boolean =
        updateDesc(file) { it.copy(favorite = favorite) }

    fun getWarningFromExif(file: File): Boolean = get3dCameraCharacteristics(file)?.warning == true

    fun setWarningInExif(file: File, warning: Boolean, comment: String? = null): Boolean =
        updateDesc(file) { current ->
            if (warning) current.copy(warning = true, warningComment = comment ?: current.warningComment)
            else current.copy(warning = false, warningComment = "")
        }

    fun getWarningCommentFromExif(file: File): String = get3dCameraCharacteristics(file)?.warningComment ?: ""

    /** @param percent -10..0, see Desc3d.stereoWindowZPercent */
    fun setStereoWindowZPercentInExif(file: File, percent: Double): Boolean =
        updateDesc(file) { it.copy(stereoWindowZPercent = Desc3d.validStereoWindowZPercent(percent)) }
            .also { written -> if (written) Exif3dFlagsCache.notifyWritten() }

    fun getLegendFromExif(file: File): Boolean = get3dCameraCharacteristics(file)?.hasLegend == true

    fun setLegendInExif(file: File, hasLegend: Boolean): Boolean {
        val current = readDescForUpdate(file) ?: return false
        val updated = current.copy(hasLegend = hasLegend)
        return Exif.modifyExifList(file, listOf("UserComment" to "", "ImageDescription" to updated.toString()))
    }

    fun setTextLegendInExif(file: File, legend: String): Boolean {
        if (isAlignedVideo(file)) {
            return AlignedVideoMetadata.update(file) { it.copy(desc3d = it.desc3d.copy(hasLegend = false), legend = legend) }
        }
        val current = readDescForUpdate(file) ?: return false
        val updated = current.copy(hasLegend = false)
        return Exif.modifyExifList(file, listOf("UserComment" to legend, "ImageDescription" to updated.toString()))
    }

    /**
     * The ImageDescription to save with an edited copy of [file] once its global disparity went through
     * [update]. Null if the original tag must be kept: nothing changes, it's a plain text written by
     * another app (a caption is worth more than the disparity), or [file]'s EXIF can't be read.
     * @param stereoWindowPercent Desc3d.stereoWindowZPercent of the copy, null to keep the one of [file]. If it isn't 0, it even
     * replaces a plain text of another app: without it, the copy would be shown at another depth than the chosen one
     */
    fun descriptionWithGlobalDisparity(file: File, stereoWindowPercent: Double? = null, update: (Double?) -> Double?): String? {
        if (hasForeignDescription(file)) {
            if (stereoWindowPercent == null || stereoWindowPercent == 0.0) return null
            return Desc3d(globalDisparityPercent = update(null), stereoWindowZPercent = stereoWindowPercent).toString()
        }
        val current = readDescForUpdate(file) ?: return null
        val updated = current.copy(
            globalDisparityPercent = update(current.globalDisparityPercent),
            stereoWindowZPercent = stereoWindowPercent ?: current.stereoWindowZPercent,
        )
        return if (updated == current) null else updated.toString()
    }

    /**
     * The ImageDescription to save with another frame of the video whose first frames are [file]: without what only
     * concerns [file] itself (favorite, stereo issue, measured disparity). Null to keep the original tag.
     * @param file null if this photo isn't there anymore
     * @param halfWidth of the video, null if unknown. If true, it even replaces a plain text of another app: without it, the
     * photo would be shown squeezed
     */
    fun descriptionForOtherFrame(file: File?, halfWidth: Boolean?): String? {
        if (file == null) return Desc3d(halfWidth = halfWidth).toString().ifEmpty { null }
        if (hasForeignDescription(file)) return if (halfWidth == true) Desc3d(halfWidth = true).toString() else null
        val current = readDescForUpdate(file) ?: return null
        val updated = current.copy(favorite = false, warning = false, warningComment = "", globalDisparityPercent = null, halfWidth = halfWidth)
        return if (updated == current) null else updated.toString()
    }

    /** True if the ImageDescription is a text that isn't a Desc3d JSON object, which Desc3d.parse reads as an empty Desc3d. */
    private fun hasForeignDescription(file: File): Boolean {
        val text = runCatching { Exif.getExifTag(file, "ImageDescription") }.getOrNull()
        if (text.isNullOrBlank()) return false
        return runCatching { Json.parseToJsonElement(text) is JsonObject }.getOrDefault(false).not()
    }

    /** Success(null) when the file simply has no Desc3d; Failure when its EXIF can't be read/parsed. */
    private fun readDesc(file: File): Result<Desc3d?> = runCatching {
        if (isAlignedVideo(file)) AlignedVideoMetadata.read(file).desc3d
        else Exif.getExifTag(file, "ImageDescription")?.let(Desc3d::parse)
    }

    /**
     * The Desc3d to start an update from: the existing one, a fresh Desc3d() if the file has none,
     * or null if the EXIF can't be read - in which case the caller must not write, since starting
     * over from Desc3d() would silently wipe the photo's other EXIF3D fields.
     */
    private fun readDescForUpdate(file: File): Desc3d? = readDesc(file).getOrElse { return null } ?: Desc3d()

    private fun updateDesc(file: File, transform: (Desc3d) -> Desc3d): Boolean {
        if (isAlignedVideo(file)) return AlignedVideoMetadata.update(file) { it.copy(desc3d = transform(it.desc3d)) }
        val current = readDescForUpdate(file) ?: return false
        return Exif.modifyExif(file, "ImageDescription", transform(current).toString())
    }
}
