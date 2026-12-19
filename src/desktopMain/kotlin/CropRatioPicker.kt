import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import sbs3dViewer.resources.Res
import sbs3dViewer.resources.crop_edit_button
import sbs3dViewer.resources.crop_preview_button
import sbs3dViewer.resources.crop_ratio_free_option
import sbs3dViewer.resources.crop_ratio_label

private val PickerWidth = 280.dp
private val PickerHeight = 188.dp
private val SegmentWidth = 80.dp
private val SegmentHeight = 44.dp
private val PreviewButtonHeight = 44.dp

/**
 * Floating panel of the crop tool: a segmented button choosing the [CropRatio] the crop area is held to,
 * and the button switching between adjusting that area and previewing the result ([isPreviewing]),
 * [onTogglePreview] being null (button dimmed) while there is nothing to preview.
 * Dragged by any part of it, like [CopyBrushPicker], with [position] being likewise a fraction (0..1)
 * of the free space inside one half.
 *
 * Unlike [CopyBrushPicker], there is always one copy per half, even with [mode3D] off: the crop tool's
 * cursor is then still confined to the left half and mirrored in the right one (see [Stereo3DCursorHost]).
 */
@Composable
fun CropRatioPicker(
    selected: CropRatio,
    onChosen: (CropRatio) -> Unit,
    position: MutableState<Offset>,
    mode3D: Boolean,
    isPreviewing: Boolean,
    onTogglePreview: (() -> Unit)?,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val halfWidth = maxWidth / 2
        val shift = halfWidth * ToolPanelShiftPercent
        val visibleWidth = if (mode3D) PickerWidth * Mode3DScaleX else PickerWidth
        val freeWidth = (halfWidth - visibleWidth - ToolPanelMargin * 2).coerceAtLeast(1.dp)
        val freeHeight = (maxHeight - PickerHeight - ToolPanelMargin * 2).coerceAtLeast(1.dp)
        val freeWidthPx = with(LocalDensity.current) { freeWidth.toPx() }
        val freeHeightPx = with(LocalDensity.current) { freeHeight.toPx() }

        var dragStartPosition by remember { mutableStateOf(position.value) }
        // Filled by the left copy only, the one the 3D cursor is resolved against.
        val segmentRects = remember { mutableMapOf<CropRatio, Rect>() }
        val previewButtonRect = remember { mutableStateOf(Rect.Zero) }
        val dragTarget = Modifier.cursor3DDragTarget(
            onDragStart = { dragStartPosition = position.value },
            onDrag = { total ->
                position.value = Offset(
                    (dragStartPosition.x + total.x / freeWidthPx).coerceIn(0f, 1f),
                    (dragStartPosition.y + total.y / freeHeightPx).coerceIn(0f, 1f),
                )
            },
            onTap = { at ->
                if (previewButtonRect.value.contains(at)) {
                    onTogglePreview?.invoke()
                } else {
                    segmentRects.entries.firstOrNull { it.value.contains(at) }?.let { onChosen(it.key) }
                }
            },
        )

        val x = ToolPanelMargin + freeWidth * position.value.x
        val y = ToolPanelMargin + freeHeight * position.value.y
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().weight(1f)) {
                CropRatioPickerPanel(selected, x - shift / 2, y, mode3D, isPreviewing, onTogglePreview != null, dragTarget,
                    onPreviewButtonPositioned = { previewButtonRect.value = it },
                    onSegmentPositioned = { ratio, rect -> segmentRects[ratio] = rect })
            }
            Box(Modifier.fillMaxSize().weight(1f)) {
                CropRatioPickerPanel(selected, x + shift / 2, y, mode3D, isPreviewing, onTogglePreview != null, Modifier,
                    onPreviewButtonPositioned = {}, onSegmentPositioned = { _, _ -> })
            }
        }
    }
}

@Composable
private fun CropRatioPickerPanel(
    selected: CropRatio,
    x: Dp,
    y: Dp,
    mode3D: Boolean,
    isPreviewing: Boolean,
    canPreview: Boolean,
    dragTarget: Modifier,
    onPreviewButtonPositioned: (Rect) -> Unit,
    onSegmentPositioned: (CropRatio, Rect) -> Unit,
) {
    Column(
        modifier = Modifier
            .toolPanel(x, y, PickerWidth, PickerHeight, mode3D, ToolPanelShiftPercent)
            .then(dragTarget),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        ToolPanelGrip()
        Text(stringResource(Res.string.crop_ratio_label), color = Color.White, fontSize = Stereo3DMinFontSize, maxLines = 1)
        Row(
            modifier = Modifier
                .background(Color.Black, CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape)
                .padding(4.dp),
        ) {
            CropRatio.entries.forEach { ratio ->
                val isSelected = ratio == selected
                Box(
                    modifier = Modifier
                        .onGloballyPositioned { onSegmentPositioned(ratio, it.boundsInWindow()) }
                        .size(SegmentWidth, SegmentHeight)
                        .then(if (isSelected) Modifier.background(CopyTargetBrushColor, CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        when (ratio) {
                            CropRatio.FREE -> stringResource(Res.string.crop_ratio_free_option)
                            CropRatio.RATIO_4_3 -> "4:3"
                            CropRatio.RATIO_16_9 -> "16:9"
                        },
                        color = Color.White,
                        fontSize = Stereo3DMinFontSize,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .onGloballyPositioned { onPreviewButtonPositioned(it.boundsInWindow()) }
                .height(PreviewButtonHeight)
                .actionButtonBackground(canPreview)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(if (isPreviewing) Res.string.crop_edit_button else Res.string.crop_preview_button),
                color = actionButtonContentColor(canPreview),
                fontSize = Stereo3DMinFontSize,
                maxLines = 1,
            )
        }
    }
}
