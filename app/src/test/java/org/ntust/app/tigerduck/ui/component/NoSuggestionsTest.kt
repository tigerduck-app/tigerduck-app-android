package org.ntust.app.tigerduck.ui.component

import android.app.Application
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.input.KeyboardType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the keyboard is told of a field, read as the keyboard reads it: from the focused view's EditorInfo. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class NoSuggestionsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun suggestsNothing(options: KeyboardOptions): Boolean {
        compose.setContent { TigerDuckTextField("", {}, Modifier.testTag("field"), keyboardOptions = options) }
        compose.onNodeWithTag("field").performClick()
        compose.waitForIdle()
        return compose.runOnIdle {
            val info = EditorInfo()
            checkNotNull(compose.activity.window.decorView.editor(info)) { "no field takes input" }
            info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0
        }
    }

    private fun View.editor(info: EditorInfo): Any? = onCreateInputConnection(info)
        ?: (this as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { group.getChildAt(it).editor(info) } }

    @Test
    fun `a web address with correction off asks for no suggestions`() =
        assertEquals(true, suggestsNothing(KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri)))

    @Test
    fun `an email address with correction off asks for no suggestions`() =
        assertEquals(true, suggestsNothing(KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email)))

    /** A search may be typed in Chinese, whose candidates are the keyboard's suggestions. */
    @Test
    fun `words keep their suggestions, correction off or not`() =
        assertEquals(false, suggestsNothing(KeyboardOptions(autoCorrectEnabled = false)))

    @Test
    fun `an address that allows correction is left as it is`() =
        assertEquals(false, suggestsNothing(KeyboardOptions(keyboardType = KeyboardType.Uri)))
}
