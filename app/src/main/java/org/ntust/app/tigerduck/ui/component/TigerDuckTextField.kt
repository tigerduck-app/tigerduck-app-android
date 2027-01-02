package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.isSpecified

/**
 * The app's outlined text field: Material's [androidx.compose.material3.OutlinedTextField], the
 * same parameters and look, but in [shape], by default the pill [FieldShape], with its label and
 * text set in from a pill's round ends ([FieldDefaults.contentPadding]). Material's own takes no
 * padding with a plain String value, so its label, floated into the outline, cut the gap for
 * itself on the curve of a pill's end.
 *
 * It shows [value] and hands each edit to [onValueChange] as it is made ([rememberHeldText]). A
 * field that edits a name it starts with takes [cursorAtEnd], so typing goes on after the name.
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
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: MutableInteractionSource? = null,
    shape: Shape = FieldShape,
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
    cursorAtEnd: Boolean = false,
) {
    val held = rememberHeldText(value, cursorAtEnd, onValueChange)
    val lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(minLines, maxLines)
    val field = rememberFieldLook(interactionSource, textStyle, enabled, isError, colors)
    CompositionLocalProvider(LocalTextSelectionColors provides colors.textSelectionColors) {
        NoSuggestions(keyboardOptions.wantsNoSuggestions) {
            BasicTextField(
                state = held.state,
                modifier = modifier.then(fieldFrame(label != null, isError)),
                enabled = enabled,
                readOnly = readOnly,
                inputTransformation = held,
                textStyle = field.style,
                keyboardOptions = keyboardOptions,
                onKeyboardAction = keyboardActions.handlerFor(keyboardOptions.imeAction, held),
                lineLimits = lineLimits,
                interactionSource = field.interactions,
                cursorBrush = SolidColor(colors.cursorColor(isError)),
                decorator = field.decorator(
                    held.state, enabled, lineLimits, label, placeholder, leadingIcon, trailingIcon, supportingText, isError, shape, colors,
                ),
            )
        }
    }
}

/**
 * [TigerDuckTextField] for a password: the same pill, label, colors and insets, on Foundation's
 * secure field, which never lets its text be copied or cut, revealed or not. [textObfuscationMode]
 * is [TextObfuscationMode.Hidden], every character a dot, the one just typed too, as the value-based
 * field's `PasswordVisualTransformation` drew it; a field with a show-password button passes
 * [TextObfuscationMode.Visible] while it is on. An accessibility service is told what is drawn
 * ([tellsDots]). One line, always. The phone's autofill fills a
 * saved password into it but is never asked to save one ([offersNoPasswordSave]).
 */
@Composable
fun TigerDuckSecureTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    textStyle: TextStyle = LocalTextStyle.current,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    textObfuscationMode: TextObfuscationMode = TextObfuscationMode.Hidden,
    keyboardOptions: KeyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    interactionSource: MutableInteractionSource? = null,
    shape: Shape = FieldShape,
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
) {
    val held = rememberHeldText(value, onValueChange = onValueChange)
    val field = rememberFieldLook(interactionSource, textStyle, enabled, isError, colors)
    CompositionLocalProvider(LocalTextSelectionColors provides colors.textSelectionColors) {
        BasicSecureTextField(
            state = held.state,
            modifier = modifier
                .then(fieldFrame(label != null, isError))
                .then(if (textObfuscationMode == TextObfuscationMode.Visible) Modifier else Modifier.tellsDots(held.state))
                .offersNoPasswordSave(),
            enabled = enabled,
            inputTransformation = held,
            textStyle = field.style,
            keyboardOptions = keyboardOptions,
            onKeyboardAction = keyboardActions.handlerFor(keyboardOptions.imeAction, held),
            interactionSource = field.interactions,
            cursorBrush = SolidColor(colors.cursorColor(isError)),
            decorator = field.decorator(
                held.state, enabled, TextFieldLineLimits.SingleLine, label, placeholder, leadingIcon, trailingIcon, supportingText,
                isError, shape, colors,
            ),
            textObfuscationMode = textObfuscationMode,
        )
    }
}

/**
 * Tells an accessibility service a dot for each character of [state], as Android's own password
 * field does: Foundation's draws the dots, and tells the password itself.
 */
private fun Modifier.tellsDots(state: TextFieldState): Modifier =
    semantics { editableText = AnnotatedString("•".repeat(state.text.length)) }

/** What both fields share: their interactions, their text's style and how tall their outline is. */
internal class FieldLook(val interactions: MutableInteractionSource, val style: TextStyle, private val height: FieldHeight) {
    /** The outline, label and icons around the text, set in for a pill's round ends. */
    @Composable
    fun decorator(
        state: TextFieldState,
        enabled: Boolean,
        lineLimits: TextFieldLineLimits,
        label: @Composable (() -> Unit)?,
        placeholder: @Composable (() -> Unit)?,
        leadingIcon: @Composable (() -> Unit)?,
        trailingIcon: @Composable (() -> Unit)?,
        supportingText: @Composable (() -> Unit)?,
        isError: Boolean,
        shape: Shape,
        colors: TextFieldColors,
    ): TextFieldDecorator = OutlinedTextFieldDefaults.decorator(
        state = state,
        enabled = enabled,
        lineLimits = lineLimits,
        outputTransformation = null,
        interactionSource = interactions,
        label = label?.let { text -> { text() } },
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        // Under a pill, set in as its text is.
        supportingText = supportingText?.let { text ->
            { Box(Modifier.padding(start = FieldDefaults.supportingInset(shape, leadingIcon != null, height.value))) { text() } }
        },
        isError = isError,
        colors = colors,
        contentPadding = FieldDefaults.contentPadding(shape, leadingIcon != null, trailingIcon != null, height.value),
        container = {
            OutlinedTextFieldDefaults.Container(enabled, isError, interactions, Modifier.measuring(height), colors, shape)
        },
    )
}

@Composable
private fun rememberFieldLook(
    interactionSource: MutableInteractionSource?,
    textStyle: TextStyle,
    enabled: Boolean,
    isError: Boolean,
    colors: TextFieldColors,
): FieldLook {
    val interactions = interactionSource ?: remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val style = textStyle.merge(TextStyle(color = textStyle.color.takeOrElse { colors.textColor(enabled, isError, focused) }))
    return FieldLook(interactions, style, rememberFieldHeight(style))
}

/**
 * As Material's outlined field: the room above it for the label floated across its top edge, read
 * with the field, and its error and least size.
 */
@Composable
private fun fieldFrame(labeled: Boolean, isError: Boolean): Modifier {
    val labelHalfHeight = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() / 2 }
    val errorMessage = stringResource(androidx.compose.ui.R.string.default_error_message)
    return Modifier
        .then(if (labeled) Modifier.semantics(mergeDescendants = true) {}.padding(top = labelHalfHeight) else Modifier)
        .then(if (isError) Modifier.semantics { error(errorMessage) } else Modifier)
        .defaultMinSize(minWidth = OutlinedTextFieldDefaults.MinWidth, minHeight = OutlinedTextFieldDefaults.MinHeight)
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
