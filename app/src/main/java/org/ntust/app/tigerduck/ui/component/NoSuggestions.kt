package org.ntust.app.tigerduck.ui.component

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.text.input.KeyboardType

/**
 * Whether a field with these options asks the keyboard for no suggestions: one for an address,
 * with correction off. Never a field for words, which may be typed in Chinese: a keyboard's
 * candidates are its suggestions.
 */
internal val KeyboardOptions.wantsNoSuggestions: Boolean
    get() = autoCorrectEnabled == false && (keyboardType == KeyboardType.Uri || keyboardType == KeyboardType.Email)

/**
 * [content], whose fields tell the keyboard to suggest nothing when [enabled]. With correction off
 * Compose only leaves out the flag that asks for it, and Samsung's keyboard then still corrects
 * a web address as it is typed.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun NoSuggestions(enabled: Boolean, content: @Composable () -> Unit) {
    val interceptor = remember(enabled) {
        PlatformTextInputInterceptor { request, next -> next.startInputMethod(if (enabled) request.withoutSuggestions() else request) }
    }
    InterceptPlatformTextInput(interceptor, content)
}

internal fun PlatformTextInputMethodRequest.withoutSuggestions() = object : PlatformTextInputMethodRequest {
    override fun createInputConnection(outAttributes: EditorInfo): InputConnection =
        this@withoutSuggestions.createInputConnection(outAttributes).also {
            outAttributes.inputType = outAttributes.inputType or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
}
