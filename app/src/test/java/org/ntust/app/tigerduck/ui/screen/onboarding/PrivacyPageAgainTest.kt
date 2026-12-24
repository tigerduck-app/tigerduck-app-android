package org.ntust.app.tigerduck.ui.screen.onboarding

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.ui.screen.update.UpdatePrompts
import org.ntust.app.tigerduck.update.UpdateNeed
import org.ntust.app.tigerduck.util.JvmContext
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The privacy page shown again (#877): agreed to with both boxes, or put off. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class PrivacyPageAgainTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val prefs = AppPreferences(JvmContext())
    private val state = PrivacyPageState(prefs, current = 1) { true }
    private val analytics = mutableListOf<Boolean>()

    private fun show() {
        composeRule.setContent {
            MaterialTheme { PrivacyPageAgain(state, initialAnalytics = false, onAnalyticsEnabled = { analytics += it }) }
        }
    }

    @Test
    fun `Continue takes both boxes, and changes no other choice`() {
        show()
        val boxes = composeRule.onAllNodes(isToggleable())
        boxes.assertCountEquals(if (PrivacyPageBuild.OFFERS_ANALYTICS) 3 else 2)
        composeRule.onNodeWithText("Continue").assertIsNotEnabled()
        boxes[0].performScrollTo().performClick()
        composeRule.onNodeWithText("Continue").assertIsNotEnabled()
        boxes[1].performScrollTo().performClick()
        composeRule.onNodeWithText("Continue").performScrollTo().performClick()

        composeRule.runOnIdle {
            assertFalse(state.isDue)
            assertEquals(1, prefs.privacyPageVersion)
            assertEquals(emptyList<Boolean>(), analytics)
        }
    }

    @Test
    fun `Later puts it off`() {
        show()
        composeRule.onNodeWithText("Later").performScrollTo().performClick()
        composeRule.runOnIdle { assertPutOff() }
    }

    @Test
    fun `back puts it off too, and leaves the app open`() {
        show()
        composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.runOnIdle {
            assertPutOff()
            assertFalse(composeRule.activity.isFinishing)
        }
    }

    /** The start as MainActivityHost lays it out: the notice, then this page, then what waits for both. */
    @Test
    fun `a firm update notice comes before the page, and the page before What's New`() {
        var need by mutableStateOf(UpdateNeed.REQUIRED)
        composeRule.setContent {
            MaterialTheme {
                if (state.isDue) PrivacyPageAgain(state, initialAnalytics = false, onAnalyticsEnabled = {})
                UpdatePrompts(need, setupPageShowing = state.isDue, openStore = {}) { Text("What's New") }
            }
        }
        composeRule.onAllNodesWithText("Update Required").assertCountEquals(1)
        composeRule.onAllNodesWithText("What's New").assertCountEquals(0)

        need = UpdateNeed.NONE
        composeRule.onAllNodesWithText("Update Required").assertCountEquals(0)
        composeRule.onAllNodesWithText("What's New").assertCountEquals(0)

        composeRule.onNodeWithText("Later").performScrollTo().performClick()
        composeRule.onAllNodesWithText("What's New").assertCountEquals(1)
    }

    private fun assertPutOff() {
        assertFalse("closed", state.isDue)
        assertEquals("nothing kept", 0, prefs.privacyPageVersion)
        assertTrue("asked at the next start", PrivacyPageState(prefs, current = 1) { true }.isDue)
    }
}
