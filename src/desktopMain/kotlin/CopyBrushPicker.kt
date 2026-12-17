import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Same depth as InfoPanel's HUD: floating just in front of the screen.
private const val BrushPickerShiftPercent = -0.01f

private val PickerWidth = 128.dp
private val PickerHeight = 84.dp
private val PickerMargin = 16.dp
private val BrushButtonSize = 48.dp
private val SelectedBrushColor = Color(0xFF1976D2)

/** Initial [CopyBrushPicker] position: right edge, vertically centered, clear of the menu, label and info panel. */
val CopyBrushPickerDefaultPosition = Offset(1f, 0.5f)

/**
 * Floating panel choosing the "Copy from image" tool's [CopyBrush], shown while painting. It can be
 * dragged by any part of it, so it never has to hide the area being repaired; a press that doesn't
 * move picks the brush under it (see [Modifier.cursor3DDragTarget]).
 *
 * [position] is a fraction (0..1) of the free space inside one half rather than pixels, so the panel
 * always stays entirely visible, whatever the window size.
 */
@Composable
fun CopyBrushPicker(selected: CopyBrush, onChosen: (CopyBrush) -> Unit, position: MutableState<Offset>, mode3D: Boolean) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val halfWidth = maxWidth / 2
        // With 3D mode off, only the left half gets a copy, unshifted - same as InfoPanel.
        val shift = if (mode3D) halfWidth * BrushPickerShiftPercent else 0.dp
        val visibleWidth = if (mode3D) PickerWidth * Mode3DScaleX else PickerWidth
        val freeWidth = (halfWidth - visibleWidth - PickerMargin * 2).coerceAtLeast(1.dp)
        val freeHeight = (maxHeight - PickerHeight - PickerMargin * 2).coerceAtLeast(1.dp)
        val freeWidthPx = with(LocalDensity.current) { freeWidth.toPx() }
        val freeHeightPx = with(LocalDensity.current) { freeHeight.toPx() }

        var dragStartPosition by remember { mutableStateOf(position.value) }
        // Filled by the left copy only, the one the 3D cursor is resolved against.
        val buttonRects = remember { mutableMapOf<CopyBrush, Rect>() }
        val dragTarget = Modifier.cursor3DDragTarget(
            onDragStart = { dragStartPosition = position.value },
            onDrag = { total ->
                position.value = Offset(
                    (dragStartPosition.x + total.x / freeWidthPx).coerceIn(0f, 1f),
                    (dragStartPosition.y + total.y / freeHeightPx).coerceIn(0f, 1f),
                )
            },
            onTap = { at -> buttonRects.entries.firstOrNull { it.value.contains(at) }?.let { onChosen(it.key) } },
        )

        val x = PickerMargin + freeWidth * position.value.x
        val y = PickerMargin + freeHeight * position.value.y
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().weight(1f)) {
                CopyBrushPickerPanel(selected, x - shift / 2, y, mode3D, dragTarget) { brush, rect -> buttonRects[brush] = rect }
            }
            Box(Modifier.fillMaxSize().weight(1f)) {
                if (mode3D) CopyBrushPickerPanel(selected, x + shift / 2, y, mode3D, Modifier) { _, _ -> }
            }
        }
    }
}

@Composable
private fun CopyBrushPickerPanel(
    selected: CopyBrush,
    x: Dp,
    y: Dp,
    mode3D: Boolean,
    dragTarget: Modifier,
    onButtonPositioned: (CopyBrush, Rect) -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .offset(x = x, y = y)
            .size(PickerWidth, PickerHeight)
            .shrinkHorizontally(mode3D, TransformOrigin(0f, 0f))
            .clip(shape)
            .background(Color.Black.copy(alpha = 0.7f))
            .border(1.dp, Color.White.copy(alpha = 0.4f), shape)
            .cursor3DDepthTarget(if (mode3D) BrushPickerShiftPercent else 0f)
            .then(dragTarget),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        // Grip dots: the hint that the panel can be moved.
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(5) { Box(Modifier.size(5.dp).background(Color.White.copy(alpha = 0.7f), CircleShape)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CopyBrush.entries.forEach { brush ->
                BrushButton(brush, brush == selected, Modifier.onGloballyPositioned { onButtonPositioned(brush, it.boundsInWindow()) })
            }
        }
    }
}

/** Round button previewing [brush]'s own falloff: a plain disc, or one fading out to its edge. */
@Composable
private fun BrushButton(brush: CopyBrush, isSelected: Boolean, modifier: Modifier) {
    Box(
        modifier
            .size(BrushButtonSize)
            .background(if (isSelected) SelectedBrushColor else Color.White.copy(alpha = 0.15f), CircleShape)
            .border(if (isSelected) 3.dp else 1.dp, Color.White.copy(alpha = if (isSelected) 1f else 0.4f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(30.dp)) {
            when (brush) {
                CopyBrush.HARD -> drawCircle(Color.White)
                CopyBrush.SOFT -> drawCircle(
                    Brush.radialGradient(brush.hardCoreFraction to Color.White, 1f to Color.White.copy(alpha = 0f)),
                )
            }
        }
    }
}
