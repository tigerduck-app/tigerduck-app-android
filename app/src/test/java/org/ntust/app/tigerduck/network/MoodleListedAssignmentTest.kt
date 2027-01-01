package org.ntust.app.tigerduck.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.model.MoodleAssignmentNode
import org.ntust.app.tigerduck.network.model.MoodleSubmissionFeedback
import org.ntust.app.tigerduck.network.model.MoodleSubmission
import org.ntust.app.tigerduck.network.model.MoodleSubmissionLastAttempt
import org.ntust.app.tigerduck.network.model.MoodleSubmissionStatusEnvelope
import java.util.Date

/**
 * Home's row for each assignment of a round: one Moodle gives no due date (`duedate` 0) is listed
 * with none, as iOS lists it (tigerduck-app#1029), and one taking no submission is listed too,
 * done once Moodle shows a grade for it (#891, tigerduck-app#1137).
 */
class MoodleListedAssignmentTest {

    private fun node(id: Int, due: Long, noSubmissions: Boolean = false, cutoff: Long? = null) = MoodleAssignmentNode(
        id = id,
        cmid = id * 10,
        name = "HW $id &amp; more",
        duedate = due,
        cutoffdate = cutoff,
        nosubmissions = if (noSubmissions) 1 else 0,
    )

    private fun listed(node: MoodleAssignmentNode, status: MoodleSubmissionStatusEnvelope? = null) =
        MoodleService.listedAssignment(
            node,
            courseNo = "CS1001301",
            courseName = "Calculus",
            semester = "1142",
            confirmed = emptyMap(),
            status = status,
            cachedExtensions = emptyMap(),
        )

    @Test
    fun `one with no due date is listed with none, one taking no submission is listed too`() {
        val undated = listed(node(701, due = 0))
        assertEquals("701", undated.assignmentId)
        assertEquals("HW 701 & more", undated.title)
        assertEquals("https://moodle2.ntust.edu.tw/mod/assign/view.php?id=7010", undated.moodleUrl)
        assertNull(undated.dueDate)

        assertEquals(Date(1_790_600_000_000L), listed(node(702, due = 1_790_600_000L)).dueDate)
        assertEquals("703", listed(node(703, due = 0, noSubmissions = true)).assignmentId)
    }

    /** iOS's `publishedAt`, which Home orders one without a due date by. */
    @Test
    fun `it is published when it opens, or else when its teacher last changed it`() {
        val changed = node(704, due = 0).copy(allowsubmissionsfromdate = 0, timemodified = 1_790_400_000L)
        assertEquals(Date(1_790_400_000_000L), listed(changed).publishedAt)
        assertEquals(Date(1_790_300_000_000L), listed(changed.copy(allowsubmissionsfromdate = 1_790_300_000L)).publishedAt)
        assertNull(listed(node(705, due = 0)).publishedAt)
    }

    private fun status(own: String, grade: String?, gradingStatus: String = "notgraded") = MoodleSubmissionStatusEnvelope(
        lastattempt = MoodleSubmissionLastAttempt(submission = MoodleSubmission(own, 1_790_500_000L), gradingstatus = gradingStatus),
        feedback = MoodleSubmissionFeedback(gradefordisplay = grade),
    )

    @Test
    fun `one taking no submission is done once Moodle shows a grade, with no time, so it is never late`() {
        val exam = node(704, due = 1_790_400_000L, noSubmissions = true)

        // A grade entered in the gradebook shows while the assignment's own status says not graded.
        val graded = listed(exam, status("new", "81.00&nbsp;/&nbsp;100.00"))
        assertTrue(graded.isCompleted)
        assertNull("no submission time, so never late", graded.submittedAt)

        assertFalse(listed(exam, status("new", "-", gradingStatus = "graded")).isCompleted)
        assertFalse(listed(exam, status("new", null)).isCompleted)
        assertFalse("no answer yet", listed(exam).isCompleted)
    }

    /**
     * Its row says it takes none, so it is never shown overdue or handed in, as its page shows it;
     * and as iOS lists it, with no cutoff, which closes nothing that takes no submission.
     */
    @Test
    fun `one taking no submission is listed as such, with no cutoff`() {
        val exam = listed(node(706, due = 1_790_400_000L, noSubmissions = true, cutoff = 1_790_500_000L))
        assertTrue(exam.takesNoSubmission)
        assertNull(exam.cutoffDate)

        val homework = listed(node(707, due = 1_790_400_000L, cutoff = 1_790_500_000L))
        assertFalse(homework.takesNoSubmission)
        assertEquals(Date(1_790_500_000_000L), homework.cutoffDate)
    }

    @Test
    fun `one taking a submission is done once handed in, a grade or not`() {
        val homework = node(705, due = 1_790_400_000L)

        assertFalse(listed(homework, status("new", "81.00 / 100.00", gradingStatus = "graded")).isCompleted)
        val handedIn = listed(homework, status("submitted", null))
        assertTrue(handedIn.isCompleted)
        assertEquals(Date(1_790_500_000_000L), handedIn.submittedAt)
    }

    @Test
    fun `one with no due date and an extension is due on the extension`() {
        val status = MoodleSubmissionStatusEnvelope(lastattempt = MoodleSubmissionLastAttempt(extensionduedate = 1_790_700_000L))

        val extended = listed(node(701, due = 0), status)

        assertNull(extended.dueDate)
        assertEquals(Date(1_790_700_000_000L), extended.studentDueDate)
    }
}
