package org.ntust.app.tigerduck.ui.screen.update

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.activity.compose.setContent
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.model.WhatsNewSummary
import org.ntust.app.tigerduck.data.model.WhatsNewSummaryItem
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.ui.screen.onboarding.PrivacyPageAgain
import org.ntust.app.tigerduck.ui.screen.onboarding.PrivacyPageState
import org.ntust.app.tigerduck.ui.screen.whatsnew.WhatsNewFlow
import org.ntust.app.tigerduck.ui.screen.whatsnew.WhatsNewPage
import org.ntust.app.tigerduck.ui.screen.whatsnew.WhatsNewScreen
import org.ntust.app.tigerduck.ui.screen.whatsnew.WhatsNewStep
import org.ntust.app.tigerduck.update.UpdateNeed
import org.ntust.app.tigerduck.util.JvmContext
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** A notice that comes up over What's New or the privacy page leaves each where the student was. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-w384dp-h832dp-xxhdpi")
class UpdateNoticeKeepsPlaceTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var need by mutableStateOf(UpdateNeed.NONE)
    private var dismissals = 0

    private fun summary(versionCode: Int, title: String) = WhatsNewStep.Summary(
        WhatsNewSummary(versionCode, title, listOf(WhatsNewSummaryItem(title = "Row of $title", body = "What it does.", icon = null))),
    )

    /** A question first: the pages after it are there only once it is answered. */
    private val flow = WhatsNewFlow(
        listOf(
            WhatsNewStep.Page(
                WhatsNewPage.Custom(
                    id = "question",
                    showsNextButton = false,
                    content = { Button(onClick = it.advance) { Text("Answer") } },
                ),
            ),
            summary(29, "Page two"),
            summary(30, "Page three"),
        ),
    )

    private val screen = @Composable {
        MaterialTheme {
            UpdatePrompts(need, setupPageShowing = false, openStore = {}) {
                WhatsNewScreen(flow, onDismiss = { dismissals++ })
            }
        }
    }

    private fun tap(text: String) {
        composeRule.onNodeWithText(text).performClick()
        composeRule.waitForIdle()
    }

    private fun noticeUp() {
        need = UpdateNeed.ADVISED
        composeRule.onNodeWithText("Update Required").assertIsDisplayed()
        composeRule.onAllNodesWithText("Page two").assertCountEquals(0)
    }

    @Test
    fun `What's New comes back on its page, with its question answered`() {
        composeRule.setContent(screen)
        tap("Answer")
        composeRule.onNodeWithText("Page two").assertIsDisplayed()

        noticeUp()
        tap("Got it")
        composeRule.onNodeWithText("Page two").assertIsDisplayed()

        // Back at the question, what follows it is still there to turn to.
        composeRule.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        tap("Answer")
        tap("Next")
        composeRule.onNodeWithText("Page three").assertIsDisplayed()
        assertEquals(0, dismissals)
    }

    @Test
    fun `the page is kept through a recreation while the notice is up`() {
        composeRule.setContent(screen)
        tap("Answer")
        noticeUp()

        composeRule.activityRule.scenario.recreate()
        composeRule.runOnUiThread { composeRule.activity.setContent(content = screen) }
        composeRule.waitForIdle()
        tap("Got it")

        composeRule.onNodeWithText("Page two").assertIsDisplayed()
    }

    @Test
    fun `the privacy page keeps its ticked box under the notice`() {
        val page = PrivacyPageState(AppPreferences(JvmContext()), current = 1) { true }
        composeRule.setContent {
            MaterialTheme {
                PrivacyPageAgain(page, initialAnalytics = false, onAnalyticsEnabled = {})
                UpdatePrompts(need, setupPageShowing = page.isDue, openStore = {}) {}
            }
        }
        composeRule.onAllNodes(isToggleable())[0].performScrollTo().performClick()

        noticeUp()
        tap("Got it")

        composeRule.onAllNodes(isToggleable())[0].assertIsOn()
    }
}
