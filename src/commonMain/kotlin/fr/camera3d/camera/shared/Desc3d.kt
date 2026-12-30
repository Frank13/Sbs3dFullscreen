package fr.camera3d.camera.shared

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import kotlin.math.roundToLong

/**
 * Holds the specific use of EXIF for 3d attributes : base, trigger mode, extension mode
 * Serialized as JSON into the standard "ImageDescription" EXIF tag (see Exif3d)
 */

private val mapper = jacksonObjectMapper()

@JsonIgnoreProperties(ignoreUnknown = true)
data class Desc3d(val baseMm : Int=-1, val triggerMode: String="", val extMode : String="", val deviceCount : Int=2, val favorite: Boolean = false, val warning: Boolean = false, val warningComment: String = "", val hasLegend: Boolean = false, val isPhantogram: Boolean = false, val phantogramTiltDeg: Int = -1,
                  val captureTiming: String = "",
                  // signed gap (right - left) between the hardware capture timestamps of the two phones, in microseconds, null when unknown
                  val hardwareClockGapUs: Long? = null,
                  // depth range from the nearest point to infinity measured by the auto-align, in % of one eye's width, null when unknown
                  val globalDisparityPercent: Double? = null,
                  // whether each eye of a side-by-side photo or video is squeezed to half its width, null when unknown
                  val halfWidth: Boolean? = null){

    override fun toString(): String {
        val favStr = if (favorite) """, "favorite": true""" else ""
        val warnStr = if (warning) """, "warning": true""" else ""
        val warnCommentStr = if (warningComment.isNotEmpty()) """, "warningComment": "${escapeJson(warningComment)}"""" else ""
        val legendStr = if (hasLegend) """, "hasLegend": true""" else ""
        val phantogramStr = if (isPhantogram) """, "isPhantogram": true""" else ""
        // downward camera tilt from horizontal measured at capture time (phantogram mode), -1 when unknown
        val tiltStr = if (phantogramTiltDeg != -1) """, "phantogramTiltDeg": $phantogramTiltDeg""" else ""
        // hardware capture timing diagnostics of the two phones ("key=nanoseconds;..."), "" when unknown
        val timingStr = if (captureTiming.isNotEmpty()) """, "captureTiming": "${captureTiming.replace("\"", "\\\"")}"""" else ""
        val gapStr = if (hardwareClockGapUs != null) """, "hardwareClockGapUs": $hardwareClockGapUs""" else ""
        // NaN / Infinity are not valid JSON
        val disparityStr = if (globalDisparityPercent?.isFinite() == true) """, "globalDisparityPercent": $globalDisparityPercent""" else ""
        val halfWidthStr = if (halfWidth != null) """, "halfWidth": $halfWidth""" else ""
        // triggerMode alone cannot signal "no 3D data": deviceCount==1 photos never have a
        // triggerMode (see below) yet still carry real baseMm/extMode/deviceCount.
        val has3dData = baseMm != -1 || triggerMode != "" || extMode != "" || deviceCount != 2
        if (!has3dData && !favorite && !warning && warningComment.isEmpty() && !hasLegend && !isPhantogram && phantogramTiltDeg == -1 && captureTiming.isEmpty() && hardwareClockGapUs == null && disparityStr.isEmpty() && halfWidth == null) return ""
        if (!has3dData) {
            val parts = mutableListOf<String>()
            if (favorite) parts.add(""""favorite": true""")
            if (warning) parts.add(""""warning": true""")
            if (warningComment.isNotEmpty()) parts.add(""""warningComment": "${escapeJson(warningComment)}"""")
            if (hasLegend) parts.add(""""hasLegend": true""")
            if (isPhantogram) parts.add(""""isPhantogram": true""")
            if (phantogramTiltDeg != -1) parts.add(""""phantogramTiltDeg": $phantogramTiltDeg""")
            if (timingStr.isNotEmpty()) parts.add(timingStr.removePrefix(", "))
            if (gapStr.isNotEmpty()) parts.add(gapStr.removePrefix(", "))
            if (disparityStr.isNotEmpty()) parts.add(disparityStr.removePrefix(", "))
            if (halfWidthStr.isNotEmpty()) parts.add(halfWidthStr.removePrefix(", "))
            return """{${parts.joinToString(", ")}}"""
        }
        if (deviceCount==1) return """{"extMode":"$extMode", "deviceCount": "$deviceCount"$favStr$warnStr$warnCommentStr$legendStr$phantogramStr$tiltStr$timingStr$gapStr$disparityStr$halfWidthStr}"""
        else if (baseMm == -1) return """{"triggerMode":"$triggerMode", "extMode":"$extMode", "deviceCount": "$deviceCount"$favStr$warnStr$warnCommentStr$legendStr$phantogramStr$tiltStr$timingStr$gapStr$disparityStr$halfWidthStr}"""
        return """{"baseMm":$baseMm, "triggerMode":"$triggerMode", "extMode":"$extMode", "deviceCount": "$deviceCount"$favStr$warnStr$warnCommentStr$legendStr$phantogramStr$tiltStr$timingStr$gapStr$disparityStr$halfWidthStr}"""
    }
    companion object {
        fun parse(json : String): Desc3d {
            if (json=="") return Desc3d()
            // else parse the json string
            try {
                // Tree parsing + manual mapping, NOT mapper.readValue(json, Desc3d::class.java): Jackson 3 data
                // binding calls Class.isRecord() (Android 14+ only) and crashes on older Android versions
                val node = mapper.readTree(json)
                if (node == null || !node.isObject) return Desc3d()
                val d = Desc3d()
                val captureTiming = node.stringOr("captureTiming", d.captureTiming)
                return Desc3d(
                    baseMm = node.intOr("baseMm", d.baseMm),
                    triggerMode = node.stringOr("triggerMode", d.triggerMode),
                    extMode = node.stringOr("extMode", d.extMode),
                    deviceCount = node.intOr("deviceCount", d.deviceCount), // written as a string, e.g. "2"
                    favorite = node.booleanOr("favorite", d.favorite),
                    warning = node.booleanOr("warning", d.warning),
                    warningComment = node.stringOr("warningComment", d.warningComment),
                    hasLegend = node.booleanOr("hasLegend", d.hasLegend),
                    isPhantogram = node.booleanOr("isPhantogram", d.isPhantogram),
                    phantogramTiltDeg = node.intOr("phantogramTiltDeg", d.phantogramTiltDeg),
                    captureTiming = captureTiming,
                    hardwareClockGapUs = node.longOrNull("hardwareClockGapUs") ?: legacyGapUs(captureTiming),
                    globalDisparityPercent = node.doubleOrNull("globalDisparityPercent"),
                    halfWidth = node.prop("halfWidth")?.let { node.booleanOr("halfWidth", false) },
                )
            }
            catch (e: Exception) {
                System.err.println("Desc3d: error in json parsing : '$json' : ${e.message}")
                return Desc3d()
            }
        }
    }
}

/**
 * Content of a JSON string, in ASCII only: the ImageDescription EXIF tag does not support the other characters, and
 * nothing would be saved. They are decoded by any JSON parser
 */
private fun escapeJson(text: String): String = buildString {
    for (c in text) when {
        c == '"' || c == '\\' -> append('\\').append(c)
        c == '\n' -> append("\\n")
        c < ' ' || c > '~' -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
        else -> append(c)
    }
}

/** value of property [name], null if absent or JSON null */
private fun JsonNode.prop(name: String): JsonNode? = get(name)?.takeUnless { it.isNull || it.isMissingNode }

private fun JsonNode.stringOr(name: String, default: String): String = prop(name)?.asString(default) ?: default

private fun JsonNode.intOr(name: String, default: Int): Int =
    prop(name)?.let { if (it.isNumber) it.intValue() else it.asString().trim().toIntOrNull() } ?: default

private fun JsonNode.longOrNull(name: String): Long? =
    prop(name)?.let { if (it.isNumber) it.longValue() else it.asString().trim().toLongOrNull() }

private fun JsonNode.doubleOrNull(name: String): Double? =
    prop(name)?.let { if (it.isNumber) it.doubleValue() else it.asString().trim().toDoubleOrNull() }

/** older photos store the gap in nanoseconds inside captureTiming ("gapNs=412345;...") */
private fun legacyGapUs(captureTiming: String): Long? =
    captureTiming.split(";").firstOrNull { it.startsWith("gapNs=") }
        ?.substringAfter("=")?.toLongOrNull()?.let { (it / 1000.0).roundToLong() }

private fun JsonNode.booleanOr(name: String, default: Boolean): Boolean =
    prop(name)?.let { if (it.isBoolean) it.booleanValue() else it.asString().trim().toBooleanStrictOrNull() } ?: default
