package fr.camera3d.camera.feature_edit.autoalign

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import fr.camera3d.camera.shared.Desc3d
import java.text.DecimalFormatSymbols
import kotlin.math.max

/** What the horizontal placement of the two images aims at, after an alignment. */
enum class EyeDisparityMode {
    /** The disparities stay as the alignment left them. */
    UNCHANGED,
    /** The nearest point is at the stereo window (zero disparity). */
    NEAR_AT_WINDOW,
    /** The infinity points are seen at the disparity of [AutoAlignOptions.infinityPercent] (behind the window). */
    INFINITY,
}

/** Disparity of the infinity points, in % of [AutoAlignOptions.displayWidth]: the larger the screen, the smaller it must be. */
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
    /** [AutoAlignOptions.customWindowPercent]: disparity chosen by the user, negative only (in front of the screen) */
    CUSTOM(true),
}

/** What the user chooses in the options panel (PortableAutoAlignOptionsPanel). Each app remembers them, see [toText]. */
data class AutoAlignOptions(
    val eyeDisparity: EyeDisparityMode = EyeDisparityMode.INFINITY,
    val infinity: InfinityDisparity = InfinityDisparity.MEDIUM_SCREEN,
    val customInfinityPercent: Double = 3.5,
    val window: StereoWindowMode = StereoWindowMode.ON_SCREEN,
    val customWindowPercent: Double = -1.0,
    /** The percentages are for a 16:9 display, on which a narrower image is shown between black stripes: see [displayWidth]. */
    val target16x9: Boolean = true,
) {
    /**
     * Width the percentages refer to, for the image of one eye of this size: with [target16x9], the one it has once black
     * stripes are added to reach 16:9. On the sides only: above and below a wider image, they don't change its width.
     */
    fun displayWidth(width: Double, height: Double): Double = if (target16x9) max(width, height * 16 / 9) else width

    /** Disparity of the infinity points for [EyeDisparityMode.INFINITY], in % of [displayWidth]. */
    val infinityPercent: Double get() = infinity.percent ?: customInfinityPercent

    /** Position of the stereo window, to be saved in Desc3d.stereoWindowZPercent: the viewers show the whole picture there. */
    val windowPercent: Double get() = if (window == StereoWindowMode.CUSTOM) customWindowPercent else 0.0

    /** The custom values as shown in their input boxes. */
    val customInfinityText: String get() = localText(customInfinityPercent)
    val customWindowText: String get() = localText(customWindowPercent)

    /** Once [text] is typed in the input box, which also selects the custom value. A wrong text leaves the value as it was. */
    fun withCustomInfinityText(text: String): AutoAlignOptions =
        copy(infinity = InfinityDisparity.CUSTOM, customInfinityPercent = parseCustomInfinity(text) ?: customInfinityPercent)

    /** Same as [withCustomInfinityText] for the input box of the window. */
    fun withCustomWindowText(text: String): AutoAlignOptions =
        copy(window = StereoWindowMode.CUSTOM, customWindowPercent = parseCustomWindow(text) ?: customWindowPercent)

    /** Whether the options can be applied with these texts in the input boxes: each only matters when its custom value is used. */
    fun accepts(infinityText: String, windowText: String): Boolean =
        (eyeDisparity != EyeDisparityMode.INFINITY || infinity != InfinityDisparity.CUSTOM || parseCustomInfinity(infinityText) != null) &&
            (window != StereoWindowMode.CUSTOM || parseCustomWindow(windowText) != null)

    /** To save the options in the settings, read back by [parse]. */
    fun toText(): String = listOf(eyeDisparity.name, infinity.name, customInfinityPercent, window.name, customWindowPercent, target16x9).joinToString(SEPARATOR)

    companion object {
        val CUSTOM_INFINITY_RANGE = 0.0..10.0
        val CUSTOM_WINDOW_RANGE = Desc3d.MIN_STEREO_WINDOW_Z_PERCENT..0.0
        private const val SEPARATOR = ";"

        /** The percentage typed by the user, null if it isn't a number of [CUSTOM_INFINITY_RANGE]. */
        fun parseCustomInfinity(text: String): Double? =
            parseNumber(text)?.takeIf { it in CUSTOM_INFINITY_RANGE }

        /** The percentage typed by the user, with the precision of the metadata, null if it isn't a number of [CUSTOM_WINDOW_RANGE]. */
        fun parseCustomWindow(text: String): Double? =
            parseNumber(text)?.takeIf { it in CUSTOM_WINDOW_RANGE }?.let { Desc3d.validStereoWindowZPercent(it) }

        private fun parseNumber(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()

        private fun localText(number: Double): String =
            number.toString().let { if (DecimalFormatSymbols.getInstance().decimalSeparator == ',') it.replace('.', ',') else it }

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
                customWindowPercent = fields.getOrNull(4)?.let { parseCustomWindow(it) } ?: default.customWindowPercent,
                target16x9 = fields.getOrNull(5)?.toBooleanStrictOrNull() ?: default.target16x9,
            )
        }
    }
}
