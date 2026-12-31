package fr.camera3d.camera.common.ui_components

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* imports. Sync via tools/sync-from-android.ps1.
// Used by PortableFullscreenScroll.kt.

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.offset
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Stereo window of a photo (Desc3d.stereoWindowZPercent, -10..0): the whole picture is shown in front of the screen by
// moving the left eye's image to the right and the right eye's image to the left, by half the percentage of the width of
// one eye's screen each. The picture is fitted in a width smaller by that percentage, so that nothing of it is cut.

/** Shows the image of one eye at [stereoWindowZPercent]. To be put before any size modifier, in a box as wide as that eye's screen that centers it. */
fun Modifier.stereoWindow(stereoWindowZPercent: Double, isLeftEye: Boolean): Modifier =
    if (stereoWindowZPercent >= 0.0) this
    else layout { measurable, constraints ->
        // an empty margin on one side: the centered image moves by half of it
        val margin = if (constraints.hasBoundedWidth) (-stereoWindowZPercent / 100 * constraints.maxWidth).roundToInt() else 0
        val placeable = measurable.measure(constraints.offset(horizontal = -margin))
        layout(constraints.constrainWidth(placeable.width + margin), constraints.constrainHeight(placeable.height)) {
            placeable.place(if (isLeftEye) margin else 0, 0)
        }
    }

/**
 * Same as [stereoWindow] for images joined in a single bitmap (anaglyph, side by side): the empty columns to add on the left
 * of the left image and on the right of the right one, in pixels of the images.
 * @param imageWidth, imageHeight : size of the image of one eye
 * @param screenAspectRatio : width / height of one eye's screen, in which the result is fitted
 * @param fillScreen : whether the result fills the screen (cropped on one axis) instead of being wholly visible
 */
fun stereoWindowMargin(stereoWindowZPercent: Double, imageWidth: Int, imageHeight: Int, screenAspectRatio: Float, fillScreen: Boolean = false): Int {
    if (stereoWindowZPercent >= 0.0 || !(screenAspectRatio > 0f)) return 0
    val fraction = -stereoWindowZPercent / 100
    // the margin is a fraction of the screen width, which is, in pixels of the images:
    val widthIfFullWidth = imageWidth / (1 - fraction) // the image and its margin are as wide as the screen
    val widthIfFullHeight = imageHeight.toDouble() * screenAspectRatio // the image is as high as the screen
    return (fraction * if (fillScreen) min(widthIfFullWidth, widthIfFullHeight) else max(widthIfFullWidth, widthIfFullHeight)).roundToInt()
}
