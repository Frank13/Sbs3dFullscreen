package fr.camera3d.camera.feature_edit.videoalign

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import java.nio.ByteBuffer

/**
 * The metadata of a whole mp4 (place, maker, model, Android version...). Phones write them in one or both of these
 * boxes of "moov":
 * - "meta": a list of names ("keys"), such as com.android.model, and their values ("ilst")
 * - "udta", older: texts whose type starts with ©, other boxes, and sometimes a nested "meta", whose values can have
 *   the same types instead of names
 *
 * The aligned video always gets a list of keys, never "udta". All the metadata are copied, even the unknown ones.
 */
internal object Mp4Metadata {
    /** @param content : of the item of "ilst", that is to say one or several "data" boxes */
    private class Entry(val key: String, val content: ByteArray)

    /** The keys and values of a video, and what else its list of keys came with. */
    private class Metadata(val entries: List<Entry>, val keyList: KeyList?)
    private class KeyList(val header: ByteArray, val otherBoxes: List<Mp4Box>)

    private const val MODEL_KEY_SUFFIX = ".model"
    private const val APPLE = "com.apple.quicktime."
    private const val UTF8_VALUE = 1
    private const val RAW_VALUE = 0

    /** The names of the usual © types. The other boxes get their type after [OTHER_PREFIX]. */
    private val keysOfTypes = mapOf(
        "xyz" to "location.ISO6709", "mak" to "make", "mod" to "model", "swr" to "software", "day" to "creationdate",
        "nam" to "title", "cmt" to "comment", "des" to "description", "inf" to "information", "key" to "keywords",
        "aut" to "author", "ART" to "artist", "alb" to "album", "gen" to "genre", "cpy" to "copyright",
        "dir" to "director", "prd" to "producer", "yyy" to "year",
    ).entries.associate { (type, name) -> "\u00A9$type" to APPLE + name }
    private const val OTHER_PREFIX = "udta."

    /**
     * @param sources : content of the "moov" boxes, by order of preference
     * @return the metadata of the first source that has some, with the models of all the sources; null if there are none
     */
    fun merge(sources: List<List<Mp4Box>>): Mp4Box? {
        val candidates = sources.map(::read)
        val chosen = candidates.firstOrNull { it.entries.isNotEmpty() } ?: return null
        // two phones of the same model: only once
        val model = candidates.mapNotNull { modelOf(it.entries) }.distinct().joinToString(" + ")
        val entries = when {
            model.isEmpty() -> chosen.entries
            modelOf(chosen.entries) != null -> chosen.entries.map { if (modelIn(it) != null) Entry(it.key, value(UTF8_VALUE, model.toByteArray())) else it }
            else -> chosen.entries + candidates.firstNotNullOf { c -> c.entries.firstOrNull { modelIn(it) != null } }
        }
        return write(entries, chosen.keyList)
    }

    /** The texts of a video by key, for the tests. */
    fun textsOf(moov: List<Mp4Box>): Map<String, String?> = read(moov).entries.associate { it.key to textOf(it) }

    // ---------------------------------------------------------------- reading

    private fun read(moov: List<Mp4Box>): Metadata {
        val entries = mutableListOf<Entry>()
        var keyList: KeyList? = null
        moov.filter { it.type == "meta" }.forEach { readMeta(it, entries)?.let { list -> keyList = list } }
        moov.filter { it.type == "udta" }.forEach { readUdta(it, entries) }
        return Metadata(entries, keyList)
    }

    /** Unlike the values of a list of keys, those of "udta" are only added if their name isn't already known. */
    private fun MutableList<Entry>.addNew(key: String, content: ByteArray) {
        if (none { it.key == key }) add(Entry(key, content))
    }

    private fun readUdta(udta: Mp4Box, entries: MutableList<Entry>) {
        for (box in Mp4Box.parse(udta.content)) {
            if (box.type == "meta") {
                readMeta(box, entries)
                continue
            }
            val key = keysOfTypes[box.type]
            // length, language, text
            val length = if (box.content.size < 4) 0 else box.buffer.getShort(0).toInt() and 0xFFFF
            if (key != null && length in 1..box.content.size - 4) entries.addNew(key, value(UTF8_VALUE, box.content.copyOfRange(4, 4 + length)))
            else entries.addNew(OTHER_PREFIX + box.type, value(RAW_VALUE, box.content))
        }
    }

    /** @return non-null if [meta] is a list of keys */
    private fun readMeta(meta: Mp4Box, entries: MutableList<Entry>): KeyList? {
        // 4 bytes (version and flags) before the first box in the mp4 standard, none in QuickTime's nor Android's variant
        val content = meta.content
        val headerSize = if (content.size >= 8 && String(content, 4, 4, Charsets.ISO_8859_1) == "hdlr") 0 else minOf(4, content.size)
        val boxes = Mp4Box.parse(content.copyOfRange(headerSize, content.size))
        val items = boxes.firstOrNull { it.type == "ilst" }?.let { Mp4Box.parse(it.content) }.orEmpty()
        val others = boxes.filter { it.type != "keys" && it.type != "ilst" }
        val keys = boxes.firstOrNull { it.type == "keys" }?.let(::readKeys)
        if (keys == null) {
            items.forEach { entries.addNew(keysOfTypes[it.type] ?: (OTHER_PREFIX + it.type), it.content) }
            others.filter { it.type != "hdlr" && it.type != "free" }.forEach { entries.addNew(OTHER_PREFIX + it.type, value(RAW_VALUE, it.content)) }
            return null
        }
        for (item in items) {
            // the type of an item is the position of its name, from 1
            val number = ByteBuffer.wrap(item.type.toByteArray(Charsets.ISO_8859_1)).getInt()
            keys.getOrNull(number - 1)?.let { entries += Entry(it, item.content) }
        }
        return KeyList(content.copyOf(headerSize), others)
    }

    private fun readKeys(box: Mp4Box): List<String> {
        val keys = mutableListOf<String>()
        var position = 8
        while (position + 8 <= box.content.size) {
            val size = box.buffer.getInt(position)
            if (size < 8 || size > box.content.size - position) break
            keys += String(box.content, position + 8, size - 8, Charsets.UTF_8).trimEnd('\u0000')
            position += size
        }
        return keys
    }

    private fun modelOf(entries: List<Entry>): String? = entries.firstNotNullOfOrNull(::modelIn)
    private fun modelIn(entry: Entry): String? = if (entry.key.endsWith(MODEL_KEY_SUFFIX)) textOf(entry)?.trim()?.ifEmpty { null } else null

    private fun textOf(entry: Entry): String? = Mp4Box.parse(entry.content)
        .firstOrNull { it.type == "data" && it.content.size >= 8 && it.buffer.getInt(0) == UTF8_VALUE }
        ?.let { String(it.content, 8, it.content.size - 8, Charsets.UTF_8).trimEnd('\u0000') }

    // ---------------------------------------------------------------- writing

    /** A "data" box: kind of value, language (any), value. */
    private fun value(kind: Int, bytes: ByteArray): ByteArray =
        Mp4Box("data", ByteBuffer.allocate(8 + bytes.size).putInt(kind).putInt(0).put(bytes).array()).toBytes()

    private fun write(entries: List<Entry>, original: KeyList?): Mp4Box {
        val names = entries.map { it.key }.distinct()
        val keys = Mp4Box("keys", ByteBuffer.allocate(8).putInt(4, names.size).array() + Mp4Box.toBytes(names.map { Mp4Box("mdta", it.toByteArray()) }))
        val values = Mp4Box("ilst", Mp4Box.toBytes(entries.map {
            Mp4Box(String(ByteBuffer.allocate(4).putInt(names.indexOf(it.key) + 1).array(), Charsets.ISO_8859_1), it.content)
        }))
        // version, reserved, kind of metadata, reserved, empty name
        val handler = Mp4Box("hdlr", ByteArray(8) + "mdta".toByteArray() + ByteArray(13))
        val (first, last) = (original?.otherBoxes ?: listOf(handler)).partition { it.type == "hdlr" }
        return Mp4Box("meta", (original?.header ?: ByteArray(0)) + Mp4Box.toBytes(first + keys + values + last))
    }
}
