// Pins when the Live Update's boundary alarm fires: every boundary keeps the
// 30s floor that stops a near-instant one from waking the phone in a loop. The
// minute changes of a countdown spelled out as text, and the timeout past its
// end, are live-updates-compat's.

package org.ntust.app.tigerduck.liveactivity

import org.junit.Assert.assertEquals
import org.junit.Test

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
    fun `no boundary ahead at all still gets another look`() {
        assertEquals(now + 30 * 60_000L, boundaryTriggerAt(now, emptyList()))
        assertEquals(now + 30 * 60_000L, boundaryTriggerAt(now, listOf(now - sec(5))))
    }
}
