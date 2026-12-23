package org.ntust.app.tigerduck.ui.screen.home.snow

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bank's copy on the page after Home, when Home is left again before the copy of last time is gone. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeSnowBankFadeTest {

    @Test
    fun `Home left again during a fade shows the bank whole, whatever the fade before still plays`() = runTest(UnconfinedTestDispatcher()) {
        val clock = BroadcastFrameClock()
        fun frame(millis: Long) = clock.sendFrame(millis * 1_000_000)
        val fade = HomeSnowBankFade()

        fade.leave("home 1")
        val first = launch(clock) { fade.play() }
        frame(0)
        frame(500)
        assertTrue("half way: ${fade.opacity}", fade.opacity in 0.4f..0.6f)

        // The first is called off a frame late, as the composition hears of the second.
        fade.leave("home 2")
        frame(900)
        assertEquals(1f, fade.opacity, 0f)
        assertEquals("home 2", fade.leftPage)
        first.cancel()

        val second = launch(clock) { fade.play() }
        frame(1_000)
        frame(1_500)
        assertTrue("half way again: ${fade.opacity}", fade.opacity in 0.4f..0.6f)
        frame(2_100)
        second.join()
        assertFalse(fade.shows)
    }
}
