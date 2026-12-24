package org.ntust.app.tigerduck.ui.screen.update

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.material3.MaterialTheme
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.update.UpdateNeed
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** The one update notice: firm below the minimum version (#611), one that can be read and closed after a 410. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class UpdateRequiredHostTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var need by mutableStateOf(UpdateNeed.NONE)
    private var opened = 0

    private fun show(first: UpdateNeed) {
        need = first
        composeRule.setContent { MaterialTheme { UpdateRequiredHost(need, openStore = { opened++ }) } }
    }

    private fun prompts() = composeRule.onAllNodesWithText("Update Required")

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

    /**
     * Where the two signals meet, read from the source, as the Activity cannot be built here: the
     * optional prompt gives way to this one.
     */
    @Test
    fun `the Activity shows one update prompt at a time`() {
        val rel = "src/main/java/org/ntust/app/tigerduck/MainActivity.kt"
        val activity = listOf(File(rel), File("app/$rel")).first { it.isFile }.readText()
        assertTrue("UpdatePromptHost(updateChecker, held = need != UpdateNeed.NONE" in activity)
        assertTrue("UpdateNeed.of(apiRetired, belowMinimum)" in activity)
    }
}
