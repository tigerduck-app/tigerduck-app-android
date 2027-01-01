package org.ntust.app.tigerduck.wear.ui

import android.graphics.Bitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.wear.compose.material3.MaterialTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.wear.R
import org.ntust.app.tigerduck.wear.data.LibraryQRController
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The library page's enlarged code without one to show, and when the page asks for codes. */
@RunWith(RobolectricTestRunner::class)
class LibraryQRViewsTest {

    @get:Rule
    val rule = createComposeRule()

    private val failed = RuntimeEnvironment.getApplication().getString(R.string.library_qr_generate_failed)

    @Test
    fun `the enlarged view shows a failed fetch, and a tap tries again`() {
        var retries = 0
        rule.setContent {
            MaterialTheme { FullscreenQR(null, null, "offline", 120.dp, onRetry = { retries++ }, onExit = {}) }
        }

        rule.onNodeWithText("offline").assertExists()
        rule.onNodeWithText(failed).performClick()

        rule.runOnIdle { assertEquals(1, retries) }
    }

    @Test
    fun `the enlarged view shows a code rather than an error`() {
        val code = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        rule.setContent { MaterialTheme { FullscreenQR(code, null, "offline", 120.dp, onRetry = {}, onExit = {}) } }

        rule.onAllNodesWithText(failed).assertCountEquals(0)
        val description = RuntimeEnvironment.getApplication().getString(R.string.library_qr_content_description)
        rule.onNode(hasContentDescription(description)).assertExists()
    }

    private class Page : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this)
    }

    @Test
    fun `codes are fetched only while the app is in use, and again on return`() {
        val page = Page().apply { lifecycle.currentState = Lifecycle.State.STARTED }
        var asked = 0
        var stopped = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = LibraryQRController(
            generate = {
                asked++
                try {
                    awaitCancellation()
                } finally {
                    stopped++
                }
            },
            scope = scope,
            accountChangedMessage = "",
        )
        val accounts = flowOf<String?>("B10000001")
        rule.setContent { RunWhileResumed(controller, 64, accounts, page) }
        fun move(to: Lifecycle.State) = rule.runOnIdle { page.lifecycle.currentState = to }
        fun counts() = rule.runOnIdle { asked to stopped }

        assertEquals(0 to 0, counts())
        move(Lifecycle.State.RESUMED)
        assertEquals(1 to 0, counts())
        move(Lifecycle.State.STARTED)
        assertEquals(1 to 1, counts())
        move(Lifecycle.State.RESUMED)
        assertEquals(2 to 1, counts())
        scope.cancel()
    }
}
