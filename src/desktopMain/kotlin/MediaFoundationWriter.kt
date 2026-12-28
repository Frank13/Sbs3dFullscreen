import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import org.opencv.core.Mat
import fr.camera3d.camera.feature_edit.videoalign.VideoColors
import fr.camera3d.camera.feature_edit.videoalign.VideoFrameWriter
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.roundToInt

/**
 * H.264 mp4 encoder of Windows itself (Media Foundation's sink writer), called through JNA like Vlc.kt: nothing to
 * bundle nor any GPL encoder. Not OpenCV's VideoWriter, which can't open a path with non-ASCII characters and
 * doesn't keep the time of each frame. Must be used on a single thread. Every failure is an IOException, e.g. on a
 * Windows "N" edition without its Media Feature Pack.
 */
class MediaFoundationWriter(file: File, private val width: Int, private val height: Int, fps: Double) : VideoFrameWriter {
    private var writer: Pointer? = null
    private var stream = 0
    private var comInitialized = false
    private var started = false
    private val nv12 = ByteArray(width * height * 3 / 2)
    private val frameDuration = (1e7 / fps).toLong()

    init {
        try {
            comInitialized = ole32.getFunction("CoInitializeEx").invokeInt(arrayOf(null, 0)) >= 0 // multithreaded
            check(mfplat.getFunction("MFStartup").invokeInt(arrayOf(0x00020070, 0)), "MFStartup")
            started = true
            // Some graphics drivers have no H.264 encoder or refuse such a large image: Windows' own software one then.
            try {
                open(file, fps, hardware = true)
            } catch (_: IOException) {
                releaseWriter()
                open(file, fps, hardware = false)
            }
        } catch (e: UnsatisfiedLinkError) {
            close()
            throw IOException("Media Foundation is not available", e)
        } catch (e: IOException) {
            close()
            throw e
        }
    }

    private fun open(file: File, fps: Double, hardware: Boolean) {
        val attributes = create("MFCreateAttributes") { arrayOf(it, 1) }
        try {
            attributes.setInt(HardwareTransforms, if (hardware) 1 else 0)
            val result = PointerByReference()
            check(mfreadwrite.getFunction("MFCreateSinkWriterFromURL")
                .invokeInt(arrayOf(WString(file.absolutePath), null, attributes, result)), "MFCreateSinkWriterFromURL")
            writer = result.value
        } finally {
            attributes.release()
        }
        val writer = writer!!
        val output = videoType(H264, fps)
        try {
            output.setInt(AverageBitrate, (width.toDouble() * height * fps * BitsPerPixel).roundToInt().coerceIn(8_000_000, 80_000_000))
            output.setInt(Mpeg2Profile, 100) // High
            val index = IntByReference()
            check(writer.call(3, output, index), "AddStream")
            stream = index.value
        } finally {
            output.release()
        }
        val input = videoType(Nv12, fps)
        try {
            input.setInt(DefaultStride, width)
            check(writer.call(4, stream, input, null), "SetInputMediaType")
        } finally {
            input.release()
        }
        check(writer.call(5), "BeginWriting")
    }

    private fun videoType(subtype: Memory, fps: Double): Pointer {
        val type = create("MFCreateMediaType") { arrayOf(it) }
        type.setGuid(MajorType, Video)
        type.setGuid(Subtype, subtype)
        type.setLong(FrameSize, pair(width, height))
        type.setLong(FrameRate, pair((fps * 1000).roundToInt(), 1000))
        type.setLong(PixelAspectRatio, pair(1, 1))
        type.setInt(InterlaceMode, 2) // progressive
        // BT.709, 16-235: see Colors
        type.setInt(YuvMatrix, 1)
        type.setInt(VideoPrimaries, 2)
        type.setInt(TransferFunction, 5)
        type.setInt(NominalRange, 2)
        return type
    }

    override fun write(sideBySide: Mat, timeUs: Long) {
        Colors.bgrToNv12(sideBySide, nv12)
        val buffer = create("MFCreateMemoryBuffer") { arrayOf(nv12.size, it) }
        try {
            val address = PointerByReference()
            check(buffer.call(3, address, null, null), "Lock")
            address.value.write(0, nv12, 0, nv12.size)
            check(buffer.call(4), "Unlock")
            check(buffer.call(6, nv12.size), "SetCurrentLength")
            val sample = create("MFCreateSample") { arrayOf(it) }
            try {
                check(sample.call(42, buffer), "AddBuffer")
                check(sample.call(36, timeUs * 10), "SetSampleTime") // unit: 100 ns
                check(sample.call(38, frameDuration), "SetSampleDuration")
                check(writer!!.call(6, stream, sample), "WriteSample") // waits when the encoder is late
            } finally {
                sample.release()
            }
        } finally {
            buffer.release()
        }
    }

    override fun finish() {
        check(writer!!.call(11), "Finalize")
    }

    private fun releaseWriter() {
        writer?.release()
        writer = null
    }

    override fun close() {
        releaseWriter()
        if (started) mfplat.getFunction("MFShutdown").invokeInt(emptyArray())
        started = false
        if (comInitialized) ole32.getFunction("CoUninitialize").invoke(emptyArray())
        comInitialized = false
    }

    private companion object {
        val Colors = VideoColors(bt601 = false, fullRange = false)
        /** H.264 needs more than the HEVC of the phones for the same quality. */
        const val BitsPerPixel = 0.3

        val ole32: NativeLibrary by lazy { NativeLibrary.getInstance("ole32") }
        val mfplat: NativeLibrary by lazy { NativeLibrary.getInstance("mfplat") }
        val mfreadwrite: NativeLibrary by lazy { NativeLibrary.getInstance("mfreadwrite") }

        // mfapi.h / mfreadwrite.h
        val HardwareTransforms = guid("a634a91c-822b-41b9-a494-4de4643612b0")
        val MajorType = guid("48eba18e-f8c9-4687-bf11-0a74c9f96a8f")
        val Subtype = guid("f7e34c9a-42e8-4714-b74b-cb29d72c35e5")
        val AverageBitrate = guid("20332624-fb0d-4d9e-bd0d-cbf6786c102e")
        val InterlaceMode = guid("e2724bb8-e676-4806-b4b2-a8d6efb44ccd")
        val FrameSize = guid("1652c33d-d6b2-4012-b834-72030849a37d")
        val FrameRate = guid("c459a2e8-3d2c-4e44-b132-fee5156c7bb0")
        val PixelAspectRatio = guid("c6376a1e-8d0a-4027-be45-6d9a0ad39bb6")
        val DefaultStride = guid("644b4e48-1e02-4516-b0eb-c01ca9d49ac6")
        val Mpeg2Profile = guid("ad76a80b-2d5c-4e0b-b375-64e520137036")
        val YuvMatrix = guid("3e23d450-2c75-4d25-a00e-b91670d12327")
        val VideoPrimaries = guid("dbfbe4d7-0740-4ee0-8192-850ab0e21935")
        val TransferFunction = guid("5fb0fce9-be5c-4935-a811-ec838f8eed93")
        val NominalRange = guid("c21b8ee5-b956-4071-8daf-325edf5cab11")
        val Video = guid("73646976-0000-0010-8000-00aa00389b71")
        val H264 = guid("34363248-0000-0010-8000-00aa00389b71")
        val Nv12 = guid("3231564e-0000-0010-8000-00aa00389b71")

        fun guid(text: String): Memory {
            val uuid = UUID.fromString(text)
            return Memory(16).apply {
                setInt(0, (uuid.mostSignificantBits ushr 32).toInt())
                setShort(4, (uuid.mostSignificantBits ushr 16).toShort())
                setShort(6, uuid.mostSignificantBits.toShort())
                for (i in 0 until 8) setByte(8L + i, (uuid.leastSignificantBits ushr (56 - 8 * i)).toByte())
            }
        }

        fun pair(high: Int, low: Int): Long = (high.toLong() shl 32) or low.toLong()

        fun check(result: Int, step: String) {
            if (result < 0) throw IOException("Media Foundation: $step failed (0x${result.toUInt().toString(16)})")
        }

        /** Calls one of mfplat's creation functions, whose arguments include the address that receives the object. */
        fun create(function: String, arguments: (PointerByReference) -> Array<Any?>): Pointer {
            val result = PointerByReference()
            check(mfplat.getFunction(function).invokeInt(arguments(result)), function)
            return result.value
        }

        /** Calls the method at [index] in the virtual table of a COM object. */
        fun Pointer.call(index: Int, vararg arguments: Any?): Int =
            Function.getFunction(getPointer(0).getPointer(index * 8L), Function.ALT_CONVENTION).invokeInt(arrayOf(this, *arguments))

        // IUnknown / IMFAttributes
        fun Pointer.release() { call(2) }
        fun Pointer.setInt(key: Memory, value: Int) = check(call(21, key, value), "SetUINT32")
        fun Pointer.setLong(key: Memory, value: Long) = check(call(22, key, value), "SetUINT64")
        fun Pointer.setGuid(key: Memory, value: Memory) = check(call(24, key, value), "SetGUID")
    }
}
