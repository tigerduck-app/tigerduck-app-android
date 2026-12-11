package org.ntust.app.tigerduck.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.model.MoodleAssignmentNode
import org.ntust.app.tigerduck.network.model.MoodleAssignmentsCourse
import org.ntust.app.tigerduck.network.model.MoodleSubmission
import org.ntust.app.tigerduck.network.model.MoodleSubmissionLastAttempt
import org.ntust.app.tigerduck.network.model.moodle.MoodleAssignmentGrade
import org.ntust.app.tigerduck.network.model.moodle.MoodleAssignmentSubmission
import org.ntust.app.tigerduck.util.testSignIn
import java.util.Date

/**
 * When an assignment counts as done: once handed in, or for one that takes no submission, once
 * Moodle shows a grade for it, with no time (#891, as iOS in tigerduck-app#1137).
 */
class MoodleAssignmentDoneTest {

    private fun decoded(json: String) = MoodleService.decodeSubmissionStatus(json)

    @Test
    fun `a grade entered in the gradebook counts, though the assignment's own grading status says not graded`() {
        val gradebook = """{"lastattempt":{"submission":{"status":"new"},"graded":false,"gradingstatus":"notgraded"},""" +
            """"feedback":{"gradefordisplay":"81.00&nbsp;/&nbsp;100.00","gradeddate":1790700000}}"""
        assertTrue(decoded(gradebook).hasGrade)
        assertFalse(decoded("""{"lastattempt":{"submission":{"status":"new"}},"feedback":{"gradefordisplay":"-"}}""").hasGrade)
        assertFalse(decoded("""{"lastattempt":{"submission":{"status":"new"}},"feedback":{"gradefordisplay":null}}""").hasGrade)
        assertFalse(decoded("""{"lastattempt":{"submission":{"status":"new"}},"feedback":{"gradefordisplay":""}}""").hasGrade)
        assertFalse(decoded("""{"lastattempt":{"submission":{"status":"new"}}}""").hasGrade)
        assertFalse(
            "graded by its status alone",
            decoded("""{"lastattempt":{"submission":{"status":"new"},"graded":true,"gradingstatus":"graded"}}""").hasGrade,
        )
    }

    private val attempt = MoodleSubmissionLastAttempt(submission = MoodleSubmission("submitted", 1_790_500_000L))

    @Test
    fun `one taking no submission is done once graded, and never has a time`() {
        assertEquals(true to null, MoodleAssignmentDone.state(1, emptyMap(), attempt, graded = true, takesNoSubmission = true))
        assertEquals(false to null, MoodleAssignmentDone.state(1, emptyMap(), attempt, graded = false, takesNoSubmission = true))
        assertEquals("a failed call", false to null, MoodleAssignmentDone.state(1, emptyMap(), null, graded = false, takesNoSubmission = true))
    }

    @Test
    fun `one taking a submission is done once handed in, whatever its grade`() {
        assertEquals(
            true to Date(1_790_500_000_000L),
            MoodleAssignmentDone.state(1, emptyMap(), attempt, graded = false, takesNoSubmission = false),
        )
        val unsubmitted = MoodleSubmissionLastAttempt(submission = MoodleSubmission("new", 1_790_500_000L))
        assertFalse(MoodleAssignmentDone.state(1, emptyMap(), unsubmitted, graded = true, takesNoSubmission = false).first)
    }

    @Test
    fun `a confirmed one keeps the time the cache recorded, as before`() {
        val at = Date(5_000)
        assertEquals(true to at, MoodleAssignmentDone.state(1, mapOf(1 to at), null, graded = false, takesNoSubmission = false))
        assertEquals(true to at, MoodleAssignmentDone.state(1, mapOf(1 to at), null, graded = false, takesNoSubmission = true))
    }

    private fun submission(status: String?, grade: String?) = MoodleAssignmentSubmission(
        status = status, modified = 1_790_500_000L, files = emptyList(), onlineText = null, id = 55,
        takesComments = false, groupId = null, groupName = null, comments = null,
        grade = MoodleAssignmentGrade(grade, gradedAt = null, feedback = "<p>Well done</p>"),
    )

    @Test
    fun `a page's submission says done as a round does`() {
        assertEquals(true to null, MoodleAssignmentDone.ofPage(submission("new", "81.00 / 100.00"), takesNoSubmission = true))
        assertEquals("feedback alone is no grade", false to null, MoodleAssignmentDone.ofPage(submission("new", null), takesNoSubmission = true))
        assertEquals(
            true to 1_790_500_000_000L,
            MoodleAssignmentDone.ofPage(submission("submitted", null), takesNoSubmission = false),
        )
        assertEquals(false to null, MoodleAssignmentDone.ofPage(submission("new", "81.00 / 100.00"), takesNoSubmission = false))
    }

    @Test
    fun `a round's answers take each assignment's done rule, and leave out one not asked`() {
        val courses = listOf(
            MoodleAssignmentsCourse(
                id = 5,
                assignments = listOf(
                    MoodleAssignmentNode(id = 701, cmid = 1, name = "HW"),
                    MoodleAssignmentNode(id = 702, cmid = 2, name = "Midterm scores", nosubmissions = 1),
                    MoodleAssignmentNode(id = 703, cmid = 3, name = "Final scores", nosubmissions = 1),
                ),
            ),
        )
        val graded = decoded(
            """{"lastattempt":{"submission":{"status":"new","timemodified":1790500000},"gradingstatus":"notgraded"},""" +
                """"feedback":{"gradefordisplay":"81.00 / 100.00"}}""",
        )
        val handedIn = decoded("""{"lastattempt":{"submission":{"status":"submitted","timemodified":1790500000}}}""")
        val signIn = testSignIn()

        val answers = MoodleAssignmentDone.roundAnswers(
            courses,
            statuses = mapOf(701 to handedIn, 702 to graded, 703 to graded),
            askedAtMs = mapOf(701 to 10L, 702 to 11L),
            signIn = signIn,
        )

        assertEquals(setOf("701", "702"), answers.keys)
        assertTrue(answers.getValue("701").submitted)
        assertEquals(1_790_500_000_000L, answers.getValue("701").submittedAtMs)
        assertTrue("graded, though Moodle says not graded", answers.getValue("702").submitted)
        assertNull(answers.getValue("702").submittedAtMs)
        assertEquals(11L, answers.getValue("702").askedAtMs)
    }
}
