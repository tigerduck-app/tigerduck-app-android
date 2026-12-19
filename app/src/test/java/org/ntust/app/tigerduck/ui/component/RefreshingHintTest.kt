package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The line a pull shows while the page is already loading: the pull cannot start a second load, so
 * it says the first is still running instead.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
class RefreshingHintTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val density get() = composeRule.activity.resources.displayMetrics.density
    private var refreshes = 0

    private fun show(isRefreshing: Boolean) {
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                TigerPullToRefresh(
                    isRefreshing = isRefreshing,
                    onRefresh = { refreshes++ },
                    modifier = Modifier.fillMaxSize(),
                    refreshingMessage = HINT,
                ) {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(5) { Text("Row $it") }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * A finger comes down on the list and drags it [distanceDp] down, still held. Short of the
     * refresh threshold, 140dp, the pull sounds no haptic, which needs the app's Hilt graph.
     */
    private fun pullAndHold(distanceDp: Float = 300f) {
        composeRule.onRoot().performTouchInput {
            down(Offset(centerX, 40f * density))
            repeat(20) { moveBy(Offset(0f, distanceDp / 20 * density), delayMillis = 16) }
        }
        composeRule.waitForIdle()
    }

    private fun letGo() {
        composeRule.onRoot().performTouchInput { up() }
    }

    private fun hint() = composeRule.onNodeWithText(HINT)

    @Test
    fun `a pull while the page loads says it is still loading, and starts nothing`() {
        show(isRefreshing = true)

        pullAndHold()
        hint().assertExists()

        letGo()
        composeRule.waitForIdle()
        hint().assertDoesNotExist()
        assertEquals(0, refreshes)
    }

    @Test
    fun `a pull with nothing loading shows no hint`() {
        show(isRefreshing = false)

        pullAndHold(distanceDp = 100f)
        hint().assertDoesNotExist()

        letGo()
        composeRule.waitForIdle()
        hint().assertDoesNotExist()
    }

    private companion object {
        const val HINT = "Loading"
    }
}
