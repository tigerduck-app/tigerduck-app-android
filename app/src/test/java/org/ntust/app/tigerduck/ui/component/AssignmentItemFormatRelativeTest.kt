package org.ntust.app.tigerduck.ui.component

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Date

/**
 * The time left a Home row reads, as iOS's `relativeTimeString(from:)` (tigerduck-app b23e32e4):
 * whole units rounded down, so a deadline never reads further off than it is.
 */
class AssignmentItemFormatRelativeTest {
    private val now = Date(1_794_000_000_000L)

    private fun left(ms: Long) = resolveRelativeTime(Date(now.time + ms), now)

    @Test
    fun `2 hours 59 minutes left reads 2 hours, not 3`() {
        assertEquals(RelativeTime(2, RelativeTimeUnit.HOURS), left((2 * 60 + 59) * 60_000L))
    }

    @Test
    fun `just under an hour reads 59 minutes`() {
        assertEquals(RelativeTime(59, RelativeTimeUnit.MINUTES), left(3_599_000L))
    }

    @Test
    fun `up to three whole days reads hours`() {
        assertEquals(RelativeTime(72, RelativeTimeUnit.HOURS), left(72 * 3_600_000L))
    }

    @Test
    fun `past three days reads whole days, rounded down`() {
        assertEquals(RelativeTime(3, RelativeTimeUnit.DAYS), left((3 * 24 + 23) * 3_600_000L))
        assertEquals(RelativeTime(4, RelativeTimeUnit.DAYS), left(4 * 86_400_000L))
    }

    @Test
    fun `a whole minute reads a minute`() {
        assertEquals(RelativeTime(1, RelativeTimeUnit.MINUTES), left(60_000L))
    }

    @Test
    fun `under a minute reads seconds, at least one`() {
        assertEquals(RelativeTime(59, RelativeTimeUnit.SECONDS), left(59_900L))
        assertEquals(RelativeTime(1, RelativeTimeUnit.SECONDS), left(500L))
    }
}
