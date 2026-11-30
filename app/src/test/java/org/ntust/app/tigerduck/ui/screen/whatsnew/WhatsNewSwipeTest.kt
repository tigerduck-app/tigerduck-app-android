package org.ntust.app.tigerduck.ui.screen.whatsnew

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mail
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The pages turn with a swipe too, either way. A question (two buttons that decide something)
 * holds the swipe forward until it has an answer; once answered, going back and swiping on past it
 * is fine.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class WhatsNewSwipeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(s: String) = WhatsNewText(en = s, zhHant = s)

    private fun feature(name: String) = WhatsNewPage.Feature(
        id = name,
        visual = WhatsNewVisual.Icon(Icons.Filled.Mail),
        title = text(name),
        body = text("About $name."),
    )

    private var applied = 0
    private var declined = 0

    private val question = WhatsNewPage.OptIn(
        id = "question",
        visual = WhatsNewVisual.Icon(Icons.Filled.Mail),
        title = text("Change the bar?"),
        body = text("We suggest it."),
        confirmLabel = text("Apply suggested"),
        declineLabel = text("Keep mine"),
        apply = { applied++ },
        onDecline = { declined++ },
    )

    private fun open(vararg pages: WhatsNewPage) {
        composeRule.setContent { WhatsNewScreen(WhatsNewFlow(pages = pages.toList(), summary = null), onDismiss = {}) }
        composeRule.waitForIdle()
    }

    private fun swipe(forward: Boolean) {
        composeRule.onNodeWithTag(WHATS_NEW_PAGES_TAG).performTouchInput { if (forward) swipeLeft() else swipeRight() }
        composeRule.waitForIdle()
    }

    private fun shows(title: String) = composeRule.onNodeWithText(title).assertIsDisplayed()

    @Test
    fun `a swipe turns a page forward, and back`() {
        open(feature("First"), feature("Second"), feature("Third"))

        swipe(forward = true)
        shows("Second")
        swipe(forward = true)
        shows("Third")
        swipe(forward = false)
        shows("Second")
    }

    @Test
    fun `the last page goes no further with a swipe`() {
        open(feature("First"), feature("Second"))

        swipe(forward = true)
        swipe(forward = true)

        shows("Second")
    }

    @Test
    fun `a question holds the swipe forward until it is answered`() {
        open(feature("First"), question, feature("After"))
        swipe(forward = true)
        shows("Change the bar?")

        swipe(forward = true)

        shows("Change the bar?")
        assertEquals(0, applied + declined)
    }

    @Test
    fun `answered, a question lets a swipe go past it after going back`() {
        open(feature("First"), question, feature("After"))
        swipe(forward = true)
        composeRule.onNodeWithText("Keep mine").performClick()
        composeRule.waitForIdle()
        shows("After")

        swipe(forward = false)
        shows("Change the bar?")
        swipe(forward = true)

        shows("After")
        assertEquals(1, declined)
        assertEquals(0, applied)
    }

    @Test
    fun `a swipe back from a question is never held`() {
        open(feature("First"), question, feature("After"))
        swipe(forward = true)

        swipe(forward = false)

        shows("First")
    }
}
