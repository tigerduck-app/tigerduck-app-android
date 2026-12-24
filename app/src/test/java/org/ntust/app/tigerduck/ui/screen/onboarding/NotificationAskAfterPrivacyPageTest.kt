package org.ntust.app.tigerduck.ui.screen.onboarding

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.ui.screen.update.UpdatePrompts
import org.ntust.app.tigerduck.update.UpdateNeed
import org.ntust.app.tigerduck.util.JvmContext
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A start that opens with the privacy page asks for notifications once the page is closed, however
 * it was, and never over another prompt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class NotificationAskAfterPrivacyPageTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var inWizard by mutableStateOf(false)
    private var whatsNew by mutableStateOf(false)
    private var need by mutableStateOf(UpdateNeed.NONE)
    private val page = PrivacyPageState(AppPreferences(JvmContext()), current = 1) { !inWizard }
    private var asked = 0

    private fun show() = composeRule.setContent {
        MaterialTheme {
            UpdatePrompts(need, setupPageShowing = inWizard || page.isDue, openStore = {}) {
                NotificationAskAfterPrivacyPage(page, othersAsking = whatsNew, ask = { asked++ })
            }
        }
    }

    private fun assertAsked(times: Int) = composeRule.runOnIdle { assertEquals(times, asked) }

    @Test
    fun `Continue asks, once`() {
        show()
        assertAsked(0)
        composeRule.runOnIdle { page.agree() }
        assertAsked(1)

        whatsNew = true
        assertAsked(1)
        whatsNew = false
        assertAsked(1)
    }

    /** Back is Later (PrivacyPageAgainTest). */
    @Test
    fun `Later asks too`() {
        show()
        composeRule.runOnIdle { page.postpone() }
        assertAsked(1)
    }

    @Test
    fun `What's New, which opens as the page closes, comes first`() {
        whatsNew = true
        show()
        composeRule.runOnIdle { page.agree() }
        assertAsked(0)

        whatsNew = false
        assertAsked(1)
    }

    @Test
    fun `an update notice holds it, a firm one for as long as it is up`() {
        need = UpdateNeed.REQUIRED
        show()
        composeRule.runOnIdle { page.agree() }
        assertAsked(0)

        need = UpdateNeed.NONE
        assertAsked(1)
    }

    @Test
    fun `the wizard, whose own page asks, leaves nothing to ask`() {
        inWizard = true
        show()
        composeRule.runOnIdle {
            page.agree()
            inWizard = false
        }
        assertAsked(0)
    }

    /** The Activity opened again in the same process asked in its onCreate, with What's New still up. */
    @Test
    fun `a launch prompt already seen to is not asked again`() {
        whatsNew = true
        show()
        composeRule.runOnIdle {
            page.postpone()
            page.notificationAskDone()
        }
        whatsNew = false
        assertAsked(0)
        assertFalse(page.owesNotificationAsk)
    }
}
