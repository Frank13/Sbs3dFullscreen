package fr.camera3d.camera.common.ui_components

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// No android.* imports allowed. Previews live in the Android-only Text3DPreview.kt.

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/** Max distance between 2 successive extrusion layers, so that they look continuous */
private val LAYER_STEP = 0.7.dp
/** Bound on the number of extrusion layers (each one is a full text draw) */
private const val MAX_LAYERS = 60

/**
 * One extrusion layer of a 3D text: its offset (down and right, in the unit of the depth it was computed from)
 * and its color.
 */
data class Text3DLayer(val offset: Float, val color: Color)

/**
 * Layers of a text extruded by [depth] (in any unit, [step] in the same unit), back to front: [side] darkening
 * towards half-black the farther back the layer is, and last the [front] face at offset 0.
 */
fun text3DLayers(depth: Float, step: Float, front: Color, side: Color): List<Text3DLayer> {
    val count = if (depth <= 0f || step <= 0f) 0 else ceil(depth / step).toInt().coerceIn(1, MAX_LAYERS)
    return (count downTo 1).map { i ->
        val fraction = i.toFloat() / count
        Text3DLayer(depth * fraction, lerp(side, Color.Black, fraction * 0.5f).copy(alpha = side.alpha))
    } + Text3DLayer(0f, front)
}

/**
 * Draws [text] with an extruded "3D block letters" look: copies shifted down-right by up to [depth],
 * darkening from [side] towards black as they go back, then the [front] face on top.
 * [modifier] sizes the whole block (e.g. fillMaxWidth: every layer then fills it, so [style]'s textAlign applies).
 */
@Composable
fun Text3D(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    depth: Dp = 10.dp,
    front: Color = Color(0xFFFFC107),
    side: Color = Color(0xFFB26A00),
) {
    Box(modifier, propagateMinConstraints = true) {
        text3DLayers(depth.value, LAYER_STEP.value, front, side).forEach { layer ->
            Text(
                text = text,
                style = style,
                color = layer.color,
                modifier = Modifier.offset(x = layer.offset.dp, y = layer.offset.dp),
            )
        }
    }
}

/**
 * Canvas counterpart of [Text3D]: draws the measured [layout] at [topLeft], extruded by [depthPx].
 * With [anaglyphShiftPx], draws it as a red/cyan anaglyph instead (same convention as ComposableAnaglyphText):
 * every layer's red channel shifted left by half of it, its green/blue channels shifted right by the other half.
 */
fun DrawScope.drawText3D(
    layout: TextLayoutResult,
    topLeft: Offset,
    depthPx: Float,
    front: Color,
    side: Color,
    anaglyphShiftPx: Float? = null,
) {
    val layers = text3DLayers(depthPx, LAYER_STEP.toPx(), front, side)
    fun drawLayers(shiftX: Float, channel: (Color) -> Color) {
        layers.forEach { layer ->
            drawText(layout, color = channel(layer.color), topLeft = topLeft + Offset(shiftX + layer.offset, layer.offset))
        }
    }
    if (anaglyphShiftPx == null) {
        drawLayers(0f) { it }
        return
    }
    drawLayers(-anaglyphShiftPx / 2f) { Color(red = it.red, green = 0f, blue = 0f, alpha = it.alpha) }
    // the cyan copy is composited as a whole with Lighten, so that its own layers hide each other normally
    // while it adds up with the red copy (per channel max) instead of painting over it
    drawIntoCanvas { canvas ->
        canvas.saveLayer(size.toRect(), Paint().apply { blendMode = BlendMode.Lighten })
        drawLayers(anaglyphShiftPx / 2f) { Color(red = 0f, green = it.green, blue = it.blue, alpha = it.alpha) }
        canvas.restore()
    }
}
