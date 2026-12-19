// The Live Update's master switch on overseas vivo and OPPO, which stall a Live Update
// unless the app may run in the background: closed and shown off, with the reason
// and the way to the battery settings, until the user allows it.

package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiveUpdateEnableCardTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Application = RuntimeEnvironment.getApplication()
    private val switchLabel get() = context.getString(R.string.live_activity_settings_enable)

    @Test
    fun `held back, the switch is off whatever is stored, and the card offers the way out`() {
        var changes = 0
        var opened = 0
        composeRule.setContent {
            LiveUpdateEnableCard(enabled = true, heldBackBy = "vivo", onEnabledChange = { changes++ }, onOpenBatterySettings = { opened++ })
        }

        composeRule.onNodeWithText(switchLabel).assertIsOff()
        composeRule.onNodeWithText(context.getString(R.string.live_activity_blocked_background, "vivo")).assertIsDisplayed()
        composeRule.onNodeWithText(switchLabel).performClick()
        assertEquals("a closed switch does not change", 0, changes)

        composeRule.onNodeWithText(context.getString(R.string.action_go_to_settings)).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `not held back, it is the plain switch`() {
        var changedTo: Boolean? = null
        composeRule.setContent {
            LiveUpdateEnableCard(enabled = true, heldBackBy = null, onEnabledChange = { changedTo = it }, onOpenBatterySettings = {})
        }

        composeRule.onNodeWithText(switchLabel).assertIsOn()
        composeRule.onNodeWithText(switchLabel).performClick()
        assertEquals(false, changedTo)
    }
}
