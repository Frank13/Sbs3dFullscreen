import fr.camera3d.camera.feature_edit.videoalign.Mp4Box
import fr.camera3d.camera.feature_edit.videoalign.Mp4Metadata
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Covers the metadata of the left and right videos copied to the aligned one. */
class Mp4MetadataTest {
    private fun text(type: String, value: String): Mp4Box {
        val bytes = value.toByteArray()
        return Mp4Box("\u00A9$type", ByteBuffer.allocate(4 + bytes.size).putShort(bytes.size.toShort()).putShort(0x15C7).put(bytes).array())
    }

    private fun udta(vararg entries: Mp4Box) = Mp4Box("udta", Mp4Box.toBytes(entries.toList()))

    /** Like Android ([version] empty) or like the mp4 standard (4 bytes). */
    private fun meta(vararg values: Pair<String, String>, version: ByteArray = ByteArray(0)): Mp4Box {
        val names = values.map { Mp4Box("mdta", it.first.toByteArray()) }
        val keys = Mp4Box("keys", ByteBuffer.allocate(8).putInt(4, values.size).array() + Mp4Box.toBytes(names))
        val items = values.mapIndexed { i, (_, value) ->
            val data = Mp4Box("data", byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0) + value.toByteArray())
            Mp4Box(String(byteArrayOf(0, 0, 0, (i + 1).toByte()), Charsets.ISO_8859_1), data.toBytes())
        }
        val handler = Mp4Box("hdlr", ByteArray(8) + "mdta".toByteArray() + ByteArray(13))
        return Mp4Box("meta", version + Mp4Box.toBytes(listOf(handler, keys, Mp4Box("ilst", Mp4Box.toBytes(items)))))
    }

    private fun merged(left: List<Mp4Box>, right: List<Mp4Box>): Map<String, String?> {
        val result = Mp4Metadata.merge(listOf(left, right))!!
        assertEquals("meta", result.type)
        return Mp4Metadata.textsOf(listOf(result))
    }

    private val location = "com.apple.quicktime.location.ISO6709"
    private val appleModel = "com.apple.quicktime.model"
    private val androidModel = "com.android.model"

    @Test
    fun `the left metadata become a list of keys with both models`() {
        val left = listOf(udta(text("xyz", "+48.85+002.35/"), text("mod", "SM-S911B")))
        val right = listOf(udta(text("xyz", "+10.00+010.00/"), text("mod", "Pixel 9")))
        assertEquals(mapOf<String, String?>(location to "+48.85+002.35/", appleModel to "SM-S911B + Pixel 9"), merged(left, right))
    }

    @Test
    fun `an existing list of keys is kept, in both variants, and completed with udta`() {
        for (version in listOf(ByteArray(0), ByteArray(4))) {
            val left = listOf(meta("com.android.version" to "16", androidModel to "SM-S911B", version = version), udta(text("xyz", "+48.85+002.35/")))
            assertEquals(
                mapOf<String, String?>("com.android.version" to "16", androidModel to "SM-S911B + Pixel 9", location to "+48.85+002.35/"),
                merged(left, listOf(udta(text("mod", "Pixel 9")))),
            )
            val alone = meta("com.android.version" to "16", version = version)
            assertContentEquals(alone.toBytes(), Mp4Metadata.merge(listOf(listOf(alone)))!!.toBytes())
        }
    }

    @Test
    fun `the values nested in udta and the unknown ones are kept too`() {
        val title = Mp4Box("data", byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0) + "Christmas".toByteArray())
        val nested = Mp4Box("meta", ByteArray(4) + Mp4Box.toBytes(listOf(
            Mp4Box("hdlr", ByteArray(8) + "mdir".toByteArray() + ByteArray(13)),
            Mp4Box("ilst", Mp4Box("\u00A9nam", title.toBytes()).toBytes()),
        )))
        val result = Mp4Metadata.merge(listOf(listOf(udta(nested, Mp4Box("smta", byteArrayOf(1, 2, 3, 4, 5))))))!!
        assertEquals(mapOf("com.apple.quicktime.title" to "Christmas", "udta.smta" to null), Mp4Metadata.textsOf(listOf(result)))
        assertTrue(String(byteArrayOf(1, 2, 3, 4, 5), Charsets.ISO_8859_1) in String(result.toBytes(), Charsets.ISO_8859_1))
    }

    @Test
    fun `a model known by a single video or shared by both isn't repeated`() {
        val place = listOf(udta(text("xyz", "+48.85+002.35/")))
        val pixel = listOf(udta(text("mod", "Pixel 9")))
        assertEquals(mapOf<String, String?>(location to "+48.85+002.35/", appleModel to "Pixel 9"), merged(place, pixel))
        assertEquals(mapOf<String, String?>(appleModel to "Pixel 9"), merged(pixel, pixel))
    }

    @Test
    fun `the right metadata are used when the left video has none`() {
        assertEquals(mapOf<String, String?>(location to "+48.85+002.35/"), merged(emptyList(), listOf(udta(text("xyz", "+48.85+002.35/")))))
        assertNull(Mp4Metadata.merge(listOf(emptyList(), listOf(udta()))))
    }
}
