package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A pushed Moodle screen's bar offers the page on the site only once it knows that page. */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class OpenInMoodleActionTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val label get() = composeRule.activity.getString(R.string.action_open_in_moodle)

    @Test
    fun `a screen with no page on the site has no button`() {
        composeRule.setContent {
            PageScaffold(title = "Forum", onBack = {}, actions = { OpenInMoodleAction(null) }) {}
        }
        composeRule.onNodeWithContentDescription(label).assertDoesNotExist()
    }

    @Test
    fun `a screen with a page offers it, saying so first to whatever it would stop`() {
        var told = 0
        composeRule.setContent {
            PageScaffold(
                title = "Forum",
                onBack = {},
                actions = { OpenInMoodleAction("/mod/forum/view.php?id=1", willOpenPage = { told++ }) },
            ) {}
        }
        composeRule.onNodeWithContentDescription(label).assertIsDisplayed().performClick()
        assertEquals(1, told)
    }

    private val inApp get() = composeRule.activity.getString(R.string.action_open_in_moodle_app)
    private val inBrowser get() = composeRule.activity.getString(R.string.action_open_in_app_browser)

    @Test
    fun `held, it offers the Moodle app and the browser, the setting's own checked, and opens nothing itself`() {
        var told = 0
        composeRule.setContent {
            OpenInMoodleAction("/mod/forum/view.php?id=1", hasMoodleApp = true, willOpenPage = { told++ })
        }
        composeRule.onNodeWithContentDescription(label).performTouchInput { longClick() }

        composeRule.onNodeWithText(inBrowser).assertIsDisplayed().assertIsNotSelected()
        assertEquals("letting go of the long press is no tap", 0, told)
        assertNull(shadowOf(composeRule.activity).nextStartedActivity)

        composeRule.onNodeWithText(inApp).assertIsSelected().performClick()
        assertEquals(1, told)
        val opened = shadowOf(composeRule.activity).nextStartedActivity
        assertEquals(MoodlePage.deepLink("/mod/forum/view.php?id=1"), opened.dataString)
        composeRule.onNodeWithText(inApp).assertDoesNotExist()
    }

    @Test
    fun `the button over a page of text offers the same`() {
        composeRule.setContent { OpenInMoodleFab("/mod/forum/discuss.php?d=1", hasMoodleApp = true) }
        composeRule.onNodeWithContentDescription(label).performTouchInput { longClick() }
        composeRule.onNodeWithText(inApp).assertIsDisplayed()
        composeRule.onNodeWithText(inBrowser).assertIsDisplayed()
    }

    @Test
    fun `without the Moodle app there is nothing to choose`() {
        composeRule.setContent { OpenInMoodleAction("/mod/forum/view.php?id=1", hasMoodleApp = false) }
        composeRule.onNodeWithContentDescription(label).performTouchInput { longClick() }
        composeRule.onNodeWithText(inApp).assertDoesNotExist()
    }
}
