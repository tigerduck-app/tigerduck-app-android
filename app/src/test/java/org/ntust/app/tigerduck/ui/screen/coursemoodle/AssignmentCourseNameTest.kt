package org.ntust.app.tigerduck.ui.screen.coursemoodle

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.moodle.MoodleAssignmentEntry
import org.ntust.app.tigerduck.network.model.moodle.MoodleAssignmentRecord
import org.ntust.app.tigerduck.shared.Course
import java.util.Date

/**
 * The assignment page is headed by the class table's name for the course, as Home's row names it,
 * without the course's number (tigerduck-app 532781f7).
 */
class AssignmentCourseNameTest {
    private fun record(assignId: Int, courseId: Int = 20119) = MoodleAssignmentRecord(
        assignId = assignId, cmid = 9100 + assignId, courseId = courseId, name = "HW $assignId", dueDate = 0L,
        cutoffDate = 0, allowSubmissionsFrom = 0, intro = "", introAttachments = emptyList(),
        noSubmissions = false, teamSubmission = false,
    )

    private fun row(assignId: Int, semester: String? = "1151") = Assignment(
        assignmentId = assignId.toString(), courseNo = "CS3005301", courseName = "資料結構", title = "HW $assignId",
        dueDate = Date(0L), semester = semester,
    )

    private val renamed = Course(courseNo = "CS3005301", courseName = "資料結構", customCourseName = "DS")

    @Test
    fun `the class table's name for the course heads the page`() {
        val entry = MoodleAssignmentEntry(record(701), row(701))

        assertEquals("DS", AssignmentCourseName.of(entry, emptyList(), emptyList(), listOf(renamed)))
    }

    @Test
    fun `a course the class table does not have keeps the name the assignment came with`() {
        val entry = MoodleAssignmentEntry(record(701), row(701))

        assertEquals("資料結構", AssignmentCourseName.of(entry, emptyList(), emptyList(), emptyList()))
    }

    @Test
    fun `an assignment Home leaves out is named as another of its course's rows`() {
        val entry = MoodleAssignmentEntry(record(702), listed = null)
        val records = listOf(record(701), record(702))

        assertEquals("DS", AssignmentCourseName.of(entry, records, listOf(row(701)), listOf(renamed)))
        assertEquals("1151", AssignmentCourseName.term(entry, records, listOf(row(701))))
    }

    @Test
    fun `no row of the course names nothing`() {
        val entry = MoodleAssignmentEntry(record(702), listed = null)

        assertEquals("", AssignmentCourseName.of(entry, listOf(record(702)), emptyList(), listOf(renamed)))
    }

    @Test
    fun `the heading opens the class table's course, else the school's, else its number and name alone`() = runTest {
        val listed = Course(courseNo = "CS3005301", courseName = "Listed")

        assertEquals(renamed, AssignmentCourseName.course(row(701), "1151", listOf(renamed)) { error("looked up $it") })
        assertEquals(listed, AssignmentCourseName.course(row(701), "1151", emptyList()) { listed })
        val named = AssignmentCourseName.course(row(701), "1151", emptyList()) { null }
        assertEquals(listOf("CS3005301", "資料結構", "1151CS3005301"), listOf(named.courseNo, named.courseName, named.moodleIdNumber))
    }
}
