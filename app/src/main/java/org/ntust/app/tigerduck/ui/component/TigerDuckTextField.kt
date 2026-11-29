package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.isSpecified

/**
 * The app's outlined text field: Material's [androidx.compose.material3.OutlinedTextField], the
 * same parameters and look, but in [shape], by default the pill [FieldShape], with its label and
 * text set in from a pill's round ends ([FieldDefaults.contentPadding]). Material's own takes no
 * padding with a plain String value, so its label, floated into the outline, cut the gap for
 * itself on the curve of a pill's end.
 */
@Composable
fun TigerDuckTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: MutableInteractionSource? = null,
    shape: Shape = FieldShape,
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
) {
    val interactions = interactionSource ?: remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val style = textStyle.merge(TextStyle(color = textStyle.color.takeOrElse { colors.textColor(enabled, isError, focused) }))
    val density = LocalDensity.current
    // Material's room above a labeled field, for the label floated across its top edge.
    val labelHalfHeight = with(density) { MaterialTheme.typography.bodySmall.lineHeight.toDp() / 2 }
    val height = rememberFieldHeight(style)
    val errorMessage = stringResource(androidx.compose.ui.R.string.default_error_message)
    CompositionLocalProvider(LocalTextSelectionColors provides colors.textSelectionColors) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier
                .then(if (label != null) Modifier.semantics(mergeDescendants = true) {}.padding(top = labelHalfHeight) else Modifier)
                .then(if (isError) Modifier.semantics { error(errorMessage) } else Modifier)
                .defaultMinSize(minWidth = OutlinedTextFieldDefaults.MinWidth, minHeight = OutlinedTextFieldDefaults.MinHeight),
            enabled = enabled,
            readOnly = readOnly,
            textStyle = style,
            cursorBrush = SolidColor(if (isError) colors.errorCursorColor else colors.cursorColor),
            visualTransformation = visualTransformation,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            interactionSource = interactions,
            singleLine = singleLine,
            maxLines = maxLines,
            minLines = minLines,
            decorationBox = { innerTextField ->
                OutlinedTextFieldDefaults.DecorationBox(
                    value = value,
                    innerTextField = innerTextField,
                    enabled = enabled,
                    singleLine = singleLine,
                    visualTransformation = visualTransformation,
                    interactionSource = interactions,
                    isError = isError,
                    label = label,
                    placeholder = placeholder,
                    leadingIcon = leadingIcon,
                    trailingIcon = trailingIcon,
                    // Under a pill, set in as its text is.
                    supportingText = supportingText?.let { text ->
                        { Box(Modifier.padding(start = FieldDefaults.supportingInset(shape, leadingIcon != null, height.value))) { text() } }
                    },
                    colors = colors,
                    contentPadding = FieldDefaults.contentPadding(shape, leadingIcon != null, trailingIcon != null, height.value),
                    container = {
                        OutlinedTextFieldDefaults.Container(enabled, isError, interactions, Modifier.measuring(height), colors, shape)
                    },
                )
            },
        )
    }
}

/** As Material's own field: the text's color for the field's state. */
private fun TextFieldColors.textColor(enabled: Boolean, isError: Boolean, focused: Boolean): Color = when {
    !enabled -> disabledTextColor
    isError -> errorTextColor
    focused -> focusedTextColor
    else -> unfocusedTextColor
}

/**
 * How tall the field's outline is, so a pill's label and text are set in for its round ends: known
 * from its text's line before it is laid out ([FieldDefaults.pillHeight]), so the first frame is
 * right, then as measured, should anything else make it taller.
 */
internal class FieldHeight(private val predicted: Dp) {
    var measured by mutableStateOf(Dp.Unspecified)

    val value: Dp get() = if (measured.isSpecified) measured else predicted
}

@Composable
internal fun rememberFieldHeight(style: TextStyle): FieldHeight {
    val line = with(LocalDensity.current) { lineHeightOf(style) }
    val predicted = if (line.isSpecified) FieldDefaults.pillHeight(line) else OutlinedTextFieldDefaults.MinHeight
    return remember(predicted) { FieldHeight(predicted) }
}

/**
 * The height of a line of [style] as text lays it out: at a larger text size the font grows less
 * than the scale (Android's nonlinear font scaling), and the line keeps its ratio to the font.
 */
private fun Density.lineHeightOf(style: TextStyle): Dp {
    val font = style.fontSize
    val line = style.lineHeight
    return when {
        font.isSp && line.isSp -> font.toDp() * (line.value / font.value)
        font.isSp && line.isEm -> font.toDp() * line.value
        line.isSp -> line.toDp()
        else -> Dp.Unspecified
    }
}

/** Keeps [height] to the outline this is set on, as it is laid out. */
internal fun Modifier.measuring(height: FieldHeight): Modifier = composed {
    val density = LocalDensity.current
    onSizeChanged { height.measured = with(density) { it.height.toDp() } }
}
