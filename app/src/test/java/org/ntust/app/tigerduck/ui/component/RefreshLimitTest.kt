package org.ntust.app.tigerduck.ui.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Five refreshes by hand in any 30 seconds (#1050), as iOS's PullLimitTests. */
class RefreshLimitTest {
    private var now = 0L
    private val limit = RefreshLimit { now }

    @Test
    fun `the sixth waits for the first to be thirty seconds old`() {
        repeat(5) {
            now = it * 1_000L
            assertTrue(limit.start())
        }
        assertNull(limit.heldUntilMs.value)

        now = 10_000
        assertFalse(limit.start())
        assertEquals(30_000L, limit.heldUntilMs.value)
        assertEquals(2f / 3f, limit.heldFraction(30_000), 0.001f)

        // A refused one does not count, so it does not lengthen the wait.
        now = 30_000
        assertTrue(limit.start())
        assertNull(limit.heldUntilMs.value)
        assertFalse("the second is 29 seconds old", limit.start())
        assertEquals(31_000L, limit.heldUntilMs.value)
    }

    @Test
    fun `a wait that is over ends that wait alone`() {
        repeat(5) { limit.start() }
        assertTrue(limit.refuses())
        limit.holdEnded(29_000)
        assertEquals(30_000L, limit.heldUntilMs.value)
        limit.holdEnded(30_000)
        assertNull(limit.heldUntilMs.value)
    }
}
