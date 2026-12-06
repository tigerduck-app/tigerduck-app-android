// Pins when the Live Update's two alarms fire.
//
// A static countdown's minute change has to land on time — the island shows
// nothing newer until it does — while every other boundary keeps the 30s
// floor that stops a near-instant one from waking the phone in a loop.

package org.ntust.app.tigerduck.liveactivity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class BoundaryTriggerTest {

    private val now = 1_000_000_000L
    private fun sec(s: Long) = s * 1_000L

    @Test
    fun `a boundary seconds away is held to the floor`() {
        assertEquals(now + sec(30), boundaryTriggerAt(now, listOf(now + sec(5))))
    }

    @Test
    fun `a boundary past the floor lands just after it`() {
        assertEquals(now + sec(41), boundaryTriggerAt(now, listOf(now + sec(40), now + sec(120))))
    }

    @Test
    fun `the minute change skips the floor`() {
        // A progress tick posted with 4m05s left: the island reads "5m" and
        // must read "4m" five seconds from now, not thirty.
        assertEquals(now + sec(6), minuteChangeTriggerAt(now + sec(4 * 60 + 5), now))
    }

    @Test
    fun `a post on the minute waits for the next one`() {
        assertEquals(now + sec(61), minuteChangeTriggerAt(now + sec(4 * 60), now))
    }

    @Test
    fun `nothing ahead still gets the watchdog refresh`() {
        assertEquals(now + 30 * 60_000L, boundaryTriggerAt(now, emptyList()))
        assertEquals(now + 30 * 60_000L, boundaryTriggerAt(now, listOf(now - sec(5))))
    }

    @Test
    fun `live update timeout adds grace past the countdown end`() {
        assertEquals(sec(40) + LIVE_UPDATE_TIMEOUT_GRACE_MS, liveUpdateTimeoutMs(now + sec(40), now, frozen = false))
    }

    @Test
    fun `live update timeout stays past the 30s boundary floor when posted seconds before a transition`() {
        assertEquals(
            BOUNDARY_FLOOR_MS + LIVE_UPDATE_TIMEOUT_GRACE_MS,
            liveUpdateTimeoutMs(now + sec(5), now, frozen = false),
        )
    }

    @Test
    fun `a live update expires 10s to 40s past its end, and always after the refresh that replaces it`() {
        // Posted with this much of the countdown left.
        for (left in listOf(1L, sec(5), sec(29), sec(30), sec(31), sec(59), sec(60 * 60))) {
            val target = now + left
            val expiresAt = now + requireNotNull(liveUpdateTimeoutMs(target, now, frozen = false))
            val overrun = expiresAt - target
            assertTrue("$left left: expires $overrun past the end", overrun in sec(10)..sec(40))
            // Sooner, and the island would go blank until that refresh put the next scenario up.
            val replacedAt = boundaryTriggerAt(now, listOf(target))
            assertTrue("$left left: expires ${replacedAt - expiresAt} before its refresh", expiresAt > replacedAt)
        }
        // Five seconds before the class starts, the countdown is left up 35s past it.
        assertEquals(sec(35), liveUpdateTimeoutMs(now + sec(5), now, frozen = false)!! - sec(5))
        // A minute or more ahead, just the 10s.
        assertEquals(sec(10), liveUpdateTimeoutMs(now + sec(60), now, frozen = false)!! - sec(60))
    }

    @Test
    fun `a change is long past only once what it shows began over a minute ago`() {
        val began = Date(now)
        val shown = LiveActivitySnapshot(
            scenario = LiveActivityScenario.IN_CLASS, title = "Compilers", subtitle = "", locationText = null,
            instructor = null, countdownTarget = null, progress = null, accentHex = 0, sourceId = "class",
            lastBoundary = began,
        )
        assertFalse("just crossed", changedLongAgo(shown, Date(now + sec(5))))
        assertFalse("a minute in", changedLongAgo(shown, Date(now + MISSED_CHANGE_MS)))
        assertTrue("began while the phone slept", changedLongAgo(shown, Date(now + MISSED_CHANGE_MS + 1)))
        // Not known: it sounds rather than going by unheard.
        assertFalse("no boundary known", changedLongAgo(shown.copy(lastBoundary = null), Date(now + sec(60 * 60))))
        assertFalse("nothing shown", changedLongAgo(null, Date(now + sec(60 * 60))))
    }

    @Test
    fun `live update timeout is omitted when the clock is frozen or the target has passed`() {
        assertNull(liveUpdateTimeoutMs(now + sec(40), now, frozen = true))
        assertNull(liveUpdateTimeoutMs(now, now, frozen = false))
        assertNull(liveUpdateTimeoutMs(now - sec(1), now, frozen = false))
    }
}
