package org.ntust.app.tigerduck.ui.screen.mail

import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.ui.component.MultilineFieldShape
import org.ntust.app.tigerduck.ui.component.rememberHeldText

/** The height a finger is entitled to, which every row of the compose page has at least. */
internal val ComposeRowHeight = 48.dp

/** The font size from which a row's title stands over its text rather than beside it, which would leave the text too narrow. */
private const val STACKED_FONT_SCALE = 1.5f

/**
 * One row of the compose page: [title] in a place of its own, beside or, at a large font size,
 * over [content]. It never moves with what is written or where the focus is.
 */
@Composable
internal fun MailComposeRow(title: String, content: @Composable () -> Unit) {
    val heading = @Composable {
        Box(Modifier.heightIn(min = ComposeRowHeight), contentAlignment = Alignment.CenterStart) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (LocalDensity.current.fontScale >= STACKED_FONT_SCALE) {
        Column(Modifier.fillMaxWidth()) {
            heading()
            content()
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            heading()
            Box(Modifier.weight(1f)) { content() }
        }
    }
}

/** The box each field of the compose page is typed in, the app's own field shape, around [content]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MailFieldBox(
    enabled: Boolean,
    interactionSource: InteractionSource,
    colors: TextFieldColors,
    shape: Shape,
    content: @Composable () -> Unit,
) {
    Box {
        Box(Modifier.matchParentSize(), propagateMinConstraints = true) {
            OutlinedTextFieldDefaults.Container(enabled = enabled, isError = false, interactionSource = interactionSource, colors = colors, shape = shape)
        }
        // With the rows' own height, Material's 56dp.
        Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { content() }
    }
}

/** The page's subject: a [MailComposeRow] like the recipients' above it. */
@Composable
internal fun MailSubjectField(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PlainField(
        value, onValueChange, enabled, onFocused, modifier, TextFieldLineLimits.SingleLine,
        KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
    ) { innerTextField ->
        MailComposeRow(title) {
            Box(Modifier.fillMaxWidth().heightIn(min = ComposeRowHeight), contentAlignment = Alignment.CenterStart) { innerTextField() }
        }
    }
}

/** The mail's text, filling the page under the rows, with [title] in its place while it is empty. */
@Composable
internal fun MailBodyField(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PlainField(
        value, onValueChange, enabled, onFocused, modifier.heightIn(min = 240.dp), TextFieldLineLimits.MultiLine(),
        KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    ) { innerTextField ->
        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            if (value.isEmpty()) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                // Read with the field, as a field's label is.
                Box(Modifier.semantics { text = AnnotatedString(title) })
            }
            innerTextField()
        }
    }
}

@Composable
private fun PlainField(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    onFocused: () -> Unit,
    modifier: Modifier,
    lineLimits: TextFieldLineLimits,
    keyboardOptions: KeyboardOptions,
    decoration: @Composable (innerTextField: @Composable () -> Unit) -> Unit,
) {
    val held = rememberHeldText(value, onValueChange = onValueChange)
    val colors = OutlinedTextFieldDefaults.colors()
    val interactionSource = remember { MutableInteractionSource() }
    CompositionLocalProvider(LocalTextSelectionColors provides colors.textSelectionColors) {
        BasicTextField(
            state = held.state,
            modifier = modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {}
                .onFocusChanged { if (it.isFocused) onFocused() },
            enabled = enabled,
            inputTransformation = held,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = if (enabled) colors.focusedTextColor else colors.disabledTextColor),
            keyboardOptions = keyboardOptions,
            lineLimits = lineLimits,
            interactionSource = interactionSource,
            cursorBrush = SolidColor(colors.cursorColor),
            decorator = { MailFieldBox(enabled, interactionSource, colors, shape = MultilineFieldShape) { decoration(it) } },
        )
    }
}
