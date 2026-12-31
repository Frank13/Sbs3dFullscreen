package fr.camera3d.camera.shared

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import java.util.Locale

/**
 * The 3D EXIF of the first frames of a stereo video, as copied in the metadata of its left and right mp4: one readable
 * text per field, e.g. "desc3d.baseMm" = "65". The unknown and false values have no key.
 * @param focal35mm : equivalent focal length in mm
 * @param ev : exposure compensation
 * @param legend : text legend
 */
data class Video3dMetadata(
    val desc3d: Desc3d,
    val focal35mm: Int? = null,
    val copyright: String = "",
    val ev: Double? = null,
    val legend: String = "",
) {
    /** the texts to write in the mp4, by key */
    fun toTexts(): Map<String, String> = listOf(
        "baseMm" to desc3d.baseMm.takeIf { it != -1 },
        "triggerMode" to desc3d.triggerMode,
        "extMode" to desc3d.extMode,
        "deviceCount" to desc3d.deviceCount,
        "focal35mm" to focal35mm,
        "favorite" to desc3d.favorite.takeIf { it },
        "warning" to desc3d.warning.takeIf { it },
        "warningComment" to desc3d.warningComment,
        "hasLegend" to desc3d.hasLegend.takeIf { it },
        "legend" to legend,
        "copyright" to copyright,
        "ev" to ev?.let { String.format(Locale.ROOT, "%.2f", it) },
        "isPhantogram" to desc3d.isPhantogram.takeIf { it },
        "phantogramTiltDeg" to desc3d.phantogramTiltDeg.takeIf { it != -1 },
        "hardwareClockGapUs" to desc3d.hardwareClockGapUs,
        "captureTiming" to desc3d.captureTiming,
        "globalDisparityPercent" to desc3d.globalDisparityPercent?.takeIf { it.isFinite() },
        "halfWidth" to desc3d.halfWidth, // false has a key: it is not the same as unknown
        "stereoWindowZPercent" to Desc3d.validStereoWindowZPercent(desc3d.stereoWindowZPercent).takeIf { it != 0.0 },
    ).mapNotNull { (name, value) -> value?.toString()?.takeIf { it.isNotBlank() }?.let { KEY_PREFIX + name to it } }.toMap()

    companion object {
        const val KEY_PREFIX = "desc3d."

        /** model of the phone which recorded the video. Not in the image, which comes from two phones */
        const val MODEL_KEY = KEY_PREFIX + "model"

        /** @param texts : metadata of an mp4, the other keys are ignored. @return null if there is none of ours */
        fun fromTexts(texts: Map<String, String?>): Video3dMetadata? {
            if (texts.keys.none { it.startsWith(KEY_PREFIX) }) return null
            fun text(name: String) = texts[KEY_PREFIX + name] ?: ""
            fun flag(name: String) = text(name) == "true"
            return Video3dMetadata(
                desc3d = Desc3d(
                    baseMm = text("baseMm").toIntOrNull() ?: -1,
                    triggerMode = text("triggerMode"),
                    extMode = text("extMode"),
                    deviceCount = text("deviceCount").toIntOrNull() ?: 2,
                    favorite = flag("favorite"),
                    warning = flag("warning"),
                    warningComment = text("warningComment"),
                    hasLegend = flag("hasLegend"),
                    isPhantogram = flag("isPhantogram"),
                    phantogramTiltDeg = text("phantogramTiltDeg").toIntOrNull() ?: -1,
                    captureTiming = text("captureTiming"),
                    hardwareClockGapUs = text("hardwareClockGapUs").toLongOrNull(),
                    globalDisparityPercent = text("globalDisparityPercent").toDoubleOrNull(),
                    halfWidth = text("halfWidth").toBooleanStrictOrNull(),
                    stereoWindowZPercent = Desc3d.validStereoWindowZPercent(text("stereoWindowZPercent").toDoubleOrNull() ?: 0.0),
                ),
                focal35mm = text("focal35mm").toIntOrNull(),
                copyright = text("copyright"),
                ev = text("ev").toDoubleOrNull(),
                legend = text("legend"),
            )
        }
    }
}
