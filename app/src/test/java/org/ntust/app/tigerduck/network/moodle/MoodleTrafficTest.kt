package org.ntust.app.tigerduck.network.moodle

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MoodleTrafficTest {
    @Test
    fun `it is idle once nothing has run for the whole time`() = runTest {
        val traffic = MoodleTraffic { currentTime }
        traffic.awaitIdle(10_000)
        assertEquals("nothing has run yet", 0, currentTime)

        launch { traffic.track { delay(3_000) } }
        launch {
            delay(8_000)
            traffic.track { delay(1_000) }
        }
        runCurrent()
        traffic.awaitIdle(10_000)
        assertEquals(19_000, currentTime)
    }

    @Test
    fun `what nobody waits for is not sent while anything else runs, and holds up nothing`() = runTest {
        val traffic = MoodleTraffic { currentTime }
        val page = launch { traffic.track { delay(3_000) } }
        runCurrent()
        assertTrue(runCatching { traffic.trackBehind { error("sent") } }.exceptionOrNull() is MoodleNotNow)
        page.join()

        assertEquals("one of its own may follow", 2, traffic.trackBehind { 1 + traffic.trackBehind { 1 } })
        assertEquals(3, traffic.trackBehind { traffic.track { 3 } })
    }
}
