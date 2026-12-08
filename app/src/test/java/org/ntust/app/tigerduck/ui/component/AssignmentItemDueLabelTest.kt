package org.ntust.app.tigerduck.ui.component

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

/** Which due time Home's row reads: iOS `SDAssignment.dueLabel` (`absolute || dueDate < now`). */
class AssignmentItemDueLabelTest {
    private val now = Date(1_794_000_000_000L)

    private fun due(offsetMs: Long) = Date(now.time + offsetMs)

    @Test
    fun `any past due time reads as the date and time, whatever the row's status`() {
        assertTrue(usesAbsoluteDueTime(showAbsoluteTime = false, due = due(-1_000L), now = now))
        assertTrue(usesAbsoluteDueTime(showAbsoluteTime = false, due = due(-5 * 3_600_000L), now = now))
    }

    @Test
    fun `a due time still to come counts down, at the due time itself too`() {
        assertFalse(usesAbsoluteDueTime(showAbsoluteTime = false, due = due(60_000L), now = now))
        assertFalse(usesAbsoluteDueTime(showAbsoluteTime = false, due = due(0L), now = now))
    }

    @Test
    fun `asked for the date and time, every row reads it`() {
        assertTrue(usesAbsoluteDueTime(showAbsoluteTime = true, due = due(60_000L), now = now))
    }
}
