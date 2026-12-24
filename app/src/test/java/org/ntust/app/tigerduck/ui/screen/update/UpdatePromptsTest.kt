package org.ntust.app.tigerduck.ui.screen.update

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.update.UpdateNeed
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** The one update notice: firm below the minimum version (#611), one that can be read and closed after a 410. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class UpdatePromptsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var need by mutableStateOf(UpdateNeed.NONE)
    private var setupPage by mutableStateOf(false)
    private var opened = 0

    private fun show(first: UpdateNeed) {
        need = first
        composeRule.setContent { MaterialTheme { UpdatePrompts(need, setupPage, openStore = { opened++ }) { Text("Another prompt") } } }
    }

    private fun prompts() = composeRule.onAllNodesWithText("Update Required")

    private fun others() = composeRule.onAllNodesWithText("Another prompt")

    @Test
    fun `nothing shows while the backend serves this version`() {
        show(UpdateNeed.NONE)
        prompts().assertCountEquals(0)
    }

    @Test
    fun `below the minimum it stays, after the store was opened too, until the minimum is met`() {
        show(UpdateNeed.REQUIRED)
        composeRule.onAllNodesWithText("Got it").assertCountEquals(0)

        composeRule.onNodeWithText("Update").performClick()
        assertEquals(1, opened)
        composeRule.onNodeWithText("Update Required").assertIsDisplayed()
        composeRule.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        composeRule.onNodeWithText("Update Required").assertIsDisplayed()

        need = UpdateNeed.NONE
        prompts().assertCountEquals(0)
    }

    @Test
    fun `after a 410 alone it closes once read, and stays closed`() {
        show(UpdateNeed.ADVISED)
        composeRule.onNodeWithText("Got it").performClick()
        prompts().assertCountEquals(0)
    }

    @Test
    fun `a minimum learned after the 410 turns the same notice firm, never a second one`() {
        show(UpdateNeed.ADVISED)
        need = UpdateNeed.REQUIRED
        prompts().assertCountEquals(1)
        composeRule.onAllNodesWithText("Got it").assertCountEquals(0)
    }

    /** The optional update prompt, What's New and the first-trigger prompts, all of them [others] here. */
    @Test
    fun `the prompts that wait show without a notice, and again once the 410's is read`() {
        show(UpdateNeed.NONE)
        others().assertCountEquals(1)

        need = UpdateNeed.ADVISED
        prompts().assertCountEquals(1)
        others().assertCountEquals(0)

        composeRule.onNodeWithText("Got it").performClick()
        prompts().assertCountEquals(0)
        others().assertCountEquals(1)
    }

    @Test
    fun `below the minimum they wait for as long as it holds, the 410's notice read or not`() {
        show(UpdateNeed.ADVISED)
        composeRule.onNodeWithText("Got it").performClick()
        need = UpdateNeed.REQUIRED
        prompts().assertCountEquals(1)
        others().assertCountEquals(0)

        composeRule.onNodeWithText("Update").performClick()
        others().assertCountEquals(0)

        need = UpdateNeed.NONE
        others().assertCountEquals(1)
    }

    @Test
    fun `they wait for the wizard or the privacy page, which holds back no notice`() {
        setupPage = true
        show(UpdateNeed.NONE)
        others().assertCountEquals(0)

        need = UpdateNeed.ADVISED
        prompts().assertCountEquals(1)
        composeRule.onNodeWithText("Got it").performClick()
        others().assertCountEquals(0)

        setupPage = false
        others().assertCountEquals(1)
    }
}
