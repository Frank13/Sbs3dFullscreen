package fr.camera3d.camera.feature_edit.videoalign

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Texts of [PortableVideoAlignOptionsPanel], resolved by each app from its strings_shared.xml. */
data class VideoAlignOptionsStrings(
    val firstFrame: String,
    val eachFrame: String,
    val aspectSection: String,
    val aspectCurrent: String,
    val heightSection: String,
    val heightCurrent: String,
    val halfWidth: String,
    val start: String,
    val cancel: String,
    /** With the percentage already in it. Only shown while an alignment is running. */
    val progress: String = "",
)

/**
 * Options of the video alignment, and the button that starts it: the content of a dialog, whose frame and title belong to
 * each app. Stateless: [options] is to be kept, and remembered, by the caller. The colors and the font size are the ones of
 * the surrounding content.
 *
 * @param progress : 0..1 while the alignment is running, null otherwise. When running, the options are disabled, the start
 * button is hidden and the cancel button calls [onCancelAlignment] instead of [onCancel]
 * @param clickTarget : added to all that can be clicked. For the desktop app, whose 3D interface handles the clicks itself
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PortableVideoAlignOptionsPanel(
    options: VideoAlignOptions,
    onOptionsChange: (VideoAlignOptions) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    strings: VideoAlignOptionsStrings,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    onCancelAlignment: () -> Unit = {},
    clickTarget: @Composable Modifier.(onClick: () -> Unit) -> Modifier = { this },
) {
    val enabled = progress == null
    Column(modifier) {
        // Only the options scroll: the buttons are always visible.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).alpha(if (enabled) 1f else DISABLED_ALPHA)) {
            RadioOption(strings.firstFrame, options.mode == VideoAlignMode.FIRST_FRAME, enabled, clickTarget) {
                onOptionsChange(options.copy(mode = VideoAlignMode.FIRST_FRAME))
            }
            RadioOption(strings.eachFrame, options.mode == VideoAlignMode.EACH_FRAME, enabled, clickTarget) {
                onOptionsChange(options.copy(mode = VideoAlignMode.EACH_FRAME))
            }

            SectionTitle(strings.aspectSection)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                for (aspect in VideoAlignAspect.entries) {
                    val label = when (aspect) {
                        VideoAlignAspect.CURRENT -> strings.aspectCurrent
                        VideoAlignAspect.RATIO_16_9 -> "16:9"
                        VideoAlignAspect.RATIO_4_3 -> "4:3"
                    }
                    RadioOption(label, options.aspect == aspect, enabled, clickTarget) { onOptionsChange(options.copy(aspect = aspect)) }
                }
            }

            SectionTitle(strings.heightSection)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                for (height in VideoAlignHeight.entries) {
                    val label = height.maxHeight?.toString() ?: strings.heightCurrent
                    RadioOption(label, options.height == height, enabled, clickTarget) { onOptionsChange(options.copy(height = height)) }
                }
            }

            val onToggleHalfWidth = { onOptionsChange(options.copy(halfWidth = !options.halfWidth)) }
            Row(
                Modifier
                    .padding(top = 8.dp)
                    .toggleable(value = options.halfWidth, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggleHalfWidth() })
                    .then(if (enabled) Modifier.clickTarget(onToggleHalfWidth) else Modifier)
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = options.halfWidth,
                    onCheckedChange = null,
                    colors = CheckboxDefaults.colors(uncheckedColor = LocalContentColor.current),
                )
                Text(strings.halfWidth, modifier = Modifier.padding(start = 8.dp))
            }
        }
        if (progress != null) {
            Text(strings.progress, modifier = Modifier.padding(top = 16.dp))
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val onCancelClick = if (enabled) onCancel else onCancelAlignment
            Button(onClick = onCancelClick, modifier = Modifier.clickTarget(onCancelClick)) { Text(strings.cancel) }
            // Its place is kept while hidden: otherwise the cancel button would come under the mouse, and a double click on
            // start would cancel the alignment.
            Button(
                onClick = onStart,
                enabled = enabled,
                modifier = if (enabled) Modifier.clickTarget(onStart) else Modifier.alpha(0f).clearAndSetSemantics {},
            ) { Text(strings.start) }
        }
    }
}

private const val DISABLED_ALPHA = 0.38f

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
}

@Composable
private fun RadioOption(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    clickTarget: @Composable Modifier.(onClick: () -> Unit) -> Modifier,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .then(if (enabled) Modifier.clickTarget(onClick) else Modifier)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The color of the text for both states: the theme's ones are for a light background only.
        val color = LocalContentColor.current
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(selectedColor = color, unselectedColor = color),
        )
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}
