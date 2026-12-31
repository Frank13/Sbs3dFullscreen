package fr.camera3d.camera.feature_edit.autoalign

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import java.text.DecimalFormatSymbols

/** What the horizontal placement of the two images aims at, after an alignment. */
enum class EyeDisparityMode {
    /** The disparities stay as the alignment left them. */
    UNCHANGED,
    /** The nearest point is at the stereo window (zero disparity). */
    NEAR_AT_WINDOW,
    /** The infinity points get the disparity of [AutoAlignOptions.infinityPercent] (behind the window). */
    INFINITY,
}

/** Disparity of the infinity points, in % of the image width: the larger the screen, the smaller it must be. */
enum class InfinityDisparity(val percent: Double?) {
    SMALL_SCREEN(4.3),
    /** the usual "1/30" rule, taken as 3.5 % */
    MEDIUM_SCREEN(3.5),
    LARGE_SCREEN(2.5),
    /** [AutoAlignOptions.customInfinityPercent]: the last value typed, kept while another choice is selected */
    CUSTOM(null),
}

/** Position of the stereo window. The modes not [available] yet are shown greyed out. */
enum class StereoWindowMode(val available: Boolean) {
    /** 0 % disparity */
    ON_SCREEN(true),
    /** in front of the screen, just enough to avoid the window violations */
    FLOATING(false),
    /** disparity chosen by the user, negative only (in front of the screen) */
    CUSTOM(false),
}

/** What the user chooses in the options panel (PortableAutoAlignOptionsPanel). Each app remembers them, see [toText]. */
data class AutoAlignOptions(
    val eyeDisparity: EyeDisparityMode = EyeDisparityMode.INFINITY,
    val infinity: InfinityDisparity = InfinityDisparity.MEDIUM_SCREEN,
    val customInfinityPercent: Double = 3.5,
    val window: StereoWindowMode = StereoWindowMode.ON_SCREEN,
) {
    /** Disparity of the infinity points for [EyeDisparityMode.INFINITY], in % of the image width. */
    val infinityPercent: Double get() = infinity.percent ?: customInfinityPercent

    /** The custom value as shown in its input box. */
    val customInfinityText: String
        get() = customInfinityPercent.toString().let { if (DecimalFormatSymbols.getInstance().decimalSeparator == ',') it.replace('.', ',') else it }

    /** Once [text] is typed in the input box, which also selects the custom value. A wrong text leaves the value as it was. */
    fun withCustomInfinityText(text: String): AutoAlignOptions =
        copy(infinity = InfinityDisparity.CUSTOM, customInfinityPercent = parseCustomInfinity(text) ?: customInfinityPercent)

    /** Whether the options can be applied with [text] in the input box: it only matters when the custom value is used. */
    fun accepts(text: String): Boolean =
        eyeDisparity != EyeDisparityMode.INFINITY || infinity != InfinityDisparity.CUSTOM || parseCustomInfinity(text) != null

    /** To save the options in the settings, read back by [parse]. */
    fun toText(): String = listOf(eyeDisparity.name, infinity.name, customInfinityPercent, window.name).joinToString(SEPARATOR)

    companion object {
        val CUSTOM_INFINITY_RANGE = 0.0..10.0
        private const val SEPARATOR = ";"

        /** The percentage typed by the user, null if it isn't a number of [CUSTOM_INFINITY_RANGE]. */
        fun parseCustomInfinity(text: String): Double? =
            text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in CUSTOM_INFINITY_RANGE }

        /**
         * Options saved by [toText]. A missing or unknown field only loses its own value. Also reads the single name
         * saved by the previous versions: UNCHANGED, NEAR_AT_WINDOW, or INFINITY_AT_1_30 which is the default.
         */
        fun parse(text: String?): AutoAlignOptions {
            val default = AutoAlignOptions()
            val fields = text.orEmpty().split(SEPARATOR)
            return AutoAlignOptions(
                eyeDisparity = EyeDisparityMode.entries.firstOrNull { it.name == fields[0] } ?: default.eyeDisparity,
                infinity = InfinityDisparity.entries.firstOrNull { it.name == fields.getOrNull(1) } ?: default.infinity,
                customInfinityPercent = fields.getOrNull(2)?.toDoubleOrNull()?.takeIf { it in CUSTOM_INFINITY_RANGE } ?: default.customInfinityPercent,
                window = StereoWindowMode.entries.firstOrNull { it.available && it.name == fields.getOrNull(3) } ?: default.window,
            )
        }
    }
}
