package org.ntust.app.tigerduck.ui.screen.update

import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.MainActivityHost
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.util.RequestStopRule
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The page of a version that must be updated (#611): it takes the app's place, and gives it back. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class RequiredUpdateWallTest {

    @get:Rule(order = 0) val requests = RequestStopRule()

    @get:Rule(order = 1) val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var opened = 0
    private var backs = 0

    /** The app: a page with something on it, a back handler and a dialog. */
    private val content = @Composable {
        MaterialTheme {
            RequiredUpdateWall(openStore = { opened++ }) {
                var taps by rememberSaveable { mutableIntStateOf(0) }
                BackHandler { backs++ }
                Button(onClick = { taps++ }) { Text("Tapped $taps") }
                Dialog(onDismissRequest = {}) { Text("A dialog") }
            }
        }
    }

    private fun stopped(stopped: Boolean) {
        RequestStop.set(stopped)
        composeRule.waitForIdle()
    }

    private fun assertPage() {
        composeRule.onNodeWithText("Update required").assertIsDisplayed()
        // The unmerged tree too, so nothing is left for TalkBack either.
        composeRule.onAllNodesWithText("Tapped", substring = true, useUnmergedTree = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("A dialog", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `the app shows while nothing is required`() {
        composeRule.setContent(content)
        composeRule.onNodeWithText("Tapped 0").assertExists()
        composeRule.onAllNodesWithText("Update required").assertCountEquals(0)
    }

    @Test
    fun `a start that is blocked shows the page from its first frame, and one button`() {
        RequestStop.set(true)
        composeRule.setContent(content)
        assertPage()
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)

        composeRule.onNodeWithText("Update").performClick()
        assertEquals(1, opened)
        assertPage()
    }

    @Test
    fun `a block that falls later takes the whole app away, and its end brings it back as it was`() {
        composeRule.setContent(content)
        composeRule.onNodeWithText("Tapped 0").performClick()
        stopped(true)
        assertPage()

        stopped(false)
        composeRule.onNodeWithText("Tapped 1").assertExists()
        composeRule.onAllNodesWithText("Update required").assertCountEquals(0)
    }

    private class PageModel : ViewModel()

    /** What a page holds in memory alone, such as a mail being written, is there again too. */
    @Test
    fun `the page the student was on comes back with its own view model`() {
        val seen = mutableListOf<ViewModel>()
        composeRule.setContent {
            RequiredUpdateWall(openStore = {}) {
                val nav = rememberNavController()
                NavHost(nav, startDestination = "home") {
                    composable("home") { Button(onClick = { nav.navigate("page") }) { Text("Open") } }
                    composable("page") {
                        val model = viewModel { PageModel() }
                        LaunchedEffect(Unit) { seen += model }
                        Text("The page")
                    }
                }
            }
        }
        composeRule.onNodeWithText("Open").performClick()
        composeRule.onNodeWithText("The page").assertExists()
        stopped(true)
        composeRule.onAllNodesWithText("The page").assertCountEquals(0)

        stopped(false)
        composeRule.onNodeWithText("The page").assertExists()
        assertEquals(2, seen.size)
        assertSame(seen[0], seen[1])
    }

    @Test
    fun `it stays through a rotation, with what the app had saved under it`() {
        composeRule.setContent(content)
        composeRule.onNodeWithText("Tapped 0").performClick()
        stopped(true)

        composeRule.activityRule.scenario.recreate()
        composeRule.runOnUiThread { composeRule.activity.setContent(content = content) }
        composeRule.waitForIdle()
        assertPage()

        stopped(false)
        composeRule.onNodeWithText("Tapped 1").assertExists()
    }

    @Test
    fun `back is the system's, which leaves the app`() {
        RequestStop.set(true)
        composeRule.setContent(content)
        composeRule.runOnUiThread { assertFalse(composeRule.activity.onBackPressedDispatcher.hasEnabledCallbacks()) }
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(0, backs)
    }

    /** Another activity of the app's, alone in its task as Robolectric starts one. */
    class Other : ComponentActivity() {
        var closed: Boolean? = null

        override fun onCreate(savedInstanceState: android.os.Bundle?) {
            super.onCreate(savedInstanceState)
            closed = closesForRequiredUpdate()
        }
    }

    private fun Other.openedNext(): Intent? = shadowOf(this).nextStartedActivity

    @Test
    fun `another activity opened while blocked gives way to the update page`() {
        RequestStop.set(true)
        Robolectric.buildActivity(Other::class.java).use { controller ->
            val other = controller.create().get()
            assertEquals(true, other.closed)
            assertTrue(other.isFinishing)
            assertEquals(MainActivityHost::class.java.name, other.openedNext()?.component?.className)
        }
    }

    @Test
    fun `one open as the block falls closes, in front with the update page and in the background without it`() {
        for (inFront in listOf(true, false)) {
            RequestStop.set(false)
            Robolectric.buildActivity(Other::class.java).use { controller ->
                val other = controller.setup().get()
                assertEquals(false, other.closed)
                assertFalse(other.isFinishing)
                if (!inFront) controller.pause().stop()

                RequestStop.set(true)
                shadowOf(android.os.Looper.getMainLooper()).idle()

                assertTrue(other.isFinishing)
                val next = other.openedNext()?.component?.className
                if (inFront) assertEquals(MainActivityHost::class.java.name, next) else assertNull(next)
            }
        }
    }
}
