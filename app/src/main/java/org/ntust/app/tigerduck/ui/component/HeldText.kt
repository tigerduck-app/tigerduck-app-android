package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange

/**
 * A field's [TextFieldState] kept to a value its screen holds, as Foundation's value-based field
 * kept itself. Every edit the user makes (typing, pasting, autofill) reaches the screen's
 * `onValueChange` as it is made, before a keyboard action or anything else reads the screen's
 * value; and at every composition the field shows the screen's value, so a screen that clears the
 * field, rewrites what was typed, turns an edit down, or restores a value after the activity was
 * recreated, is what the field shows.
 *
 * It is the field's [InputTransformation], which every user edit runs through. One that does not
 * (an undo) is caught at the next composition, handed over, and the screen's answer followed. An
 * undo reaches back only to the screen's last change of the text.
 */
internal class HeldText(initial: String, cursorAtEnd: Boolean = false) : InputTransformation {
    /**
     * The cursor starts at the start, as the value-based field's `TextFieldValue(text)` did, or with
     * [cursorAtEnd] at the end, where a name that is edited goes on.
     */
    val state = TextFieldState(initial, if (cursorAtEnd) TextRange(initial.length) else TextRange.Zero)

    /**
     * What the screen was last handed or last showed: the field and the screen agree on it. State,
     * so that handing over an undo composes the field again to follow the screen's answer.
     */
    var agreed by mutableStateOf(initial)
        private set
    private var onValueChange: (String) -> Unit = {}

    override fun TextFieldBuffer.transformInput() {
        val typed = asCharSequence().toString()
        if (typed != agreed) {
            agreed = typed
            onValueChange(typed)
        }
    }

    /**
     * Hands the screen an edit no transformation saw (an undo) at once, rather than at the next
     * composition, for a keyboard action that reads the screen's value straight after it.
     */
    fun handOver() {
        val shown = state.text.toString()
        if (shown != agreed) {
            agreed = shown
            onValueChange(shown)
        }
    }

    /** After a composition that showed [shown], with [lastAgreed] agreed on, and the screen's [value]. */
    fun follow(shown: String, lastAgreed: String, value: String, onValueChange: (String) -> Unit) {
        this.onValueChange = onValueChange
        when {
            // An edit that did not run through the transformation.
            shown != lastAgreed -> handOver()
            // The screen's own change, or its answer to an edit, which the field takes as the
            // value-based field did: the text replaced, the selection kept where it still fits.
            // Not undone, nor what came before it: an undo would bring back text the screen turned
            // down or cleared, and turning it down again would make another step to undo.
            shown != value -> {
                val selection = state.selection
                state.edit {
                    replace(0, length, value)
                    this.selection = TextRange(selection.start.coerceAtMost(value.length), selection.end.coerceAtMost(value.length))
                }
                state.undoState.clearHistory()
                agreed = value
            }
        }
    }
}

/** A [HeldText] for a field showing [value], which hands every edit to [onValueChange]; its cursor starts at the end with [cursorAtEnd]. */
@Composable
internal fun rememberHeldText(value: String, cursorAtEnd: Boolean = false, onValueChange: (String) -> Unit): HeldText {
    val held = remember { HeldText(value, cursorAtEnd) }
    // Read here, so that every edit composes the field again and the screen's answer is followed.
    val shown = held.state.text.toString()
    val agreed = held.agreed
    SideEffect { held.follow(shown, agreed, value, onValueChange) }
    return held
}
