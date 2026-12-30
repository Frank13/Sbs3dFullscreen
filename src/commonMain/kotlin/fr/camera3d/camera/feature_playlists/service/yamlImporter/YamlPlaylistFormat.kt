package fr.camera3d.camera.feature_playlists.service.yamlImporter

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import fr.camera3d.camera.feature_playlists.domain.CreditsPlacement
import fr.camera3d.camera.feature_playlists.domain.FullscreenScroll
import fr.camera3d.camera.feature_playlists.domain.Playlist
import fr.camera3d.camera.feature_playlists.domain.PlaylistFonts
import fr.camera3d.camera.feature_playlists.domain.TextFontFamily
import fr.camera3d.camera.feature_playlists.domain.TextStyleConfig
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.api.lowlevel.Compose
import org.snakeyaml.engine.v2.nodes.MappingNode
import org.snakeyaml.engine.v2.nodes.Node
import org.snakeyaml.engine.v2.nodes.ScalarNode
import org.snakeyaml.engine.v2.nodes.SequenceNode
import org.snakeyaml.engine.v2.nodes.Tag

/**
 * DEFINITION OF THE YAML FORMAT TO STORE PLAYLISTS
 * serialize and deserialize functions from Playlist to YAML and vice versa
 *
 * to change the YAML index file format
 * 1) change YamlPlaylistPhotoV1 or YamlPlaylistV1
 * 2) change PlaylistItem or PlaylistState
 * 3) change createFromYamlPlaylist() in PlaylistViewModel.kt
 */

/**
 * YAML definition for playlist items
 */
data class YamlPlaylistItemV1(val filename : String,
                              val comment : String = "",
                              val commentAnchor : String = "",
                              val commentColor : String = "",
                              val commentZ : Float = 0f,
                              val transition : String = "",
                              val duration : Int = -1,
                              val isHalfWidth : Boolean = false,
                              val isVideo : Boolean = false,
                              val isMuted : Boolean = false,
                              val fullscreenScroll : String = "", // FullscreenScroll name, "" means NONE
                              val commentStyle : YamlTextStyleV1? = null) // null: legacy comment look, see PlaylistItem.commentStyle

/** Converts the YAML fullscreenScroll value to its enum, NONE for a missing or unknown value */
fun String.toFullscreenScroll() : FullscreenScroll =
    runCatching { FullscreenScroll.valueOf(this) }.getOrDefault(FullscreenScroll.NONE)

/** Converts the YAML creditsPlacement value to its enum, END_SLIDE for a missing or unknown value */
fun String.toCreditsPlacement() : CreditsPlacement =
    runCatching { CreditsPlacement.valueOf(this) }.getOrDefault(CreditsPlacement.END_SLIDE)

/**
 * Returns [s] as a YAML double-quoted scalar, escaping backslashes, quotes and line breaks
 * so that a multi-line text (e.g. the credits) fits on a single YAML line
 */
fun yamlDoubleQuoted(s: String) : String =
    "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "").replace("\n", "\\n") + "\""

/**
 * YAML definition for a title/subtitle/credits text style. All fields are nullable: a missing field
 * means "inherit the built-in default" (TextStyleConfig.TITLE_DEFAULT / SUBTITLE_DEFAULT / CREDITS_DEFAULT).
 */
data class YamlTextStyleV1(val font : String? = null, // generic family keyword (TextFontFamily.keyword), e.g. "serif", or Google font name
                           val fontFamily : String? = null, // legacy, read-only: TextFontFamily name, e.g. "SERIF"
                           val fontSizePercent : Float? = null, // % of slide height
                           val fontSizeSp : Float? = null, // legacy, read-only: converted to a % on import
                           val bold : Boolean? = null,
                           val italic : Boolean? = null,
                           val underline : Boolean? = null,
                           val colorHex : String? = null,
                           val backgroundColorHex : String? = null,
                           val backgroundOpacityPercent : Float? = null,
                           val topPercent : Float? = null,
                           val leftPercent : Float? = null,
                           val rightPercent : Float? = null,
                           val bottomPercent : Float? = null,
                           val shadow : Boolean? = null,
                           val shadowDepthPercent : Float? = null,
                           val shadowColorHex : String? = null)

fun YamlTextStyleV1?.toTextStyleConfig(default: TextStyleConfig) : TextStyleConfig {
    if (this == null) return default
    return TextStyleConfig(
        fontFamily = font?.let { TextFontFamily.fromKeyword(it) }
            ?: fontFamily?.let { runCatching { TextFontFamily.valueOf(it) }.getOrNull() }
            ?: default.fontFamily,
        // legacy sp -> % assuming a ~360dp slide height (24sp ~ 6.7%)
        fontSizePercent = fontSizePercent ?: fontSizeSp?.let { it / 3.6f } ?: default.fontSizePercent,
        bold = bold ?: default.bold,
        italic = italic ?: default.italic,
        underline = underline ?: default.underline,
        colorHex = colorHex ?: default.colorHex,
        backgroundColorHex = backgroundColorHex ?: default.backgroundColorHex,
        backgroundOpacityPercent = backgroundOpacityPercent ?: default.backgroundOpacityPercent,
        topPercent = topPercent ?: default.topPercent,
        leftPercent = leftPercent ?: default.leftPercent,
        rightPercent = rightPercent ?: default.rightPercent,
        bottomPercent = bottomPercent ?: default.bottomPercent,
        shadow = shadow ?: default.shadow,
        shadowDepthPercent = shadowDepthPercent ?: default.shadowDepthPercent,
        shadowColorHex = shadowColorHex ?: default.shadowColorHex,
        googleFont = font?.trim()?.takeIf { it.isNotEmpty() && TextFontFamily.fromKeyword(it) == null },
    )
}

/**
 * Returns a nested-YAML block (e.g. "titleStyle :\n  fontSizePercent : 8\n") with only the fields
 * that differ from [default], or "" if the style is identical to the default. [indent] prefixes every
 * line, to nest the block in a list item (e.g. a photo's commentStyle).
 */
fun TextStyleConfig.toYamlBlock(blockName: String, default: TextStyleConfig, indent: String = "") : String {
    val fields = (if (fontName != default.fontName) {"$indent  font : ${yamlDoubleQuoted(fontName)}\n"} else {""}) +
            (if (fontSizePercent != default.fontSizePercent) {"$indent  fontSizePercent : $fontSizePercent\n"} else {""}) +
            (if (bold != default.bold) {"$indent  bold : $bold\n"} else {""}) +
            (if (italic != default.italic) {"$indent  italic : $italic\n"} else {""}) +
            (if (underline != default.underline) {"$indent  underline : $underline\n"} else {""}) +
            (if (colorHex != default.colorHex) {"$indent  colorHex : \"$colorHex\"\n"} else {""}) +
            (if (backgroundColorHex != default.backgroundColorHex) {"$indent  backgroundColorHex : \"$backgroundColorHex\"\n"} else {""}) +
            (if (backgroundOpacityPercent != default.backgroundOpacityPercent) {"$indent  backgroundOpacityPercent : $backgroundOpacityPercent\n"} else {""}) +
            (if (topPercent != default.topPercent) {"$indent  topPercent : $topPercent\n"} else {""}) +
            (if (leftPercent != default.leftPercent) {"$indent  leftPercent : $leftPercent\n"} else {""}) +
            (if (rightPercent != default.rightPercent) {"$indent  rightPercent : $rightPercent\n"} else {""}) +
            (if (bottomPercent != default.bottomPercent) {"$indent  bottomPercent : $bottomPercent\n"} else {""}) +
            (if (shadow != default.shadow) {"$indent  shadow : $shadow\n"} else {""}) +
            (if (shadowDepthPercent != default.shadowDepthPercent) {"$indent  shadowDepthPercent : $shadowDepthPercent\n"} else {""}) +
            (if (shadowColorHex != default.shadowColorHex) {"$indent  shadowColorHex : \"$shadowColorHex\"\n"} else {""})
    return if (fields.isEmpty()) {""} else {"$indent$blockName :\n$fields"}
}

/**
 * YAML definition for playlists
 */
data class YamlPlaylistV1(val formatVersion : Float,
                          val name : String ,
                          val defaultDuration : Long = 2000,
                          val defaultTransition : String = "",
                          val soundFilename : String = "",
                          val subtitle : String = "",
                          val titleZ : Float = 0f,
                          val subtitleZ : Float = 0f,
                          val titleStyle : YamlTextStyleV1? = null,
                          val subtitleStyle : YamlTextStyleV1? = null,
                          val isAutomated : Boolean = true,
                          val scrollSpeedLimitPercent : Float = 5f, // % of the screen per second
                          val soundtrack : List<String> = listOf(), // mp3 filenames played one after the other
                          val credits : String = "", // multi-line, written with \n escapes
                          val creditsZ : Float = 0f,
                          val creditsStyle : YamlTextStyleV1? = null,
                          val creditsPlacement : String = "", // CreditsPlacement name, "" means END_SLIDE
                          val isCommentTts : Boolean = false, // photo comments read aloud during the slideshow
                          val ttsLanguage : String = "", // BCP 47 tag of the text-to-speech voice, "" for the device language
                          val embedFonts : Boolean = false, // font files copied into the playlist folder, see PlaylistFonts
                          val photos : List<YamlPlaylistItemV1> = listOf() // list of the playlist photos
)

fun getYamlPlaylistFromYaml(yamlDocument : String): YamlPlaylistV1{
    // Unknown properties are ignored, not fatal: an index written by a newer app version (CameraSync3D or
    // SBS 3D Viewer) that added a field must still load here - otherwise the parse failure made
    // Playlist.loadPlaylist fall back to a bare disk scan, and the next save wiped the whole index.
    // The YAML is read as a tree and mapped by hand: a malformed optional field gets its default value instead of
    // losing the whole index.
    val root = Compose(LoadSettings.builder().build()).composeAllFromString(yamlDocument).firstOrNull()
    if (root !is MappingNode) throw Exception("playlist index is not a YAML mapping")
    val playlist = root.toYamlPlaylistV1()
    if (playlist.formatVersion != 1.0f){
        throw Exception("expected version 1.0")
    }
    else{
        return playlist
    }
}

private fun Node.toYamlPlaylistV1(): YamlPlaylistV1 {
    val d = YamlPlaylistV1(formatVersion = 1.0f, name = "") // only used for the default values
    return YamlPlaylistV1(
        formatVersion = floatOrNull("formatVersion") ?: throw Exception("missing formatVersion"),
        name = stringOrNull("name") ?: throw Exception("missing name"),
        defaultDuration = longOrNull("defaultDuration") ?: d.defaultDuration,
        defaultTransition = stringOrNull("defaultTransition") ?: d.defaultTransition,
        soundFilename = stringOrNull("soundFilename") ?: d.soundFilename,
        subtitle = stringOrNull("subtitle") ?: d.subtitle,
        titleZ = floatOrNull("titleZ") ?: d.titleZ,
        subtitleZ = floatOrNull("subtitleZ") ?: d.subtitleZ,
        titleStyle = prop("titleStyle")?.toYamlTextStyleV1(),
        subtitleStyle = prop("subtitleStyle")?.toYamlTextStyleV1(),
        isAutomated = booleanOrNull("isAutomated") ?: d.isAutomated,
        scrollSpeedLimitPercent = floatOrNull("scrollSpeedLimitPercent") ?: d.scrollSpeedLimitPercent,
        soundtrack = (prop("soundtrack") as? SequenceNode)?.value?.mapNotNull { it.scalarString() } ?: d.soundtrack,
        credits = stringOrNull("credits") ?: d.credits,
        creditsZ = floatOrNull("creditsZ") ?: d.creditsZ,
        creditsStyle = prop("creditsStyle")?.toYamlTextStyleV1(),
        creditsPlacement = stringOrNull("creditsPlacement") ?: d.creditsPlacement,
        isCommentTts = booleanOrNull("isCommentTts") ?: d.isCommentTts,
        ttsLanguage = stringOrNull("ttsLanguage") ?: d.ttsLanguage,
        embedFonts = booleanOrNull("embedFonts") ?: d.embedFonts,
        photos = (prop("photos") as? SequenceNode)?.value?.map { it.toYamlPlaylistItemV1() } ?: d.photos,
    )
}

private fun Node.toYamlPlaylistItemV1(): YamlPlaylistItemV1 {
    val d = YamlPlaylistItemV1(filename = "") // only used for the default values
    return YamlPlaylistItemV1(
        filename = stringOrNull("filename") ?: throw Exception("missing photo filename"),
        comment = stringOrNull("comment") ?: d.comment,
        commentAnchor = stringOrNull("commentAnchor") ?: d.commentAnchor,
        commentColor = stringOrNull("commentColor") ?: d.commentColor,
        commentZ = floatOrNull("commentZ") ?: d.commentZ,
        transition = stringOrNull("transition") ?: d.transition,
        duration = intOrNull("duration") ?: d.duration,
        isHalfWidth = booleanOrNull("isHalfWidth") ?: d.isHalfWidth,
        isVideo = booleanOrNull("isVideo") ?: d.isVideo,
        isMuted = booleanOrNull("isMuted") ?: d.isMuted,
        fullscreenScroll = stringOrNull("fullscreenScroll") ?: d.fullscreenScroll,
        commentStyle = prop("commentStyle")?.toYamlTextStyleV1(),
    )
}

/** "commentStyle : {}" gives a style with only defaults (not null), see PlaylistToYAML */
private fun Node.toYamlTextStyleV1(): YamlTextStyleV1? {
    if (this !is MappingNode) return null
    return YamlTextStyleV1(
        font = stringOrNull("font"),
        fontFamily = stringOrNull("fontFamily"),
        fontSizePercent = floatOrNull("fontSizePercent"),
        fontSizeSp = floatOrNull("fontSizeSp"),
        bold = booleanOrNull("bold"),
        italic = booleanOrNull("italic"),
        underline = booleanOrNull("underline"),
        colorHex = stringOrNull("colorHex"),
        backgroundColorHex = stringOrNull("backgroundColorHex"),
        backgroundOpacityPercent = floatOrNull("backgroundOpacityPercent"),
        topPercent = floatOrNull("topPercent"),
        leftPercent = floatOrNull("leftPercent"),
        rightPercent = floatOrNull("rightPercent"),
        bottomPercent = floatOrNull("bottomPercent"),
        shadow = booleanOrNull("shadow"),
        shadowDepthPercent = floatOrNull("shadowDepthPercent"),
        shadowColorHex = stringOrNull("shadowColorHex"),
    )
}

/** value of property [name] (the last one if duplicated), null if absent or YAML null (e.g. "comment :" with no value) */
private fun Node.prop(name: String): Node? =
    (this as? MappingNode)?.value?.lastOrNull { (it.keyNode as? ScalarNode)?.value == name }?.valueNode?.takeUnless { it.tag == Tag.NULL }

/** text of a scalar node (a number or boolean gives its YAML text), null for YAML null, a mapping or a list */
private fun Node.scalarString(): String? = (this as? ScalarNode)?.takeUnless { it.tag == Tag.NULL }?.value

private fun Node.stringOrNull(name: String): String? = prop(name)?.scalarString()

private fun Node.floatOrNull(name: String): Float? = stringOrNull(name)?.trim()?.toFloatOrNull()

private fun Node.intOrNull(name: String): Int? =
    stringOrNull(name)?.trim()?.let { it.toIntOrNull() ?: it.toDoubleOrNull()?.toInt() }

private fun Node.longOrNull(name: String): Long? =
    stringOrNull(name)?.trim()?.let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() }

private fun Node.booleanOrNull(name: String): Boolean? = stringOrNull(name)?.trim()?.lowercase()?.toBooleanStrictOrNull()

/**
 * Returns a YAML string representing the Playlist. Every user-provided string goes through
 * [yamlDoubleQuoted]: a raw `"` (e.g. in a comment) or `\` would otherwise produce an index that no
 * longer parses, losing the whole playlist metadata on the next load.
 */
fun PlaylistToYAML(p: Playlist) : String{
    val playlistCore = "# Playlist index for CameraSync3D\n" +
            "formatVersion : 1.0\n" +
            "name : ${yamlDoubleQuoted(p.name)}\n" +
            "defaultDuration : ${p.defaultDurationS}\n" +
            if (p.defaultTransition != "") {"defaultTransition : ${yamlDoubleQuoted(p.defaultTransition)}\n"} else {""} +
            if (p.soundFilename != "") {"soundFilename : ${yamlDoubleQuoted(p.soundFilename)}\n"} else {""} +
            if (p.subtitle != "") {"subtitle : ${yamlDoubleQuoted(p.subtitle)}\n"} else {""} +
            if (p.titleZPercent != 0f) {"titleZ : ${p.titleZPercent}\n"} else {""} +
            if (p.subtitleZPercent != 0f) {"subtitleZ : ${p.subtitleZPercent}\n"} else {""} +
            p.titleStyle.toYamlBlock("titleStyle", TextStyleConfig.TITLE_DEFAULT) +
            p.subtitleStyle.toYamlBlock("subtitleStyle", TextStyleConfig.SUBTITLE_DEFAULT) +
            if (!p.isAutomated) {"isAutomated : false\n"} else {""} +
            if (p.scrollSpeedLimitPercent != 5f) {"scrollSpeedLimitPercent : ${p.scrollSpeedLimitPercent}\n"} else {""} +
            if (p.soundtrack.isNotEmpty()) {"soundtrack :\n" + p.soundtrack.joinToString("") { "- ${yamlDoubleQuoted(it)}\n" }} else {""} +
            if (p.credits != "") {"credits : ${yamlDoubleQuoted(p.credits)}\n"} else {""} +
            if (p.creditsZPercent != 0f) {"creditsZ : ${p.creditsZPercent}\n"} else {""} +
            p.creditsStyle.toYamlBlock("creditsStyle", TextStyleConfig.CREDITS_DEFAULT) +
            if (p.creditsPlacement != CreditsPlacement.END_SLIDE) {"creditsPlacement : \"${p.creditsPlacement.name}\"\n"} else {""} +
            if (p.isCommentTts) {"isCommentTts : true\n"} else {""} +
            if (p.ttsLanguage != "") {"ttsLanguage : ${yamlDoubleQuoted(p.ttsLanguage)}\n"} else {""} +
            // embeddedFonts lists the fonts saved in the playlist folder, by the name the styles' "font" uses
            // ("serif"... for the bundled fonts, the real name for a Google one), with the file of each variant
            // used (regular/bold/italic/boldItalic). Recomputed from the styles on each save, never read back
            if (p.embedFonts) {"embedFonts : true\nembeddedFonts :\n" +
                    PlaylistFonts.embeddedFonts(p).joinToString("") { font ->
                        "- name : ${yamlDoubleQuoted(font.name)}\n" +
                                font.files.joinToString("") { "  ${it.variantKey} : ${yamlDoubleQuoted(it.filename)}\n" }
                    }} else {""} +
            if (p.photos.isNotEmpty()) {"photos :\n"} else {""}
    val items = p.photos.map {"- filename : ${yamlDoubleQuoted(it.filename)}\n" + // WARNING 1+ space after ":" is important
            "  comment : ${yamlDoubleQuoted(it.comment)}\n" +
            if (it.commentAnchor != "") {"  commentAnchor : ${yamlDoubleQuoted(it.commentAnchor)}\n"} else {""} +
            if (it.commentColor != "") {"  commentColor : ${yamlDoubleQuoted(it.commentColor)}\n"} else {""} +
            if (it.commentZPercent != 0f) {"  commentZ : ${it.commentZPercent}\n"} else {""} +
            if (it.durationS != -1) {"  duration : ${it.durationS}\n"} else {""} + // WARNING { } are important. Otherwise do not go to next line
            if (it.transition != "") {"  transition : ${yamlDoubleQuoted(it.transition)}\n"} else {""} +
            if (it.isHalfWidth) {"  isHalfWidth : true\n"} else {""} +
            if (it.isVideo) {"  isVideo : true\n"} else {""} +
            if (it.isMuted) {"  isMuted : true\n"} else {""} +
            if (it.fullscreenScroll != FullscreenScroll.NONE) {"  fullscreenScroll : \"${it.fullscreenScroll.name}\"\n"} else {""} +
            // a style equal to the default is still written (as an empty mapping): it differs from "no style"
            (it.commentStyle?.let { style -> style.toYamlBlock("commentStyle", TextStyleConfig.COMMENT_DEFAULT, indent = "  ").ifEmpty { "  commentStyle : {}\n" } } ?: "")
    }
    val itemsStr = items.joinToString("")
    return "$playlistCore$itemsStr"
}
