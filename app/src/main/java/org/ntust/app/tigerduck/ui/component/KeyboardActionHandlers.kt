package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.text.KeyboardActionScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction

/**
 * These [KeyboardActions] for a state-based field whose keyboard shows [imeAction], run as the
 * value-based field ran them: the action's lambda, or with none, the field's own default. Inside a
 * lambda, [KeyboardActionScope.defaultKeyboardAction] is the value-based field's: Next and
 * Previous move the focus, Done hides the keyboard, any other does nothing. The field's [held]
 * text is handed to its screen first, so the lambda reads what the field shows.
 *
 * A state-based field does not tell its handler which action the keyboard sent, only that one was:
 * a keyboard that sends another than the one the field asks for runs [imeAction]'s lambda, where
 * the value-based field ran the one sent.
 */
@Composable
internal fun KeyboardActions.handlerFor(imeAction: ImeAction, held: HeldText): KeyboardActionHandler? {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val action = when (imeAction) {
        ImeAction.Done -> onDone
        ImeAction.Go -> onGo
        ImeAction.Next -> onNext
        ImeAction.Previous -> onPrevious
        ImeAction.Search -> onSearch
        ImeAction.Send -> onSend
        else -> null
    } ?: return null
    val scope = object : KeyboardActionScope {
        override fun defaultKeyboardAction(imeAction: ImeAction) {
            when (imeAction) {
                ImeAction.Next -> focusManager.moveFocus(FocusDirection.Next)
                ImeAction.Previous -> focusManager.moveFocus(FocusDirection.Previous)
                ImeAction.Done -> keyboard?.hide()
                else -> Unit
            }
        }
    }
    return KeyboardActionHandler {
        held.handOver()
        scope.action()
    }
}
