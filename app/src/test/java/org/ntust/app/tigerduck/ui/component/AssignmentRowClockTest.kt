package org.ntust.app.tigerduck.ui.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.model.Assignment
import java.util.Date

/**
 * When a Home row next reads differently by the clock alone (Greptile on #940): each second while
 * it counts seconds, else only when its time left steps down a unit, its date comes, or its cutoff
 * passes, so it never wakes each second otherwise.
 */
class AssignmentRowClockTest {

    private val now = 1_794_000_000_000L

    private fun assignment(dueIn: Long?, cutoffIn: Long? = null, submitted: Boolean = false) = Assignment(
        assignmentId = "1",
        courseNo = "CS1001",
        courseName = "Calculus",
        title = "Homework 1",
        dueDate = dueIn?.let { Date(now + it) },
        cutoffDate = cutoffIn?.let { Date(now + it) },
        isCompleted = submitted,
        submittedAt = if (submitted) Date(now - 60_000L) else null,
    )

    private fun until(assignment: Assignment) = untilRowChanges(assignment, now)

    @Test
    fun `while it counts seconds it changes within each second`() {
        assertEquals(301L, until(assignment(dueIn = 45_300L)))
        for (left in 1L..59_999L step 997L) {
            val wait = until(assignment(dueIn = left))!!
            assertTrue("$left left waits $wait", wait in 1L..1_000L)
        }
    }

    @Test
    fun `its last second runs out as its date comes`() {
        assertEquals(501L, until(assignment(dueIn = 500L)))
    }

    /**
     * Read at its very due time, as a minute tick reads a row due on the minute, the row reads the
     * date alone but is not past due yet: it changes a millisecond on, when it is, and Home's list
     * moves it among the past ones at that moment too ([untilDatePasses]).
     */
    @Test
    fun `read at its very due time it changes as the date passes`() {
        assertEquals(1L, until(assignment(dueIn = 0L)))
        assertEquals(1L, untilDatePasses(assignment(dueIn = 0L), now))
        assertEquals(501L, untilDatePasses(assignment(dueIn = 500L), now))
        assertEquals(null, untilDatePasses(assignment(dueIn = -1L), now))
        assertEquals(null, untilDatePasses(assignment(dueIn = null), now))
    }

    @Test
    fun `in minutes it changes as the minute left runs out, not each second`() {
        assertEquals(30_001L, until(assignment(dueIn = 2 * 60_000L + 30_000L)))
        assertEquals("a minute left drops to seconds as it runs out", 1L, until(assignment(dueIn = 60_000L)))
    }

    @Test
    fun `in hours and days it changes as the hour or the day left runs out`() {
        assertEquals(10 * 60_000L + 1, until(assignment(dueIn = 5 * 3_600_000L + 10 * 60_000L)))
        assertEquals(3 * 3_600_000L + 1, until(assignment(dueIn = 4 * 86_400_000L + 3 * 3_600_000L)))
    }

    @Test
    fun `an overdue row changes once its cutoff passes, and a closed or past one never by itself`() {
        assertEquals(90_001L, until(assignment(dueIn = -60_000L, cutoffIn = 90_000L)))
        assertEquals(null, until(assignment(dueIn = -60_000L, cutoffIn = -1_000L)))
        assertEquals(null, until(assignment(dueIn = -60_000L)))
    }

    @Test
    fun `a submitted or undated row never changes by itself`() {
        assertEquals(null, until(assignment(dueIn = -60_000L, cutoffIn = 90_000L, submitted = true)))
        assertEquals(null, until(assignment(dueIn = null)))
    }

    @Test
    fun `a cutoff at or before the due date adds no moment of its own`() {
        assertEquals(30_001L, until(assignment(dueIn = 2 * 60_000L + 30_000L, cutoffIn = 5_000L)))
    }
}
