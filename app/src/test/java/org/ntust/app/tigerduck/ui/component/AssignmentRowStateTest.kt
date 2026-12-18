package org.ntust.app.tigerduck.ui.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import java.util.Date

/**
 * Where a Home row stands, what its time reads and in which color (tigerduck-app-android#930):
 * Moodle's word on a hand-in first, then what the user set by hand, then Moodle's dates.
 */
class AssignmentRowStateTest {

    private val now = Date(1_794_000_000_000L)
    private fun at(offsetHours: Long) = Date(now.time + offsetHours * 3_600_000L)

    private fun assignment(
        due: Date? = at(48),
        submitted: Boolean = false,
        submittedAt: Date? = null,
        cutoff: Date? = null,
        takesNoSubmission: Boolean = false,
    ) = Assignment(
        assignmentId = "1",
        courseNo = "CS1001",
        courseName = "Calculus",
        title = "Homework 1",
        dueDate = due,
        isCompleted = submitted,
        submittedAt = submittedAt,
        cutoffDate = cutoff,
        takesNoSubmission = takesNoSubmission,
    )

    private fun state(
        assignment: Assignment,
        ignored: Boolean = false,
        marked: Boolean = false,
        courseIgnored: Boolean = false,
    ) = AssignmentRowState.of(assignment, isIgnored = ignored, isMarkedDone = marked, isCourseIgnored = courseIgnored, now = now)

    @Test
    fun `an unsubmitted assignment reads by its dates`() {
        assertEquals(AssignmentRowState.OPEN, state(assignment(due = at(5))))
        assertEquals(AssignmentRowState.OVERDUE, state(assignment(due = at(-5))))
        assertEquals(AssignmentRowState.CLOSED, state(assignment(due = at(-5), cutoff = at(-1))))
        assertEquals(AssignmentRowState.OPEN, state(assignment(due = null)))
    }

    @Test
    fun `a submitted assignment is submitted whatever the user set, its course's ignore included`() {
        val onTime = assignment(due = at(-5), submitted = true, submittedAt = at(-6))
        val late = assignment(due = at(-5), submitted = true, submittedAt = at(-4))

        for (marks in listOf(Triple(true, false, false), Triple(false, true, false), Triple(false, false, true))) {
            val (ignored, marked, course) = marks
            assertEquals(AssignmentRowState.SUBMITTED, state(onTime, ignored, marked, course))
            assertEquals(AssignmentRowState.SUBMITTED_LATE, state(late, ignored, marked, course))
        }
    }

    @Test
    fun `one graded that takes no submission counts as submitted`() {
        assertEquals(AssignmentRowState.SUBMITTED, state(assignment(due = at(-5), submitted = true, takesNoSubmission = true)))
    }

    @Test
    fun `the course's ignore outweighs the assignment's own marks, which outweigh the dates`() {
        assertEquals(AssignmentRowState.COURSE_IGNORED, state(assignment(), marked = true, courseIgnored = true))
        assertEquals(AssignmentRowState.COURSE_IGNORED, state(assignment(), ignored = true, courseIgnored = true))
        assertEquals(AssignmentRowState.IGNORED, state(assignment(due = at(-5), cutoff = at(-1)), ignored = true))
        assertEquals(AssignmentRowState.MARKED_DONE, state(assignment(due = at(-5)), marked = true))
    }

    @Test
    fun `each state's time has its color`() {
        assertEquals(DueTimeTone.PRIMARY, AssignmentRowState.OPEN.dueTimeTone)
        assertEquals(DueTimeTone.GREEN, AssignmentRowState.SUBMITTED.dueTimeTone)
        assertEquals(DueTimeTone.GREEN, AssignmentRowState.MARKED_DONE.dueTimeTone)
        assertEquals(DueTimeTone.ORANGE, AssignmentRowState.SUBMITTED_LATE.dueTimeTone)
        assertEquals(DueTimeTone.RED, AssignmentRowState.OVERDUE.dueTimeTone)
        assertEquals(DueTimeTone.RED_BOLD, AssignmentRowState.CLOSED.dueTimeTone)
        assertEquals(DueTimeTone.GRAY, AssignmentRowState.IGNORED.dueTimeTone)
        assertEquals(DueTimeTone.GRAY, AssignmentRowState.COURSE_IGNORED.dueTimeTone)
    }

    @Test
    fun `a submitted assignment marked done reads green, not red (Sam's bug)`() {
        val submittedPastDue = assignment(due = at(-5), submitted = true, submittedAt = at(-6))
        assertEquals(DueTimeTone.GREEN, state(submittedPastDue, marked = true).dueTimeTone)
    }

    @Test
    fun `only what the user set is marked by hand, and only an ignore grays the title`() {
        val byHand = AssignmentRowState.entries.filter { it.isSetByHand }
        assertEquals(
            listOf(AssignmentRowState.MARKED_DONE, AssignmentRowState.IGNORED, AssignmentRowState.COURSE_IGNORED),
            byHand,
        )
        assertEquals(
            listOf(AssignmentRowState.IGNORED, AssignmentRowState.COURSE_IGNORED),
            AssignmentRowState.entries.filter { it.isIgnored },
        )
        assertTrue(AssignmentRowState.SUBMITTED.isSubmitted)
        assertTrue(AssignmentRowState.SUBMITTED_LATE.isSubmitted)
        assertFalse(AssignmentRowState.MARKED_DONE.isSubmitted)
    }

    @Test
    fun `a time still to come reads how long until it over when it is`() {
        val label = DueLabel.of(assignment(due = at(96)), AssignmentRowState.OPEN, now)
        assertEquals(DueLabel.Upcoming(RelativeTime(4, RelativeTimeUnit.DAYS, isPast = false), at(96)), label)
    }

    @Test
    fun `a due time itself still counts down`() {
        assertTrue(DueLabel.of(assignment(due = now), AssignmentRowState.OPEN, now) is DueLabel.Upcoming)
    }

    @Test
    fun `a past time reads only when it was, whatever the state`() {
        for (state in AssignmentRowState.entries) {
            assertEquals(DueLabel.At(at(-1)), DueLabel.of(assignment(due = at(-1), submitted = state.isSubmitted), state, now))
        }
    }

    @Test
    fun `the student's own date counts, an extension included`() {
        val extended = assignment(due = at(-5)).copy(extensionDueDate = at(30))
        assertEquals(
            DueLabel.Upcoming(RelativeTime(30, RelativeTimeUnit.HOURS, isPast = false), at(30)),
            DueLabel.of(extended, AssignmentRowState.OPEN, now),
        )
    }

    @Test
    fun `with no due date a submitted one reads its hand-in time, any other a dash`() {
        val handedIn = assignment(due = null, submitted = true, submittedAt = at(-3))
        assertEquals(DueLabel.At(at(-3)), DueLabel.of(handedIn, AssignmentRowState.SUBMITTED, now))
        assertEquals(DueLabel.None, DueLabel.of(handedIn.copy(submittedAt = null), AssignmentRowState.SUBMITTED, now))
        for (state in listOf(AssignmentRowState.OPEN, AssignmentRowState.MARKED_DONE, AssignmentRowState.IGNORED)) {
            assertEquals(DueLabel.None, DueLabel.of(assignment(due = null, submittedAt = at(-3)), state, now))
        }
    }

    @Test
    fun `a time set by hand ends in a star`() {
        assertEquals("12/21 23:59*", withHandMark("12/21 23:59", AssignmentRowState.IGNORED))
        assertEquals("—*", withHandMark(NO_DUE_DATE, AssignmentRowState.MARKED_DONE))
        assertEquals("—*", withHandMark(NO_DUE_DATE, AssignmentRowState.COURSE_IGNORED))
        assertEquals("12/21 23:59", withHandMark("12/21 23:59", AssignmentRowState.SUBMITTED))
        assertEquals("—", withHandMark(NO_DUE_DATE, AssignmentRowState.OPEN))
    }

    @Test
    fun `TalkBack hears each state's word in place of its color`() {
        assertEquals(null, AssignmentRowState.OPEN.spokenState)
        assertEquals(R.string.assignment_status_overdue, AssignmentRowState.OVERDUE.spokenState)
        assertEquals(R.string.assignment_status_overdue_rejected, AssignmentRowState.CLOSED.spokenState)
        assertEquals(R.string.assignment_status_submitted, AssignmentRowState.SUBMITTED.spokenState)
        assertEquals(R.string.assignment_status_submitted_late, AssignmentRowState.SUBMITTED_LATE.spokenState)
        assertEquals(R.string.sync_conflict_status_completed, AssignmentRowState.MARKED_DONE.spokenState)
        assertEquals(R.string.sync_conflict_status_ignored, AssignmentRowState.IGNORED.spokenState)
        assertEquals(R.string.sync_conflict_status_ignored, AssignmentRowState.COURSE_IGNORED.spokenState)
    }
}
