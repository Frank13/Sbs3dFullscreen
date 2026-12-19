import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Size
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource
import sbs3dViewer.resources.Res
import sbs3dViewer.resources.copy_from_image_brush_size_label
import sbs3dViewer.resources.copy_from_image_new_alignment_button
import sbs3dViewer.resources.copy_from_image_undo_button
import sbs3dViewer.resources.copy_from_image_zoom_label

/** Depth of the movable tool panels ([CopyBrushPicker], [CropRatioPicker]), same as InfoPanel's HUD: floating just in front of the screen. */
internal const val ToolPanelShiftPercent = -0.01f
/** Minimum distance between a movable tool panel and the edges of the screen. */
internal val ToolPanelMargin = 16.dp

// Wide enough for the Undo + "New alignment" row in French, the longer of the two languages.
private val PickerWidth = 280.dp
// Room for the brush size and zoom slider tiles, each with its one-line label above its slider.
private val PickerHeight = 336.dp
// Width of a slider row: the slider, then its value (brush size in px, zoom percent) on its right.
private val SliderRowWidth = 244.dp
private val SliderValueWidth = 76.dp
private val SliderValueGap = 6.dp
private val SliderWidth = SliderRowWidth - SliderValueWidth - SliderValueGap
private val SliderHeight = 40.dp
private const val SoftBrushEdgeAlpha = 0.3f
private val BrushButtonSize = 48.dp
private val Active3DButtonColor = Color(0xFF1976D2)
private const val DisabledContentAlpha = 0.35f

/** What a press on the panel can land on. */
private sealed interface PickerButton {
    data class ChooseBrush(val brush: CopyBrush) : PickerButton
    data object Toggle3D : PickerButton
    data object SwitchDirection : PickerButton
    /** The brush size slider: a press on it sets the size, a drag started on it changes it instead of moving the panel. */
    data object SizeSlider : PickerButton
    /** The zoom slider, same behavior as [SizeSlider]. */
    data object ZoomSlider : PickerButton
    data object Undo : PickerButton
    data object NewAlignment : PickerButton
}

/** Initial position of a movable tool panel: right edge, vertically centered, clear of the menu, label and info panel. */
val ToolPanelDefaultPosition = Offset(1f, 0.5f)

/** Placement and look shared by the movable tool panels' outer container. */
@Composable
internal fun Modifier.toolPanel(x: Dp, y: Dp, width: Dp, height: Dp, mode3D: Boolean, shiftPercent: Float): Modifier {
    val shape = RoundedCornerShape(16.dp)
    return this
        .offset(x = x, y = y)
        .size(width, height)
        .shrinkHorizontally(mode3D, TransformOrigin(0f, 0f))
        .clip(shape)
        .background(Color.Black.copy(alpha = 0.7f))
        .border(1.dp, Color.White.copy(alpha = 0.4f), shape)
        .cursor3DDepthTarget(shiftPercent)
}

/** Grip dots: the hint that the panel can be moved. */
@Composable
internal fun ToolPanelGrip() {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(5) { Box(Modifier.size(5.dp).background(Color.White.copy(alpha = 0.7f), CircleShape)) }
    }
}

/**
 * Floating panel of the "Copy from image" tool: its [CopyBrush], Undo and "New alignment". It can be
 * dragged by any part of it, so it never has to hide the area being repaired; a press that doesn't
 * move activates the button under it (see [Modifier.cursor3DDragTarget]).
 *
 * [position] is a fraction (0..1) of the free space inside one half rather than pixels, so the panel
 * always stays entirely visible, whatever the window size. With [mode3D] off the window is viewed in
 * plain 2D, so there is a single copy and it can go anywhere in the window.
 *
 * [onUndo]/[onNewAlignment] are null while there is nothing to undo / no alignment to replace: their
 * button is then dimmed.
 *
 * [brushRadius] is shown, and set with [onBrushRadiusChosen], by a slider from [minBrushRadius] (logarithmic, as the mouse wheel scales it),
 * next to the brush's diameter in photo pixels, [brushSizePx].
 * [zoom] (1..[maxZoom]) likewise, with [onZoomChosen], by a second slider at the bottom (logarithmic, as Ctrl+wheel scales it).
 *
 * [direction] is shown by a button swapping it, [onSwitchDirection] (null = dimmed).
 *
 * [onToggle3D] adds a button turning 3D off and back on for the photo ([is3DOn] being its current
 * state, the panel itself staying in 3D), null =
 * not offered (the photo is already edited in 2D, with nothing to turn off).
 */
@Composable
fun CopyBrushPicker(
    selected: CopyBrush,
    onChosen: (CopyBrush) -> Unit,
    position: MutableState<Offset>,
    mode3D: Boolean,
    onUndo: (() -> Unit)?,
    onNewAlignment: (() -> Unit)?,
    brushRadius: Float,
    minBrushRadius: Float,
    onBrushRadiusChosen: (Float) -> Unit,
    brushSizePx: Int,
    zoom: Float,
    maxZoom: Float,
    onZoomChosen: (Float) -> Unit,
    direction: CopyDirection,
    onSwitchDirection: (() -> Unit)?,
    is3DOn: Boolean = mode3D,
    onToggle3D: (() -> Unit)? = null,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val halfWidth = maxWidth / 2
        val shift = halfWidth * ToolPanelShiftPercent
        val visibleWidth = if (mode3D) PickerWidth * Mode3DScaleX else PickerWidth
        val freeWidth = ((if (mode3D) halfWidth else maxWidth) - visibleWidth - ToolPanelMargin * 2).coerceAtLeast(1.dp)
        val freeHeight = (maxHeight - PickerHeight - ToolPanelMargin * 2).coerceAtLeast(1.dp)
        val freeWidthPx = with(LocalDensity.current) { freeWidth.toPx() }
        val freeHeightPx = with(LocalDensity.current) { freeHeight.toPx() }

        var dragStartPosition by remember { mutableStateOf(position.value) }
        // Filled by the left copy only, the one the 3D cursor is resolved against.
        val buttonRects = remember { mutableMapOf<PickerButton, Rect>() }
        // The slider the current drag started on and where, null = the drag moves the panel.
        var sliderDrag by remember { mutableStateOf<Pair<PickerButton, Offset>?>(null) }
        fun setSliderAt(slider: PickerButton, at: Offset) {
            val rect = buttonRects[slider] ?: return
            val fraction = sliderFraction(rect, at.x)
            when (slider) {
                PickerButton.SizeSlider -> onBrushRadiusChosen(fractionToLogValue(fraction, minBrushRadius, MaxCopyBrushRadius))
                PickerButton.ZoomSlider -> onZoomChosen(fractionToLogValue(fraction, 1f, maxZoom))
                else -> Unit
            }
        }
        val dragTarget = Modifier.cursor3DDragTarget(
            onDragStart = { pressPos ->
                sliderDrag = listOf(PickerButton.SizeSlider, PickerButton.ZoomSlider)
                    .firstOrNull { buttonRects[it]?.contains(pressPos) == true }?.let { it to pressPos }
                dragStartPosition = position.value
            },
            onDrag = { total ->
                val drag = sliderDrag
                if (drag != null) {
                    setSliderAt(drag.first, drag.second + total)
                } else {
                    position.value = Offset(
                        (dragStartPosition.x + total.x / freeWidthPx).coerceIn(0f, 1f),
                        (dragStartPosition.y + total.y / freeHeightPx).coerceIn(0f, 1f),
                    )
                }
            },
            onTap = { at ->
                // The 3D button's last rect stays in the map once it's gone, where the brushes may now be.
                val pressed = buttonRects.entries
                    .firstOrNull { (button, rect) -> rect.contains(at) && (button != PickerButton.Toggle3D || onToggle3D != null) }?.key
                when (pressed) {
                    is PickerButton.ChooseBrush -> onChosen(pressed.brush)
                    PickerButton.Toggle3D -> onToggle3D?.invoke()
                    PickerButton.SwitchDirection -> onSwitchDirection?.invoke()
                    PickerButton.SizeSlider, PickerButton.ZoomSlider -> setSliderAt(pressed, at)
                    PickerButton.Undo -> onUndo?.invoke()
                    PickerButton.NewAlignment -> onNewAlignment?.invoke()
                    null -> Unit
                }
            },
        )

        val x = ToolPanelMargin + freeWidth * position.value.x
        val y = ToolPanelMargin + freeHeight * position.value.y
        val panel = @Composable { panelX: Dp, target: Modifier, onButtonPositioned: (PickerButton, Rect) -> Unit ->
            CopyBrushPickerPanel(
                selected, panelX, y, mode3D, is3DOn,
                radiusFraction = logValueToFraction(brushRadius, minBrushRadius, MaxCopyBrushRadius),
                brushSizePx = brushSizePx,
                zoomFraction = logValueToFraction(zoom, 1f, maxZoom),
                zoomPercent = (zoom * 100).roundToInt(),
                direction = direction,
                canSwitchDirection = onSwitchDirection != null,
                show3DButton = onToggle3D != null,
                canUndo = onUndo != null,
                canRealign = onNewAlignment != null,
                dragTarget = target,
                onButtonPositioned = onButtonPositioned,
            )
        }
        val mainPanel = @Composable { panelX: Dp ->
            panel(panelX, dragTarget) { button, rect -> buttonRects[button] = rect }
        }
        if (mode3D) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().weight(1f)) { mainPanel(x - shift / 2) }
                Box(Modifier.fillMaxSize().weight(1f)) { panel(x + shift / 2, Modifier) { _, _ -> } }
            }
        } else {
            mainPanel(x)
        }
    }
}

@Composable
private fun CopyBrushPickerPanel(
    selected: CopyBrush,
    x: Dp,
    y: Dp,
    mode3D: Boolean,
    is3DOn: Boolean,
    radiusFraction: Float,
    brushSizePx: Int,
    zoomFraction: Float,
    zoomPercent: Int,
    direction: CopyDirection,
    canSwitchDirection: Boolean,
    show3DButton: Boolean,
    canUndo: Boolean,
    canRealign: Boolean,
    dragTarget: Modifier,
    onButtonPositioned: (PickerButton, Rect) -> Unit,
) {
    fun reportRect(button: PickerButton) = Modifier.onGloballyPositioned { onButtonPositioned(button, it.boundsInWindow()) }
    Column(
        modifier = Modifier
            .toolPanel(x, y, PickerWidth, PickerHeight, mode3D, if (mode3D) ToolPanelShiftPercent else 0f)
            .then(dragTarget),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        ToolPanelGrip()
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val tileShape = RoundedCornerShape(8.dp)
            Row(
                modifier = Modifier
                    .background(Color.Black, tileShape)
                    .border(1.dp, Color.White.copy(alpha = 0.4f), tileShape)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CopyBrush.entries.forEach { brush ->
                    BrushButton(brush, brush == selected, reportRect(PickerButton.ChooseBrush(brush)))
                }
            }
            // Sets the other buttons apart from the either/or brush buttons.
            Box(Modifier.size(1.dp, BrushButtonSize).background(Color.White.copy(alpha = 0.4f)))
            SwitchDirectionButton(direction, canSwitchDirection, reportRect(PickerButton.SwitchDirection))
            if (show3DButton) Toggle3DButton(isOn = is3DOn, reportRect(PickerButton.Toggle3D))
        }
        LabeledSlider(stringResource(Res.string.copy_from_image_brush_size_label), radiusFraction, "$brushSizePx px",
            reportRect(PickerButton.SizeSlider))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            UndoButton(canUndo, reportRect(PickerButton.Undo))
            NewAlignmentButton(canRealign, reportRect(PickerButton.NewAlignment))
        }
        LabeledSlider(stringResource(Res.string.copy_from_image_zoom_label), zoomFraction, "$zoomPercent%",
            reportRect(PickerButton.ZoomSlider))
    }
}

/** Position (0..1) of [value] on a [min]..[max] slider: logarithmic, so each step scales it alike, as the mouse wheel does. */
private fun logValueToFraction(value: Float, min: Float, max: Float): Float =
    (ln(value / min) / ln(max / min)).coerceIn(0f, 1f)

private fun fractionToLogValue(fraction: Float, min: Float, max: Float): Float =
    min * exp(fraction.coerceIn(0f, 1f) * ln(max / min))

// The slider's pill-shaped track is thicker than its thumb, which runs inside it.
private val SliderTrackThickness = 28.dp
private val SliderThumbRadius = 10.dp

/** Where window-space [x] falls on the thumb's travel of the slider drawn in [rect], 0..1. */
private fun sliderFraction(rect: Rect, x: Float): Float {
    // The rect may be squeezed by shrinkHorizontally: work in fractions of its width rather than in dp.
    // The thumb's centre stays half a track thickness inside each rounded end of the track.
    val inset = rect.width * ((SliderTrackThickness / 2) / SliderWidth)
    val travel = rect.width - inset * 2
    return if (travel <= 0f) 0f else ((x - rect.left - inset) / travel).coerceIn(0f, 1f)
}

/**
 * Tile (like the brush buttons') holding [label] over a [PillSlider] at [fraction] with [value] on its right;
 * [modifier] goes to the slider, whose rect is the one pressed.
 */
@Composable
private fun LabeledSlider(label: String, fraction: Float, value: String, modifier: Modifier) {
    val tileShape = RoundedCornerShape(8.dp)
    Column(
        modifier = Modifier
            .background(Color.Black, tileShape)
            .border(1.dp, Color.White.copy(alpha = 0.4f), tileShape)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            label,
            color = Color.White,
            fontSize = Stereo3DMinFontSize,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(SliderRowWidth),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(SliderValueGap), verticalAlignment = Alignment.CenterVertically) {
            PillSlider(fraction, modifier)
            Text(
                value,
                color = Color.White,
                fontSize = Stereo3DMinFontSize,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.width(SliderValueWidth),
            )
        }
    }
}

/** Slider: a pill-shaped track with its round thumb inside, filled in pink up to the thumb. */
@Composable
private fun PillSlider(fraction: Float, modifier: Modifier) {
    Canvas(modifier.size(SliderWidth, SliderHeight)) {
        val thickness = SliderTrackThickness.toPx()
        val corner = CornerRadius(thickness / 2)
        val cy = size.height / 2
        val trackTop = cy - thickness / 2
        val thumbX = thickness / 2 + (size.width - thickness) * fraction
        drawRoundRect(Color.White.copy(alpha = 0.3f), Offset(0f, trackTop), Size(size.width, thickness), corner)
        // Filled part: from the track's start to just past the thumb, so it ends with the same rounded edge.
        drawRoundRect(CopyTargetBrushColor, Offset(0f, trackTop), Size(thumbX + thickness / 2, thickness), corner)
        drawCircle(Color.White, radius = SliderThumbRadius.toPx(), center = Offset(thumbX, cy))
    }
}

/**
 * Round button swapping the side copied from: both eye-halves side by side, the one being painted in
 * pink (like the brush outline over it), an arrow going from the one read to it.
 */
@Composable
private fun SwitchDirectionButton(direction: CopyDirection, enabled: Boolean, modifier: Modifier) {
    Box(modifier.size(BrushButtonSize).actionButtonBackground(enabled), contentAlignment = Alignment.Center) {
        val alpha = if (enabled) 1f else DisabledContentAlpha
        Canvas(Modifier.size(32.dp, 22.dp)) {
            val gap = 2.dp.toPx()
            val eyeW = (size.width - gap) / 2
            val eyeH = 12.dp.toPx()
            val targetIsRight = direction.targetIsRight
            for (isRight in listOf(false, true)) {
                val left = if (isRight) eyeW + gap else 0f
                val isTarget = isRight == targetIsRight
                val color = (if (isTarget) CopyTargetBrushColor else Color.White).copy(alpha = alpha)
                drawRect(color, Offset(left, size.height - eyeH), Size(eyeW, eyeH))
            }
            // Arrow above the eyes, from the source's center to the target's.
            val y = 3.dp.toPx()
            val fromX = if (targetIsRight) eyeW / 2 else size.width - eyeW / 2
            val toX = if (targetIsRight) size.width - eyeW / 2 else eyeW / 2
            val head = 4.dp.toPx() * (if (targetIsRight) 1 else -1)
            val arrowColor = Color.White.copy(alpha = alpha)
            val stroke = 2.dp.toPx()
            drawLine(arrowColor, Offset(fromX, y), Offset(toX, y), strokeWidth = stroke)
            drawPath(
                Path().apply {
                    moveTo(toX + head * 0.5f, y)
                    lineTo(toX - head, y - 3.dp.toPx())
                    lineTo(toX - head, y + 3.dp.toPx())
                    close()
                },
                arrowColor,
            )
        }
    }
}

/** Round icon button going one restore point back. */
@Composable
private fun UndoButton(enabled: Boolean, modifier: Modifier) {
    Box(modifier.size(BrushButtonSize).actionButtonBackground(enabled), contentAlignment = Alignment.Center) {
        Icon(
            Icons.AutoMirrored.Filled.Undo,
            contentDescription = stringResource(Res.string.copy_from_image_undo_button),
            tint = actionButtonContentColor(enabled),
            modifier = Modifier.size(28.dp),
        )
    }
}

@Composable
private fun NewAlignmentButton(enabled: Boolean, modifier: Modifier) {
    Box(
        modifier.height(BrushButtonSize).actionButtonBackground(enabled).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(Res.string.copy_from_image_new_alignment_button),
            color = actionButtonContentColor(enabled),
            fontSize = Stereo3DMinFontSize,
            maxLines = 1,
        )
    }
}

internal fun actionButtonContentColor(enabled: Boolean) = Color.White.copy(alpha = if (enabled) 1f else DisabledContentAlpha)

internal fun Modifier.actionButtonBackground(enabled: Boolean) = this
    .background(Color.White.copy(alpha = if (enabled) 0.15f else 0.05f), CircleShape)
    .border(1.dp, Color.White.copy(alpha = if (enabled) 0.4f else 0.15f), CircleShape)

/** Round "3D" button: highlighted while 3D is on, crossed out while it's off. */
@Composable
private fun Toggle3DButton(isOn: Boolean, modifier: Modifier) {
    Box(
        modifier
            .size(BrushButtonSize)
            .background(if (isOn) Active3DButtonColor else Color.White.copy(alpha = 0.15f), CircleShape)
            .border(if (isOn) 3.dp else 1.dp, Color.White.copy(alpha = if (isOn) 1f else 0.4f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text("3D", color = Color.White, fontSize = Stereo3DMinFontSize, fontWeight = FontWeight.Bold)
        if (!isOn) {
            Canvas(Modifier.size(30.dp)) {
                drawLine(Color.White, Offset(0f, size.height), Offset(size.width, 0f), strokeWidth = 2.dp.toPx())
            }
        }
    }
}

/**
 * [brush] in white on the tile's black: a plain disc, or one with a plain center and a gradient to its
 * edge. That gradient stops at [SoftBrushEdgeAlpha] rather than at the brush's real 0, so that its
 * edge stays visible and both discs look the same size. The selected one has a pink square around it.
 */
@Composable
private fun BrushButton(brush: CopyBrush, isSelected: Boolean, modifier: Modifier) {
    Box(
        modifier
            .size(BrushButtonSize)
            .then(if (isSelected) Modifier.border(3.dp, CopyTargetBrushColor) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(34.dp)) {
            when (brush) {
                CopyBrush.HARD -> drawCircle(Color.White)
                CopyBrush.SOFT -> drawCircle(
                    Brush.radialGradient(brush.hardCoreFraction to Color.White, 1f to Color.White.copy(alpha = SoftBrushEdgeAlpha)),
                )
            }
        }
    }
}
