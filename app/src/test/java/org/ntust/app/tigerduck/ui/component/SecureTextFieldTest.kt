package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The app's password field: what is typed is its screen's at once, the screen clearing it empties
 * it, every character is drawn and told as a dot until it is revealed, its keyboard action runs with the
 * password typed, and it is the same pill as every other field.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SecureTextFieldTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var password by mutableStateOf("")
    private var revealed by mutableStateOf(false)
    private var submitted: String? = null

    private fun show() = composeRule.setContent {
        MaterialTheme {
            TigerDuckSecureTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                textObfuscationMode = if (revealed) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submitted = password }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    private fun field() = composeRule.onNode(hasSetTextAction())

    private fun SemanticsNodeInteraction.drawn(): String {
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.runOnIdle { fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts) }
        return layouts.first().layoutInput.text.text
    }

    /** The text an accessibility service reads of the field. */
    private fun SemanticsNodeInteraction.told(): String {
        val node = fetchSemanticsNode()
        return composeRule.runOnIdle {
            (node.root as ViewRootForTest).view.accessibilityNodeProvider.createAccessibilityNodeInfo(node.id)!!.text.toString()
        }
    }

    @Test
    fun `what is typed is the screen's at once`() {
        show()
        field().performTextInput("not-a-real-password")
        assertEquals("not-a-real-password", composeRule.runOnUiThread { password })
    }

    @Test
    fun `the screen clearing the password empties the field`() {
        show()
        field().performTextInput("not-a-real-password")
        composeRule.runOnIdle { password = "" }
        assertEquals("", field().drawn())
        field().performTextInput("x")
        composeRule.runOnIdle { assertEquals("x", password) }
    }

    @Test
    fun `every character is drawn as a dot, the one just typed too`() {
        show()
        field().performTextInput("abc")
        assertEquals("•••", field().drawn())
        field().performTextInput("d")
        assertEquals("••••", field().drawn())
        field().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
    }

    @Test
    fun `revealed it draws the password, and hidden again dots, the keyboard staying on it`() {
        show()
        field().performClick()
        field().performTextInput("abc")
        composeRule.runOnIdle { revealed = true }
        assertEquals("abc", field().drawn())
        composeRule.runOnIdle { revealed = false }
        assertEquals("•••", field().drawn())
        field().assertIsFocused()
    }

    /** As Android's own password field tells it: an accessibility service learns how long it is, not what it says. */
    @Test
    fun `hidden it tells an accessibility service dots, and revealed the password`() {
        show()
        field().performTextInput("abc")
        assertEquals("•••", field().told())
        composeRule.runOnIdle { revealed = true }
        assertEquals("abc", field().told())
        composeRule.runOnIdle { revealed = false }
        field().performTextInput("d")
        assertEquals("••••", field().told())
    }

    /** What is filled in for the student and read back by autofill stays the password itself. */
    @Test
    fun `hidden it still holds the password typed`() {
        show()
        field().performTextInput("abc")
        field().performTextInput("d")
        assertEquals("abcd", composeRule.runOnIdle { password })
        assertEquals("abcd", field().fetchSemanticsNode().config[SemanticsProperties.InputText].text)
    }

    @Test
    fun `the keyboard's action runs with the password just typed`() {
        show()
        field().performTextInput("not-a-real-password")
        field().performImeAction()
        assertEquals("not-a-real-password", submitted)
    }

    @Test
    fun `a password the screen starts from is drawn from the first frame`() {
        password = "stored"
        show()
        assertEquals("•".repeat(6), field().drawn())
    }

    @Test
    fun `it is the same pill as the app's other fields, its label set in as theirs is`() {
        composeRule.setContent {
            MaterialTheme {
                Column {
                    TigerDuckTextField("", {}, label = { Text("Account") }, singleLine = true, shape = FieldShape, modifier = Modifier.fillMaxWidth())
                    TigerDuckSecureTextField("", {}, label = { Text("Password") }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
        val plain = composeRule.onNode(hasSetTextAction() and hasText("Account")).getBoundsInRoot()
        val secure = composeRule.onNode(hasSetTextAction() and hasText("Password")).getBoundsInRoot()
        assertEquals(plain.bottom - plain.top, secure.bottom - secure.top)
        val plainLabel = composeRule.onNode(hasText("Account"), useUnmergedTree = true).getBoundsInRoot()
        val secureLabel = composeRule.onNode(hasText("Password"), useUnmergedTree = true).getBoundsInRoot()
        assertEquals(plainLabel.left - plain.left, secureLabel.left - secure.left)
        assertEquals(plainLabel.top - plain.top, secureLabel.top - secure.top)
    }
}
