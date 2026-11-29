package org.ntust.app.tigerduck.ui.component

import android.app.Application
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The one flash every screen uses, and the requests that send it to a row by its label. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
class FlashHighlightTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var now = 0L

    @After
    fun tearDown() {
        FlashRequests.clock = android.os.SystemClock::uptimeMillis
        FlashRequests.clear()
    }

    private fun flashing(label: String) =
        composeRule.onAllNodes(hasText(label) and SemanticsMatcher.keyIsDefined(Flashing)).fetchSemanticsNodes().isNotEmpty()

    /** [millis] on the test's clock, a tenth of a second at a time, the main thread let run between. */
    private fun frames(millis: Long) {
        repeat((millis / 100).toInt()) {
            composeRule.mainClock.advanceTimeBy(100)
            composeRule.waitForIdle()
        }
    }

    @Test
    fun `two pulses in a second, lit at a quarter and three quarters, dark between and at the ends`() {
        assertEquals(1_000, FlashHighlight.MILLIS)
        for (dark in listOf(-0.1f, 0f, 0.5f, 1f, 1.2f)) assertEquals("$dark", 0f, FlashHighlight.pulse(dark), 1e-4f)
        for (lit in listOf(0.25f, 0.75f)) assertEquals("$lit", 1f, FlashHighlight.pulse(lit), 1e-4f)
        assertTrue(FlashHighlight.pulse(0.1f) in 0.1f..0.9f && FlashHighlight.pulse(0.6f) in 0.1f..0.9f)
        assertTrue(FlashHighlight.PEAK_ALPHA in 0.1f..0.3f)
    }

    @Test
    fun `a trigger flashes for a second, then says it is done`() {
        var trigger by mutableStateOf<Any?>(null)
        var done = 0
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { Text("row", Modifier.flashHighlight(trigger) { done++ }) }
        frames(100)
        assertTrue(!flashing("row"))

        trigger = Any()
        // A frame to compose the trigger, one to start: lit from then for the second.
        frames(200)
        assertTrue(flashing("row"))
        frames(700)
        assertTrue(flashing("row"))
        assertEquals(0, done)
        frames(300)
        assertTrue(!flashing("row"))
        assertEquals(1, done)
    }

    @Test
    fun `with the system's animations off, nothing flashes and it is done at once`() {
        Settings.Global.putFloat(composeRule.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        var trigger by mutableStateOf<Any?>(null)
        var done = 0
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { Text("row", Modifier.flashHighlight(trigger) { done++ }) }
        trigger = Any()
        repeat(12) {
            frames(100)
            assertTrue(!flashing("row"))
        }
        assertEquals(1, done)
    }

    @Test
    fun `a request flashes the first row that shows its label, and only once`() {
        FlashRequests.clock = { now }
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Column {
                Text("A", Modifier.flashOnRequest("A"))
                Text("B", Modifier.flashOnRequest("B"))
                Text("B again", Modifier.flashOnRequest("B"))
            }
        }
        FlashRequests.request("B")
        frames(300)
        assertTrue(flashing("B") && !flashing("A") && !flashing("B again"))
        frames(1_100)
        assertTrue(!flashing("B"))
        // Taken: it does not come back.
        frames(500)
        assertTrue(!flashing("B") && !flashing("B again"))
    }

    @Test
    fun `a request no row showed in time lapses`() {
        FlashRequests.clock = { now }
        var shown by mutableStateOf(false)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { if (shown) Text("late", Modifier.flashOnRequest("late")) }
        FlashRequests.request("late")
        now += FlashRequests.WINDOW_MILLIS + 1
        shown = true
        frames(200)
        assertTrue(!flashing("late"))
    }

    @Test
    fun `the row asked for is brought into view before it flashes`() {
        FlashRequests.clock = { now }
        composeRule.setContent {
            val list = rememberLazyListState()
            LazyColumn(state = list) {
                item {
                    Column {
                        repeat(20) { Box(Modifier.height(100.dp)) { Text("filler $it") } }
                        Text("far down", Modifier.flashOnRequest("far down"))
                    }
                }
            }
        }
        FlashRequests.request("far down")
        composeRule.waitForIdle()
        composeRule.onNode(hasText("far down")).assertIsDisplayed()
    }
}
