package org.ntust.app.tigerduck.ui.component

import android.app.Application
import android.view.autofill.AutofillManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.autofill.FillableData
import androidx.compose.ui.autofill.createFromText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.window.Dialog
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAutofillManager

/**
 * The phone's autofill manager, keeping how each autofill session ended: committed, which has an
 * autofill service offer to save what the fields hold, or cancelled, which saves nothing.
 */
@Implements(AutofillManager::class)
class SessionEndingAutofillManager : ShadowAutofillManager() {
    @Implementation fun commit() { endings += "commit" }

    @Implementation fun cancel() { endings += "cancel" }

    companion object {
        val endings = mutableListOf<String>()
    }
}

/**
 * The app keeps the password it signs in with, so the phone's autofill (Google Password Manager or
 * any other service) is never asked to save one: a password field leaving the screen cancels the
 * autofill session before Compose commits it, which it does once no field with a content type is
 * left. A cancelled session has nothing to commit. While the field is on the screen the session
 * stays, so a password the user already saved still fills it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, shadows = [SessionEndingAutofillManager::class])
class PasswordSaveOfferTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var shown by mutableStateOf(true)
    private var password by mutableStateOf("")
    private var revealed by mutableStateOf(false)
    private var enabled by mutableStateOf(true)

    @Before
    fun noEndingsYet() = SessionEndingAutofillManager.endings.clear()

    @Composable
    private fun PasswordField() = TigerDuckSecureTextField(
        value = password,
        onValueChange = { password = it },
        label = { Text("Password") },
        enabled = enabled,
        textObfuscationMode = if (revealed) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
    )

    private fun field() = composeRule.onNode(hasSetTextAction())

    @Test
    fun `a password field leaving the screen cancels the autofill session before anything commits it`() {
        composeRule.setContent { MaterialTheme { Column { if (shown) PasswordField() } } }
        field().performClick()
        field().performTextInput("not-a-real-password")

        composeRule.runOnIdle { shown = false }
        composeRule.waitForIdle()

        assertEquals("cancel", SessionEndingAutofillManager.endings.firstOrNull())
    }

    @Test
    fun `a sign-in dialog closing cancels the autofill session before anything commits it`() {
        composeRule.setContent { MaterialTheme { if (shown) Dialog(onDismissRequest = {}) { PasswordField() } } }
        field().performClick()
        field().performTextInput("not-a-real-password")

        composeRule.runOnIdle { shown = false }
        composeRule.waitForIdle()

        assertEquals("cancel", SessionEndingAutofillManager.endings.firstOrNull())
    }

    @Test
    fun `a field on the screen keeps its session through typing, revealing and a sign-in, so a saved password still fills it`() {
        composeRule.setContent { MaterialTheme { PasswordField() } }
        field().performClick()
        field().performTextInput("typed")
        composeRule.runOnIdle { revealed = true }
        composeRule.runOnIdle { revealed = false; enabled = false }
        composeRule.runOnIdle { enabled = true }

        field().assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentType, ContentType.Password))
        field().performSemanticsAction(SemanticsActions.OnFillData) { val _ = it(FillableData.createFromText("saved-password")!!) }

        composeRule.runOnIdle { assertEquals("saved-password", password) }
        assertEquals(emptyList<String>(), SessionEndingAutofillManager.endings)
    }
}
