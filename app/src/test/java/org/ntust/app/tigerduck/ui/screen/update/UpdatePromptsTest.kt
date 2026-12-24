package org.ntust.app.tigerduck.ui.screen.update

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** The one update notice: read and closed, it leaves the app usable (#611). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class UpdatePromptsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var tooOld by mutableStateOf(false)
    private var setupPage by mutableStateOf(false)
    private var opened = 0

    private fun show(first: Boolean) {
        tooOld = first
        composeRule.setContent { MaterialTheme { UpdatePrompts(tooOld, setupPage, openStore = { opened++ }) { Text("Another prompt") } } }
    }

    private fun prompts() = composeRule.onAllNodesWithText("Update Required")

    private fun others() = composeRule.onAllNodesWithText("Another prompt")

    private fun back() = composeRule.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }

    @Test
    fun `nothing shows while the backend serves this version`() {
        show(false)
        prompts().assertCountEquals(0)
        others().assertCountEquals(1)
    }

    @Test
    fun `it closes once read, and stays closed`() {
        show(true)
        prompts().assertCountEquals(1)
        composeRule.onNodeWithText("Got it").performClick()
        prompts().assertCountEquals(0)
        assertEquals(0, opened)
    }

    @Test
    fun `closed, it stays closed through a rotation and comes back with a new process`() {
        var run by mutableStateOf("one")
        val content = @Composable { MaterialTheme { UpdatePrompts(true, false, openStore = {}, run = run) {} } }
        fun recreate() {
            composeRule.activityRule.scenario.recreate()
            composeRule.runOnUiThread { composeRule.activity.setContent(content = content) }
            composeRule.waitForIdle()
        }
        composeRule.setContent(content)
        composeRule.onNodeWithText("Got it").performClick()

        recreate()
        prompts().assertCountEquals(0)

        run = "two"
        recreate()
        prompts().assertCountEquals(1)
    }

    @Test
    fun `back closes it too`() {
        show(true)
        back()
        prompts().assertCountEquals(0)
    }

    @Test
    fun `Update opens the store, and the app is there on the way back`() {
        show(true)
        composeRule.onNodeWithText("Update").performClick()
        assertEquals(1, opened)
        prompts().assertCountEquals(0)
    }

    /** The optional update prompt, What's New and the first-trigger prompts, all of them [others] here. */
    @Test
    fun `the prompts that wait show without a notice, and again once it is read`() {
        show(false)
        others().assertCountEquals(1)

        tooOld = true
        prompts().assertCountEquals(1)
        others().assertCountEquals(0)

        composeRule.onNodeWithText("Got it").performClick()
        prompts().assertCountEquals(0)
        others().assertCountEquals(1)
    }

    @Test
    fun `a minimum this version meets takes the notice down`() {
        show(true)
        tooOld = false
        prompts().assertCountEquals(0)
        others().assertCountEquals(1)
    }

    @Test
    fun `they wait for the wizard or the privacy page, which holds back no notice`() {
        setupPage = true
        show(false)
        others().assertCountEquals(0)

        tooOld = true
        prompts().assertCountEquals(1)
        composeRule.onNodeWithText("Got it").performClick()
        others().assertCountEquals(0)

        setupPage = false
        others().assertCountEquals(1)
    }
}
