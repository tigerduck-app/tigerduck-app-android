package org.ntust.app.tigerduck.data.model

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import java.util.Date

/**
 * An assignment that takes no submission (Moodle's `nosubmissions`, such as an exam's score or work
 * graded offline) can be neither handed in nor late, so its row says neither, as its page does
 * (`AssignmentPageStatus`): no "Overdue" once its due date has passed, and no "Submitted" once it
 * is graded, which is when it counts as done (#891).
 */
class NoSubmissionAssignmentTest {

    private val day = 24 * 60 * 60 * 1000L
    private val now = Date(1_800_000_000_000L)

    private fun assignment(
        noSubmission: Boolean,
        due: Date? = Date(now.time - day),
        cutoff: Date? = null,
        completed: Boolean = false,
        submittedAt: Date? = null,
    ) = Assignment(
        assignmentId = "1",
        courseNo = "CS1001301",
        courseName = "Course",
        title = "Midterm exam",
        dueDate = due,
        isCompleted = completed,
        cutoffDate = cutoff,
        submittedAt = submittedAt,
        takesNoSubmission = noSubmission,
    )

    @After
    fun tearDown() = AppClock.setOverride(null)

    @Test
    fun `past its due date and not graded yet, it is not overdue`() {
        AppClock.setOverride(ClockOverride(now.time, frozen = true, savedAtRealMillis = 0L))

        assertEquals(AssignmentStatus.PENDING, assignment(noSubmission = true).status(now))
        assertEquals(AssignmentStatus.PENDING, assignment(noSubmission = true, cutoff = Date(now.time - 1)).status(now))
        assertFalse(assignment(noSubmission = true).isOverdue)
    }

    @Test
    fun `graded, it is done without saying it was handed in`() {
        val graded = assignment(noSubmission = true, completed = true)

        assertTrue(graded.isCompleted)
        assertEquals(AssignmentStatus.PENDING, graded.status(now))
    }

    @Test
    fun `one taking a submission is overdue and handed in as before`() {
        AppClock.setOverride(ClockOverride(now.time, frozen = true, savedAtRealMillis = 0L))

        assertEquals(AssignmentStatus.OVERDUE_ACCEPTABLE, assignment(noSubmission = false).status(now))
        assertEquals(AssignmentStatus.OVERDUE_REJECTED, assignment(noSubmission = false, cutoff = Date(now.time - 1)).status(now))
        assertTrue(assignment(noSubmission = false).isOverdue)
        assertEquals(AssignmentStatus.SUBMITTED, assignment(noSubmission = false, completed = true, submittedAt = Date(now.time - 2 * day)).status(now))
    }
}
