import fr.camera3d.camera.feature_edit.videoalign.Mp4
import fr.camera3d.camera.feature_edit.videoalign.Mp4Box
import fr.camera3d.camera.feature_edit.videoalign.Mp4Metadata
import fr.camera3d.camera.shared.Desc3d
import fr.camera3d.camera.shared.Video3dMetadata
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * The 3D metadata of an aligned video (favorite, stereo issue, legend...): what the EXIF is to a photo, stored in the mp4
 * itself, see [Video3dMetadata]. Used through [Exif3d], which works for both.
 */
object AlignedVideoMetadata {
    private const val MaxMoovBytes = 200_000_000L

    /** From the first frames photo as long as the video has no 3D metadata of its own. @throws IOException if it can't be read, e.g. an offline OneDrive file. */
    fun read(file: File): Video3dMetadata = try {
        Video3dMetadata.fromTexts(Mp4Metadata.textsOf(readMoov(file))) ?: ofFirstFrames(file)
    } catch (e: RuntimeException) { // malformed boxes make the buffers throw
        throw IOException("unexpected mp4 content in ${file.name}: $e", e)
    }

    /**
     * Written in place, the images and sound staying where they are: possible while libVLC plays the video.
     * Never throws: false if the video couldn't be read or written.
     */
    fun update(file: File, transform: (Video3dMetadata) -> Video3dMetadata): Boolean = try {
        val texts = transform(read(file)).toTexts()
        RandomAccessFile(file, "rw").use { Mp4.updateMetadata(it.channel, it.channel, texts, location = null) }
        true
    } catch (_: IOException) {
        false
    }

    /** What [video]'s first frames photo says about the whole video: not its own favorite, stereo issue and disparity. */
    private fun ofFirstFrames(video: File): Video3dMetadata = try {
        FrameExtract.firstFramesOf(video)?.let { photo ->
            val desc = Exif3d.get3dCameraCharacteristics(photo) ?: Desc3d()
            Video3dMetadata(
                desc3d = desc.copy(favorite = false, warning = false, warningComment = "", globalDisparityPercent = null),
                focal35mm = Exif.getExifFocalLengthIn35mmFilm(photo),
                copyright = Exif.getExifCopyright(photo),
                legend = Exif.getExifUserComment(photo).orEmpty(),
            )
        }
    } catch (_: Exception) { // corrupt photo, offline OneDrive file...: the video itself was read
        null
    } ?: Video3dMetadata(Desc3d())

    /** Content of the last "moov" box, the up-to-date one if a change was interrupted (see [Mp4.updateMetadata]). */
    private fun readMoov(file: File): List<Mp4Box> = RandomAccessFile(file, "r").use { input ->
        var moov: ByteArray? = null
        var position = 0L
        while (position + 8 <= input.length()) {
            input.seek(position)
            var size = input.readInt().toLong() and 0xFFFFFFFFL
            val type = ByteArray(4).also(input::readFully).toString(Charsets.ISO_8859_1)
            var headerSize = 8
            if (size == 1L) { size = input.readLong(); headerSize = 16 }
            if (size == 0L) size = input.length() - position // up to the end of the file
            if (size < headerSize) break
            if (type == "moov") {
                if (size > minOf(MaxMoovBytes, input.length() - position)) throw IOException("unexpected size of moov")
                moov = ByteArray((size - headerSize).toInt()).also(input::readFully)
            }
            position += size
        }
        Mp4Box.parse(moov ?: throw IOException("no moov box"))
    }
}
