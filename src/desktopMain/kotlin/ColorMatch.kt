import androidx.compose.ui.graphics.ImageBitmap
import fr.camera3d.camera.feature_edit.colormatch.ColorChannelOrder
import fr.camera3d.camera.feature_edit.colormatch.ColorMatchReference
import fr.camera3d.camera.feature_edit.colormatch.matchColorsSbsMat
import org.opencv.core.Mat
import java.io.File

/**
 * The info panel's "Match colors" tool: corrects the colors of one eye of a side-by-side photo so
 * that they match the other eye (e.g. 2 phones rendering colors differently). Desktop File <-> Mat
 * wrapper around the core synced from CameraSync3D (feature_edit/colormatch/ColorMatchCore.kt),
 * same role as [AutoAlign] for AutoAlignCore.kt.
 */
object ColorMatch {

    /**
     * Preview of the matched colors of [file]. Throws [AutoAlign.PhotoReadException] when the photo
     * can't be read.
     * @return null when there are too few measurable pixels
     */
    fun preview(file: File, reference: ColorMatchReference): ImageBitmap? {
        val matched = matchFile(file, reference) ?: return null
        return try {
            AutoAlign.matToImageBitmap(matched)
        } finally {
            matched.release()
        }
    }

    /**
     * Redoes the color matching against the original [file] (not the lossy preview, like
     * [AutoAlign.saveAligned]) and writes it next to it, EXIF copied. The geometry is unchanged, so
     * the global disparity saved in the EXIF is kept as is.
     * @return null when there are too few measurable pixels
     */
    fun save(file: File, reference: ColorMatchReference): SavedFile? {
        val matched = matchFile(file, reference) ?: return null
        return try {
            AutoAlign.writeAlignedResult(file, matched)
        } finally {
            matched.release()
        }
    }

    private fun matchFile(file: File, reference: ColorMatchReference): Mat? {
        val sbs = AutoAlign.fileToMat(file) // BGRA
        return try {
            matchColorsSbsMat(sbs, reference, ColorChannelOrder.BGRA)
        } finally {
            sbs.release()
        }
    }
}
