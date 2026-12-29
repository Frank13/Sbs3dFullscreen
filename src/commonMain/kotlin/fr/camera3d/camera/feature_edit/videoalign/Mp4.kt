package fr.camera3d.camera.feature_edit.videoalign

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** What the video alignment needs to know about an mp4. */
class Mp4Info(val width: Int, val height: Int, val frameCount: Int, val fps: Double, val colors: VideoColors)

/** A box in memory. [children] if it is a container, else its [content]. */
internal class Mp4Box(val type: String, val content: ByteArray, val children: MutableList<Mp4Box>? = null) {
    fun child(type: String): Mp4Box? = children?.firstOrNull { it.type == type }
    fun path(vararg types: String): Mp4Box? = types.fold(this as Mp4Box?) { box, type -> box?.child(type) }
    val buffer: ByteBuffer get() = ByteBuffer.wrap(content)

    fun toBytes(): ByteArray {
        val body = children?.let(::toBytes) ?: content
        return ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray(Charsets.ISO_8859_1)).put(body).array()
    }

    companion object {
        private val containers = setOf("moov", "trak", "edts", "mdia", "minf", "stbl")

        fun toBytes(boxes: List<Mp4Box>): ByteArray = ByteArrayOutputStream().also { out -> boxes.forEach { out.write(it.toBytes()) } }.toByteArray()

        fun parse(data: ByteArray): MutableList<Mp4Box> {
            val boxes = mutableListOf<Mp4Box>()
            var position = 0
            while (position + 8 <= data.size) {
                val size = ByteBuffer.wrap(data).getInt(position)
                if (size < 8 || size > data.size - position) break
                val type = String(data, position + 4, 4, Charsets.ISO_8859_1)
                val content = data.copyOfRange(position + 8, position + size)
                boxes += if (type in containers) Mp4Box(type, ByteArray(0), parse(content)) else Mp4Box(type, content)
                position += size
            }
            return boxes
        }
    }
}

/**
 * Just enough of the mp4 format to read the properties of a video and to put the sound of a file and the images of
 * another one together, without any re-encoding. Not for fragmented files. Every function throws an IOException on
 * an unreadable or unexpected file.
 */
object Mp4 {
    /** An encoded image or a block of sound, in the file it comes from. */
    private class Sample(val file: RandomAccessFile, val offset: Long, val size: Long, val startS: Double)

    private const val MAX_MOOV_BYTES = 200_000_000L

    fun readInfo(file: File): Mp4Info = reading(file) { input ->
        val track = track(readMoov(input), "vide") ?: throw IOException("no video in ${file.name}")
        val count = sampleSizes(track).size
        val durationS = sampleTimes(track).last()
        // stsd: header (8 bytes), then the description of the codec with the size at 32
        val description = requiredTable(track, "stsd")
        Mp4Info(description.getShort(8 + 32).toInt() and 0xFFFF, description.getShort(8 + 34).toInt() and 0xFFFF, count, if (durationS > 0) (count / durationS).coerceIn(1.0, 240.0) else 30.0, colors(track))
    }

    /**
     * Writes [target] with the images of [video] and what the encoder couldn't know, from the videos it was made from
     * ([sources], by order of preference): the sound of the first one that has some, with its original delay, the
     * metadata (see [Mp4Metadata]) and the recording date.
     */
    fun mux(video: File, sources: List<File>, target: File) = reading(video) { videoInput ->
        val moov = readMoov(videoInput)
        val videoTrack = track(moov, "vide") ?: throw IOException("no video in ${video.name}")
        val sourceMoovs = sources.map { source -> reading(source, ::readMoov) }
        val metadata = try {
            Mp4Metadata.merge(sourceMoovs.map { it.children!! })
        } catch (_: RuntimeException) {
            null // malformed: not worth losing the video
        }
        copyCreationDate(sourceMoovs, moov, videoTrack)
        val audioIndex = sourceMoovs.indexOfFirst { source -> track(source, "soun")?.let { sampleSizes(it).isNotEmpty() } == true }
        if (audioIndex < 0) writeFile(target, moov, listOf(videoTrack to videoInput), metadata)
        else reading(sources[audioIndex]) { audioInput ->
            val audioMoov = sourceMoovs[audioIndex]
            val audioTrack = track(audioMoov, "soun")!!
            val scale = movieTimescale(moov).toDouble() / movieTimescale(audioMoov)
            adaptTrack(audioTrack, id = AUDIO_TRACK_ID, scale)
            setTrackId(videoTrack, VIDEO_TRACK_ID)
            writeFile(target, moov, listOf(videoTrack to videoInput, audioTrack to audioInput), metadata)
        }
    }

    // ---------------------------------------------------------------- metadata of an existing file

    /** A box of the file itself. */
    private class FileBox(val position: Long, val size: Long, val type: String, val headerSize: Int) {
        val end: Long get() = position + size
    }

    /** For the next changes of the metadata, so that they fit in the place of the previous ones. */
    private const val SPARE_BYTES = 4096

    /**
     * Replaces the 3D metadata of a video in its own file, whose images and sound are neither moved nor copied.
     *
     * The new "moov" is written in the free space of the file, or else at its end. The previous one only becomes free
     * space afterwards: if it is interrupted, the video can still be read, with its old or its new metadata.
     * @param input, output : the same file, two channels since Android has no read-write one for a file descriptor
     * @param texts : see fr.camera3d.camera.shared.Video3dMetadata.toTexts
     * @param location : latitude and longitude, null to leave the place unchanged
     * @return false if the metadata were already the same
     * @throws IOException on an unexpected file, which is then left untouched
     */
    fun updateMetadata(input: FileChannel, output: FileChannel, texts: Map<String, String>, location: Pair<Double, Double>?): Boolean = try {
        val boxes = fileBoxes(input)
        val moovs = boxes.filter { it.type == "moov" }
        // two of them if a previous change was interrupted just before its end: both are valid
        val current = moovs.lastOrNull() ?: throw IOException("no moov box")
        if (boxes.any { it.type == "moof" }) throw IOException("fragmented mp4")
        if (current.size > MAX_MOOV_BYTES) throw IOException("moov box too big")
        val content = readFully(input, current.position + current.headerSize, (current.size - current.headerSize).toInt())
        val children = Mp4Box.parse(content)
        if (!Mp4Box.toBytes(children).contentEquals(content)) throw IOException("unexpected moov content")
        Mp4Metadata.update(children, texts, location)
        val newContent = Mp4Box.toBytes(children)
        val isChanged = !newContent.contentEquals(content)
        if (isChanged) writeMoov(input, output, boxes, newContent)
        val obsolete = if (isChanged) moovs else moovs - current
        obsolete.forEach { writeFully(output, it.position + 4, "free".toByteArray()) }
        isChanged
    } catch (e: RuntimeException) {
        throw IOException("unexpected mp4 content: $e", e)
    }

    /** All the boxes of the file, without a last free one that an interruption left incomplete. */
    private fun fileBoxes(input: FileChannel): List<FileBox> {
        val boxes = mutableListOf<FileBox>()
        var position = 0L
        while (position < input.size()) {
            val left = input.size() - position
            if (left < 8) throw IOException("unexpected end of file")
            val header = ByteBuffer.wrap(readFully(input, position, minOf(16L, left).toInt()))
            val size32 = header.getInt(0).toLong() and 0xFFFFFFFFL
            val type = String(header.array(), 4, 4, Charsets.ISO_8859_1)
            if (size32 == 1L && left < 16) throw IOException("unexpected end of file")
            val headerSize = if (size32 == 1L) 16 else 8
            val size = if (size32 == 1L) header.getLong(8) else size32
            if (size > left && type == "free") break
            // 0: up to the end of the file, nothing could be added
            if (size < headerSize || size > left) throw IOException("unexpected size of box $type")
            boxes += FileBox(position, size, type, headerSize)
            position += size
        }
        return boxes
    }

    private fun writeMoov(input: FileChannel, output: FileChannel, boxes: List<FileBox>, content: ByteArray) {
        val size = 8 + content.size
        val slot = freeSpaces(boxes).filter { it.size == size.toLong() || it.size in size + 8L..Int.MAX_VALUE }.minByOrNull { it.size }
        val position = slot?.position ?: boxes.last().end
        // at the end: also covers what an interruption left there
        val slotSize = slot?.size?.toInt() ?: maxOf(size + SPARE_BYTES.toLong(), input.size() - position).toInt()
        // free space until everything is written
        writeFully(output, position, header(slotSize, "free"))
        if (slotSize > size) {
            writeFully(output, position + size, header(slotSize - size, "free"))
            if (slot == null) writeFully(output, position + size + 8, ByteArray(slotSize - size - 8))
        }
        writeFully(output, position + 8, content)
        output.force(true)
        writeFully(output, position, header(size, "moov"))
        output.force(true)
    }

    /** The adjacent free boxes are joined. */
    private fun freeSpaces(boxes: List<FileBox>): List<FileBox> {
        val spaces = mutableListOf<FileBox>()
        for (box in boxes.filter { it.type == "free" }) {
            val previous = spaces.lastOrNull()
            if (previous?.end == box.position) spaces[spaces.lastIndex] = FileBox(previous.position, previous.size + box.size, "free", 8)
            else spaces += box
        }
        return spaces
    }

    private fun header(size: Int, type: String): ByteArray = ByteBuffer.allocate(8).putInt(size).put(type.toByteArray()).array()

    private fun readFully(input: FileChannel, position: Long, size: Int): ByteArray {
        val buffer = ByteBuffer.allocate(size)
        while (buffer.hasRemaining()) if (input.read(buffer, position + buffer.position()) < 0) throw IOException("unexpected end of file")
        return buffer.array()
    }

    private fun writeFully(output: FileChannel, position: Long, bytes: ByteArray) {
        val buffer = ByteBuffer.wrap(bytes)
        while (buffer.hasRemaining()) output.write(buffer, position + buffer.position())
    }

    // ---------------------------------------------------------------- tracks

    private const val VIDEO_TRACK_ID = 1
    private const val AUDIO_TRACK_ID = 2

    /** Malformed boxes make the buffers throw: all the same for the caller. */
    private fun <T> reading(file: File, block: (RandomAccessFile) -> T): T = try {
        RandomAccessFile(file, "r").use(block)
    } catch (e: RuntimeException) {
        throw IOException("unexpected mp4 content in ${file.name}: $e", e)
    }

    // ---------------------------------------------------------------- reading

    private fun readMoov(input: RandomAccessFile): Mp4Box {
        var position = 0L
        while (position + 8 <= input.length()) {
            input.seek(position)
            var size = input.readInt().toLong() and 0xFFFFFFFFL
            val type = ByteArray(4).also { input.readFully(it) }.toString(Charsets.ISO_8859_1)
            var header = 8
            if (size == 1L) { size = input.readLong(); header = 16 }
            if (size == 0L) size = input.length() - position
            if (size < header) break
            if (type == "moov") {
                if (size > MAX_MOOV_BYTES) break
                val content = ByteArray((size - header).toInt()).also { input.readFully(it) }
                return Mp4Box("moov", ByteArray(0), Mp4Box.parse(content))
            }
            position += size
        }
        throw IOException("no moov box")
    }

    private fun track(moov: Mp4Box, handler: String): Mp4Box? = moov.children!!.firstOrNull {
        it.type == "trak" && it.path("mdia", "hdlr")?.content?.let { c -> String(c, 8, 4, Charsets.ISO_8859_1) } == handler
    }

    private fun table(track: Mp4Box, type: String): ByteBuffer? = track.path("mdia", "minf", "stbl", type)?.buffer
    private fun requiredTable(track: Mp4Box, type: String) = table(track, type) ?: throw IOException("no $type box")

    private fun sampleSizes(track: Mp4Box): LongArray {
        val stsz = requiredTable(track, "stsz")
        val constant = stsz.getInt(4)
        return LongArray(stsz.getInt(8)) { if (constant != 0) constant.toLong() else stsz.getInt(12 + 4 * it).toLong() }
    }

    /** Start of each sample in decoding order, then end of the last one, in seconds. */
    private fun sampleTimes(track: Mp4Box): DoubleArray {
        val mdhd = requireNotNull(track.path("mdia", "mdhd")).buffer
        val timescale = mdhd.getInt(if (mdhd.get(0).toInt() == 1) 20 else 12).toDouble()
        val stts = requiredTable(track, "stts")
        val times = DoubleArray(sampleSizes(track).size + 1)
        var time = 0L
        var sample = 0
        for (i in 0 until stts.getInt(4)) {
            val delta = stts.getInt(12 + 8 * i)
            repeat(stts.getInt(8 + 8 * i)) {
                time += delta
                if (++sample < times.size) times[sample] = time / timescale
            }
        }
        return times
    }

    private fun colors(track: Mp4Box): VideoColors {
        // the "colr" box is nested in the codec's description, after fields that differ between codecs
        val description = requiredTable(track, "stsd").array()
        val marker = "colrnclx".toByteArray(Charsets.ISO_8859_1)
        val at = (0..description.size - marker.size - 7).firstOrNull { i -> marker.indices.all { description[i + it] == marker[it] } }
            ?: return VideoColors()
        val matrix = ByteBuffer.wrap(description).getShort(at + 12).toInt()
        return VideoColors(bt601 = matrix == 5 || matrix == 6, fullRange = description[at + 14] < 0)
    }

    private fun samples(track: Mp4Box, file: RandomAccessFile): List<Sample> {
        val sizes = sampleSizes(track)
        val times = sampleTimes(track)
        val stsc = requiredTable(track, "stsc")
        val stco = table(track, "stco")
        val offsets = stco ?: requiredTable(track, "co64")
        val samples = ArrayList<Sample>(sizes.size)
        var entry = 0
        for (i in 0 until offsets.getInt(4)) {
            while (entry + 1 < stsc.getInt(4) && stsc.getInt(8 + 12 * (entry + 1)) <= i + 1) entry++
            var offset = if (stco != null) offsets.getInt(8 + 4 * i).toLong() and 0xFFFFFFFFL else offsets.getLong(8 + 8 * i)
            repeat(stsc.getInt(8 + 12 * entry + 4)) {
                samples += Sample(file, offset, sizes[samples.size], times[samples.size])
                offset += sizes[samples.size - 1]
            }
        }
        return samples
    }

    // ---------------------------------------------------------------- writing

    private fun movieTimescale(moov: Mp4Box): Int {
        val mvhd = requireNotNull(moov.child("mvhd")).buffer
        return mvhd.getInt(if (mvhd.get(0).toInt() == 1) 20 else 12)
    }

    /** The encoder wrote the current date. The modification date keeps it. */
    private fun copyCreationDate(sources: List<Mp4Box>, moov: Mp4Box, videoTrack: Mp4Box) {
        // seconds since 1904, 0 if unknown, at the same place in these 3 kinds of boxes
        val date = sources.firstNotNullOfOrNull { source ->
            source.child("mvhd")?.buffer?.let { if (it.get(0).toInt() == 1) it.getLong(4) else it.getInt(4).toLong() and 0xFFFFFFFFL }?.takeIf { it > 0 }
        } ?: return
        listOfNotNull(moov.child("mvhd"), videoTrack.child("tkhd"), videoTrack.path("mdia", "mdhd")).forEach { box ->
            if (box.buffer.get(0).toInt() == 1) box.buffer.putLong(4, date) else box.buffer.putInt(4, date.toInt())
        }
    }

    private fun setTrackId(track: Mp4Box, id: Int) {
        val tkhd = requireNotNull(track.child("tkhd")).buffer
        tkhd.putInt(if (tkhd.get(0).toInt() == 1) 20 else 12, id)
    }

    /** Some durations of a track are in the timescale of the movie: [scale] converts them to the one of another movie. */
    private fun adaptTrack(track: Mp4Box, id: Int, scale: Double) {
        fun ByteBuffer.scale32(at: Int) { putInt(at, ((getInt(at).toLong() and 0xFFFFFFFFL) * scale).toLong().toInt()) }
        fun ByteBuffer.scale64(at: Int) { putLong(at, (getLong(at) * scale).toLong()) }
        setTrackId(track, id)
        val tkhd = track.child("tkhd")!!.buffer
        if (tkhd.get(0).toInt() == 1) tkhd.scale64(28) else tkhd.scale32(20)
        track.path("edts", "elst")?.buffer?.let { elst ->
            for (i in 0 until elst.getInt(4)) if (elst.get(0).toInt() == 1) elst.scale64(8 + 20 * i) else elst.scale32(8 + 12 * i)
        }
        // the only reference between tracks would be to one that isn't copied
        track.children!!.removeAll { it.type == "tref" }
    }

    private fun writeFile(target: File, moov: Mp4Box, tracks: List<Pair<Mp4Box, RandomAccessFile>>, metadata: Mp4Box?) {
        val samplesOf = tracks.map { (track, input) -> samples(track, input) }
        // One sample per "chunk": the Windows encoder makes a few huge ones, which can't be interleaved with the sound.
        val offsetTables = tracks.mapIndexed { i, (track, _) ->
            val stbl = track.path("mdia", "minf", "stbl")!!
            stbl.children!!.removeAll { it.type == "stco" || it.type == "co64" || it.type == "stsc" }
            stbl.children += Mp4Box("stsc", ByteBuffer.allocate(20).putInt(4, 1).putInt(8, 1).putInt(12, 1).putInt(16, 1).array())
            Mp4Box("co64", ByteBuffer.allocate(8 + 8 * samplesOf[i].size).putInt(4, samplesOf[i].size).array()).also { stbl.children += it }
        }
        moov.children!!.removeAll { it.type != "mvhd" }
        moov.children += tracks.map { it.first } + listOfNotNull(metadata)
        val mvhd = moov.child("mvhd")!!
        mvhd.buffer.putInt(mvhd.content.size - 4, tracks.size + 1) // next track id

        val fileType = Mp4Box("ftyp", "isom".toByteArray() + byteArrayOf(0, 0, 2, 0) + "isomiso2mp41".toByteArray()).toBytes()
        // moov before the data (the size of its tables is already final): a player can start before having the whole file
        val dataStart = fileType.size + moov.toBytes().size + 16L
        // both tracks interleaved by time, so that a player doesn't have to jump back and forth in the file
        val ordered = samplesOf.flatMapIndexed { t, samples -> samples.mapIndexed { i, sample -> Triple(t, i, sample) } }.sortedBy { it.third.startS }
        var position = dataStart
        for ((t, i, sample) in ordered) {
            offsetTables[t].buffer.putLong(8 + 8 * i, position)
            position += sample.size
        }
        RandomAccessFile(target, "rw").use { out ->
            out.setLength(0)
            out.write(fileType)
            out.write(moov.toBytes())
            out.write(ByteBuffer.allocate(16).putInt(1).put("mdat".toByteArray()).putLong(position - dataStart + 16).array())
            val buffer = ByteArray(1 shl 20)
            for ((_, _, sample) in ordered) {
                sample.file.seek(sample.offset)
                var left = sample.size
                while (left > 0) {
                    val count = minOf(left, buffer.size.toLong()).toInt()
                    sample.file.readFully(buffer, 0, count)
                    out.write(buffer, 0, count)
                    left -= count
                }
            }
        }
    }
}
