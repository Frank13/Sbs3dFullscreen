package fr.camera3d.camera.feature_gallery.ui

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// No android.* imports allowed. Previews live in the Android-only ColorMatchIconPreview.kt.

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import fr.camera3d.camera.feature_edit.colormatch.ColorMatchReference

private val paletteColors = listOf(Color(0xFFE53935), Color(0xFF43A047), Color(0xFF1E88E5), Color(0xFFFDD835))

/**
 * Icon of the color match menu items: the 2 views of the photo as 2 frames (same size as the flip/rotate icons
 * of the edit menu: two 24 dp squares separated by a 2 dp gap), a palette on the [reference] view
 * (whose colors are kept) and a horizontal arrow, centered, towards the other view (whose colors are corrected).
 * Frames and arrow use the content color (light/dark theme), the palette keeps its colors.
 */
@Composable
fun ColorMatchIcon(reference: ColorMatchReference, modifier: Modifier = Modifier) {
    val color = LocalContentColor.current
    Canvas(
        modifier = modifier
            .size(width = 50.dp, height = 24.dp)
            // drawn for LEFT (palette on the left view, arrow to the right one), mirrored for RIGHT
            .graphicsLayer { if (reference == ColorMatchReference.RIGHT) scaleX = -1f }
    ) {
        val halfW = size.width / 2f
        val squareW = halfW - 1.dp.toPx()
        val strokeW = 1.5.dp.toPx()
        val inset = strokeW / 2f // stroke drawn inside the squares
        val frameSize = Size(squareW - strokeW, size.height - strokeW)
        val corner = CornerRadius(2.dp.toPx())
        // the 2 views
        drawRoundRect(color, topLeft = Offset(inset, inset), size = frameSize, cornerRadius = corner, style = Stroke(strokeW))
        drawRoundRect(color, topLeft = Offset(halfW + 1.dp.toPx() + inset, inset), size = frameSize, cornerRadius = corner, style = Stroke(strokeW))
        // palette in the reference view, left of the arrow
        val radius = 2.dp.toPx()
        val cy = size.height / 2f
        listOf(Offset(5.5f, -3f), Offset(10.5f, -3f), Offset(5.5f, 3f), Offset(10.5f, 3f)).forEachIndexed { i, o ->
            drawCircle(paletteColors[i], radius = radius, center = Offset(o.x.dp.toPx(), cy + o.y.dp.toPx()))
        }
        // horizontal arrow centered on the icon: copy of the color parameters to the other view
        val stroke = 2.dp.toPx()
        val head = 4.dp.toPx()
        val start = Offset(halfW - 9.dp.toPx(), cy)
        val tip = Offset(halfW + 9.dp.toPx(), cy)
        drawLine(color, start, tip, stroke, StrokeCap.Round)
        drawLine(color, tip, Offset(tip.x - head, cy - head), stroke, StrokeCap.Round)
        drawLine(color, tip, Offset(tip.x - head, cy + head), stroke, StrokeCap.Round)
    }
}
