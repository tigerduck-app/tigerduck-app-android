package org.ntust.app.tigerduck.data.moodle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.inbox.InboxContent
import org.ntust.app.tigerduck.inbox.InboxCourse
import org.ntust.app.tigerduck.inbox.InboxItem
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseGrades
import org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem

/** Which assignments Home marks as graded, as iOS's `AssignmentGradesTests`. */
class AssignmentGradesTest {
    private fun assignment(cmid: Int) = Assignment(
        assignmentId = "$cmid", courseNo = "CS1001", courseName = "", title = "HW", dueDate = null,
        moodleUrl = "https://moodle2.ntust.edu.tw/mod/assign/view.php?id=$cmid",
    )

    private fun item(cmid: Int, grade: String? = "95", hidden: Boolean = false, module: String = "assign", number: Int = 0) =
        MoodleGradeItem(cmid, "HW", "mod", module, cmid, grade, 100.0, hidden, "", number)

    private fun report(vararg items: MoodleGradeItem, at: Long = 10) =
        mapOf(5 to AssignmentGrades.Report(MoodleCourseGrades(items.toList()), at))

    private fun news(cmid: Int, at: Long) =
        InboxItem(InboxContent.Graded(1, cmid), "HW", InboxCourse(5, "CS1001", ""), atMs = at)

    @Test
    fun `an assignment is graded once the gradebook shows its grade`() {
        val grades = AssignmentGrades.from(report(item(31), item(32, grade = null), item(33, hidden = true)), emptyList())
        assertTrue(grades.isGraded(assignment(31)))
        assertEquals("95", grades.gradeOf(assignment(31))?.grade)
        for (cmid in 32..34) assertFalse("$cmid", grades.isGraded(assignment(cmid)))
        assertFalse(grades.isGraded(assignment(31).copy(moodleUrl = null)))
    }

    @Test
    fun `a quiz and an outcome are not the assignment's grade`() {
        val grades = AssignmentGrades.from(report(item(31, module = "quiz"), item(32, number = 1000)), emptyList())
        assertFalse(grades.isGraded(assignment(31)))
        assertFalse(grades.isGraded(assignment(32)))
    }

    @Test
    fun `a notification counts until the course's grades are read after it`() {
        val older = AssignmentGrades.from(report(item(40), at = 10), listOf(news(31, at = 20)))
        assertTrue(older.isGraded(assignment(31)))
        assertNull("its score is not known yet", older.gradeOf(assignment(31)))

        assertFalse("taken back since", AssignmentGrades.from(report(item(40), at = 30), listOf(news(31, at = 20))).isGraded(assignment(31)))
        assertTrue("no course read", AssignmentGrades.from(emptyMap(), listOf(news(31, at = 20))).isGraded(assignment(31)))
        assertTrue("a course without a gradebook", AssignmentGrades.from(report(at = 30), listOf(news(31, at = 20))).isGraded(assignment(31)))
    }
}
