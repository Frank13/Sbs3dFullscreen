package fr.camera3d.camera.feature_edit.autoalign

// SHARED FILE: kept identical between CameraSync3D (Android) and sbs3Dfullscreen (Desktop).
// Must stay free of android.* / desktop-only imports. Sync via tools/sync-from-android.ps1.

import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Texts of [PortableAutoAlignOptionsPanel], resolved by each app from its strings_shared.xml. */
data class AutoAlignOptionsStrings(
    val eyeDisparitySection: String,
    val disparityUnchanged: String,
    val disparityNear: String,
    val disparityInfinity: String,
    val infinitySmallScreen: String,
    val infinityMediumScreen: String,
    val infinityLargeScreen: String,
    val infinityCustom: String,
    val target16x9: String,
    val windowSection: String,
    val windowOnScreen: String,
    val windowFloating: String,
    val windowCustom: String,
)

/**
 * Options of the auto alignments, without scroll nor buttons: they belong to each app, like the title. Stateless: [options]
 * is to be kept, and remembered, by the caller. The colors and the font size are the ones of the surrounding content.
 *
 * @param customText : content of the input box of the custom infinity, starting with [AutoAlignOptions.customInfinityText]. Kept
 * by the caller, which should refuse to apply the options while [AutoAlignOptions.accepts] is false
 * @param customWindowText : same for the custom window, starting with [AutoAlignOptions.customWindowText]
 * @param rowPadding : above and below each choice
 * @param customField : replaces the input box, with what to call when its text changes and when it is clicked. For the 3D
 * interface of the desktop app, whose two halves must show the same text and caret
 * @param customWindowField : same for the input box of the custom window
 * @param clickTarget : added to all that can be clicked. For the desktop app, whose 3D interface handles the clicks itself
 */
@Composable
fun PortableAutoAlignOptionsPanel(
    options: AutoAlignOptions,
    onOptionsChange: (AutoAlignOptions) -> Unit,
    customText: TextFieldValue,
    onCustomTextChange: (TextFieldValue) -> Unit,
    customWindowText: TextFieldValue,
    onCustomWindowTextChange: (TextFieldValue) -> Unit,
    strings: AutoAlignOptionsStrings,
    modifier: Modifier = Modifier,
    rowPadding: Dp = 10.dp,
    customField: (@Composable (onTextChange: (TextFieldValue) -> Unit, onSelect: () -> Unit) -> Unit)? = null,
    customWindowField: (@Composable (onTextChange: (TextFieldValue) -> Unit, onSelect: () -> Unit) -> Unit)? = null,
    clickTarget: @Composable Modifier.(onClick: () -> Unit) -> Modifier = { this },
) {
    Column(modifier) {
        SectionTitle(strings.eyeDisparitySection)
        for (mode in EyeDisparityMode.entries) {
            val label = when (mode) {
                EyeDisparityMode.UNCHANGED -> strings.disparityUnchanged
                EyeDisparityMode.NEAR_AT_WINDOW -> strings.disparityNear
                EyeDisparityMode.INFINITY -> strings.disparityInfinity
            }
            RadioOption(label, options.eyeDisparity == mode, true, rowPadding, clickTarget) { onOptionsChange(options.copy(eyeDisparity = mode)) }
        }
        if (options.eyeDisparity == EyeDisparityMode.INFINITY) {
            Column(Modifier.padding(start = 28.dp)) {
                for (infinity in InfinityDisparity.entries) {
                    val label = when (infinity) {
                        InfinityDisparity.SMALL_SCREEN -> strings.infinitySmallScreen
                        InfinityDisparity.MEDIUM_SCREEN -> strings.infinityMediumScreen
                        InfinityDisparity.LARGE_SCREEN -> strings.infinityLargeScreen
                        InfinityDisparity.CUSTOM -> strings.infinityCustom
                    }
                    val onSelect = { onOptionsChange(options.copy(infinity = infinity)) }
                    if (infinity != InfinityDisparity.CUSTOM) {
                        RadioOption(label, options.infinity == infinity, true, rowPadding, clickTarget, onClick = onSelect)
                    } else {
                        CustomPercentOption(
                            label, options.infinity == infinity, rowPadding, clickTarget, onSelect, customText, onCustomTextChange,
                            onNewText = { onOptionsChange(options.withCustomInfinityText(it)) },
                            isError = AutoAlignOptions.parseCustomInfinity(customText.text) == null,
                            keyboardType = KeyboardType.Decimal,
                            field = customField,
                        )
                    }
                }
            }
        }

        CheckOption(strings.target16x9, options.target16x9, rowPadding, clickTarget) { onOptionsChange(options.copy(target16x9 = !options.target16x9)) }

        SectionTitle(strings.windowSection, Modifier.padding(top = 12.dp))
        for (window in StereoWindowMode.entries) {
            val label = when (window) {
                StereoWindowMode.ON_SCREEN -> strings.windowOnScreen
                StereoWindowMode.FLOATING -> strings.windowFloating
                StereoWindowMode.CUSTOM -> strings.windowCustom
            }
            val onSelect = { onOptionsChange(options.copy(window = window)) }
            if (window != StereoWindowMode.CUSTOM) {
                RadioOption(label, options.window == window, window.available, rowPadding, clickTarget, onClick = onSelect)
            } else {
                CustomPercentOption(
                    label, options.window == window, rowPadding, clickTarget, onSelect, customWindowText, onCustomWindowTextChange,
                    onNewText = { onOptionsChange(options.withCustomWindowText(it)) },
                    isError = AutoAlignOptions.parseCustomWindow(customWindowText.text) == null,
                    keyboardType = KeyboardType.Text, // the numeric keyboards of some phones have no minus sign
                    field = customWindowField,
                )
            }
        }
    }
}

private const val DISABLED_ALPHA = 0.38f

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, fontWeight = FontWeight.Bold, modifier = modifier.padding(bottom = 4.dp))
}

/**
 * Choice followed by the input box of its value.
 * @param onNewText : when the text changes, which also selects this choice
 * @param field : replaces the input box, see customField of [PortableAutoAlignOptionsPanel]
 */
@Composable
private fun CustomPercentOption(
    label: String,
    selected: Boolean,
    rowPadding: Dp,
    clickTarget: @Composable Modifier.(onClick: () -> Unit) -> Modifier,
    onSelect: () -> Unit,
    text: TextFieldValue,
    onTextChange: (TextFieldValue) -> Unit,
    onNewText: (String) -> Unit,
    isError: Boolean,
    keyboardType: KeyboardType,
    field: (@Composable (onTextChange: (TextFieldValue) -> Unit, onSelect: () -> Unit) -> Unit)?,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // the weight leaves room for the input box after a long label
        RadioOption(label, selected, true, rowPadding, clickTarget, Modifier.weight(1f, fill = false), onSelect)
        val onFieldChange = { value: TextFieldValue ->
            // Not for a move of the caret, which also happens when the box loses the focus to another choice.
            if (value.text != text.text) onNewText(value.text)
            onTextChange(value)
        }
        Row(Modifier.padding(start = 12.dp, end = 4.dp)) {
            if (field != null) field(onFieldChange, onSelect)
            else PercentField(text, onFieldChange, onSelect, label, isError, keyboardType)
        }
        Text("%")
    }
}

@Composable
private fun PercentField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onSelect: () -> Unit,
    label: String,
    isError: Boolean,
    keyboardType: KeyboardType,
) {
    val interactions = remember { MutableInteractionSource() }
    val currentOnSelect by rememberUpdatedState(onSelect)
    LaunchedEffect(interactions) { interactions.interactions.collect { if (it is PressInteraction.Press) currentOnSelect() } }
    val color = LocalContentColor.current
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.width(64.dp).semantics { contentDescription = label },
        textStyle = LocalTextStyle.current.copy(color = color),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        singleLine = true,
        interactionSource = interactions,
        cursorBrush = SolidColor(color),
        decorationBox = { innerTextField ->
            Row(
                Modifier
                    .border(1.dp, if (isError) MaterialTheme.colorScheme.error else color.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) { innerTextField() }
        },
    )
}

@Composable
private fun CheckOption(
    label: String,
    checked: Boolean,
    rowPadding: Dp,
    clickTarget: @Composable Modifier.(onClick: () -> Unit) -> Modifier,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onClick() })
            .clickTarget(onClick)
            .padding(vertical = rowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Same colors as the radio buttons, with a check mark that shows on them.
        val color = LocalContentColor.current
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            colors = CheckboxDefaults.colors(
                checkedColor = color,
                uncheckedColor = color,
                checkmarkColor = if (color.luminance() > 0.5f) Color.Black else Color.White,
            ),
        )
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun RadioOption(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    rowPadding: Dp,
    clickTarget: @Composable Modifier.(onClick: () -> Unit) -> Modifier,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onClick: () -> Unit,
) {
    Row(
        modifier
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .then(if (enabled) Modifier.clickTarget(onClick) else Modifier)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .padding(vertical = rowPadding),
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
