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
import org.ntust.app.tigerduck.util.JvmContext
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The privacy page shown again (#877): agreed to with both boxes, and with no way past it. */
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
    fun `nothing on the page puts it off`() {
        show()
        composeRule.onAllNodesWithText("Later").assertCountEquals(0)
    }

    @Test
    fun `back leaves the app, and the page is still to be agreed to`() {
        show()
        composeRule.runOnIdle { assertFalse(composeRule.activity.onBackPressedDispatcher.hasEnabledCallbacks()) }
        composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.runOnIdle {
            assertTrue(state.isDue)
            assertEquals("nothing kept", 0, prefs.privacyPageVersion)
        }
    }

    /** The start as MainActivityHost lays it out: the notice, then this page, then what waits for both. */
    @Test
    fun `an update notice comes before the page, and the page before What's New`() {
        var tooOld by mutableStateOf(true)
        composeRule.setContent {
            MaterialTheme {
                if (state.isDue) PrivacyPageAgain(state, initialAnalytics = false, onAnalyticsEnabled = {})
                UpdatePrompts(tooOld, setupPageShowing = state.isDue, openStore = {}) { Text("What's New") }
            }
        }
        composeRule.onAllNodesWithText("Update required").assertCountEquals(1)
        composeRule.onAllNodesWithText("What's New").assertCountEquals(0)

        tooOld = false
        composeRule.onAllNodesWithText("Update required").assertCountEquals(0)
        composeRule.onAllNodesWithText("What's New").assertCountEquals(0)

        val boxes = composeRule.onAllNodes(isToggleable())
        boxes[0].performScrollTo().performClick()
        boxes[1].performScrollTo().performClick()
        composeRule.onNodeWithText("Continue").performScrollTo().performClick()
        composeRule.onAllNodesWithText("What's New").assertCountEquals(1)
    }
}
