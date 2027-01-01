package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Application
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A mail whose page's renderer process ends: Retry in its place, rather than the app ending with it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class MailRendererGoneTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: Int) = composeRule.activity.getString(id)

    private val gone = object : RenderProcessGoneDetail() {
        override fun didCrash() = true
        override fun rendererPriorityAtExit() = 0
    }

    @Test
    fun `a lost renderer shows Retry, and the page is made again only when it is asked for`() {
        val made = mutableListOf<WebView>()
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            MailWebView("<p>Hello</p>", emptySet(), linkCount = 0, backgroundColor = 0, onLink = {}, createWebView = { WebView(it).also(made::add) })
        }
        composeRule.waitForIdle()

        repeat(2) { round ->
            composeRule.runOnUiThread { assertTrue(made.last().webViewClient.onRenderProcessGone(made.last(), gone)) }
            composeRule.waitForIdle()
            composeRule.onNodeWithText(text(R.string.school_mail_load_failed_title)).assertIsDisplayed()
            assertTrue(shadowOf(made.last()).wasDestroyCalled())

            // Scrolled out of the list and back, or the screen made anew: the same mail would only end it again.
            restoration.emulateSavedInstanceStateRestore()
            composeRule.onNodeWithText(text(R.string.school_mail_load_failed_title)).assertIsDisplayed()
            assertEquals(round + 1, made.size)

            composeRule.onNodeWithText(text(R.string.action_retry)).performClick()
            composeRule.waitForIdle()
            assertEquals(round + 2, made.size)
        }
    }
}
