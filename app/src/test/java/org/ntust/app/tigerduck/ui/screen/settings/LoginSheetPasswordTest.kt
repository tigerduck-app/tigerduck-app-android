package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The sign-in dialog's password: what is typed is signed in with from the keyboard's Go, every
 * character of it is drawn as a dot, the one just typed too, a password it starts from is there
 * from the first frame, and its clear button empties it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class LoginSheetPasswordTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val signedIn = mutableListOf<Pair<String, String>>()

    private fun show(initialPassword: String = "") = composeRule.setContent {
        TigerDuckAppTheme(darkTheme = false) {
            LoginSheet(
                title = "Sign in",
                usernamePlaceholder = "Student ID",
                passwordPlaceholder = "Password",
                initialUsername = "B11300001",
                initialPassword = initialPassword,
                isLoggingIn = false,
                loginError = null,
                onLogin = { username, password -> signedIn += username to password },
                onDismiss = {},
            )
        }
    }

    private val isPassword = hasSetTextAction() and hasText("Password")

    private fun password() = composeRule.onNode(isPassword)

    /** The text the field lays out and draws, which is not what it holds while it is obscured. */
    private fun SemanticsNodeInteraction.drawn(): String {
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.runOnIdle { fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts) }
        return layouts.first().layoutInput.text.text
    }

    @Test
    fun `the password typed is signed in with from the keyboard's Go`() {
        show()
        password().performTextInput("not-a-real-password")
        password().performImeAction()
        assertEquals(listOf("B11300001" to "not-a-real-password"), signedIn)
    }

    @Test
    fun `every character is drawn as a dot, the one just typed too`() {
        show()
        password().performTextInput("abc")
        assertEquals("•••", password().drawn())
        password().performTextInput("d")
        assertEquals("••••", password().drawn())
    }

    @Test
    fun `a password the dialog starts from is there from the first frame`() {
        show(initialPassword = "stored")
        assertEquals("•".repeat(6), password().drawn())
        password().performImeAction()
        assertEquals(listOf("B11300001" to "stored"), signedIn)
    }

    @Test
    fun `the clear button empties the password`() {
        show()
        password().performTextInput("not-a-real-password")
        val clear = composeRule.activity.getString(R.string.action_clear_text)
        composeRule.onNode(hasContentDescription(clear) and hasAnyAncestor(isPassword)).performClick()
        assertEquals("", password().drawn())
        password().performTextInput("x")
        password().performImeAction()
        assertEquals(listOf("B11300001" to "x"), signedIn)
    }
}
