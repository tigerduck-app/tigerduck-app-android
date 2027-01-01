package org.ntust.app.tigerduck.ui.screen.whatsnew

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.WhatsNewSummary
import org.ntust.app.tigerduck.data.model.WhatsNewSummaryItem
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

// An update past several versions shows each one's summary in turn: every summary but the last
// moves on with Next, so Continue, which closes What's New, comes only once the last is reached.
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app this test does not need.
@Config(application = Application::class, qualifiers = "w384dp-h832dp-xxhdpi")
class WhatsNewSummaryStepsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun summary(versionCode: Int, title: String) = WhatsNewSummary(
        versionCode = versionCode,
        title = title,
        items = listOf(WhatsNewSummaryItem(title = "Row of $title", body = null, icon = null)),
    )

    private fun string(id: Int) = composeRule.activity.getString(id)

    @Test
    fun `an earlier version's summary moves on to the next one`() {
        val steps = listOf(summary(29, "What's new in 2.3.1"), summary(30, "What's new in 2.4.0")).map(WhatsNewStep::Summary)
        composeRule.setContent { WhatsNewScreen(WhatsNewFlow(steps), onDismiss = {}) }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("What's new in 2.3.1").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_next)).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("What's new in 2.4.0").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.whats_new_continue)).assertIsDisplayed()
    }

    @Test
    fun `from Settings it opens on the newest summary, and a swipe back shows the earlier one`() {
        val summaries = mapOf(29 to summary(29, "What's new in 2.3.1"), 30 to summary(30, "What's new in 2.4.0"))
        composeRule.setContent { WhatsNewScreen(checkNotNull(WhatsNewFlow.history(summaries, upTo = 30)), onDismiss = {}) }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("What's new in 2.4.0").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.whats_new_continue)).assertIsDisplayed()
        composeRule.onNodeWithTag(WHATS_NEW_PAGES_TAG).performTouchInput { swipeRight() }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("What's new in 2.3.1").assertIsDisplayed()
    }

    @Test
    fun `from Settings, back goes to the earlier summaries and then closes`() {
        val summaries = mapOf(29 to summary(29, "What's new in 2.3.1"), 30 to summary(30, "What's new in 2.4.0"))
        var closed = 0
        composeRule.setContent { WhatsNewScreen(checkNotNull(WhatsNewFlow.history(summaries, upTo = 30)), onDismiss = { closed++ }) }
        composeRule.waitForIdle()

        composeRule.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        composeRule.onNodeWithText("What's new in 2.3.1").assertIsDisplayed()
        assertEquals(0, closed)
        composeRule.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(1, closed)
    }
}
