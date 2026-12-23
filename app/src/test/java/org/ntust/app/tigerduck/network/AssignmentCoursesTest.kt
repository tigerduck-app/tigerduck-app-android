package org.ntust.app.tigerduck.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.model.MoodleEnrolledCourse
import org.ntust.app.tigerduck.shared.Course

/**
 * Which Moodle courses an assignments fetch asks about: never one dropped or withdrawn from (二次退選),
 * which Moodle keeps the student in, however the fetch names its courses (Greptile on PR #972).
 */
class AssignmentCoursesTest {

    private fun moodle(id: Int, no: String, term: String = TERM) =
        MoodleEnrolledCourse(id = id, fullname = "$term $no Course", shortname = null, idnumber = "$term$no", startdate = null, enddate = null)

    private val enrolled = listOf(moodle(1, A), moodle(2, B), moodle(3, C, term = "1142"))

    private fun of(roster: Set<String>?, cached: List<Course> = emptyList(), dropped: Set<String> = emptySet(), from: List<MoodleEnrolledCourse> = enrolled) =
        AssignmentCourses.of(from, TERM, roster, cached, dropped)

    private fun course(no: String, manual: Boolean = false) = Course(courseNo = no, courseName = no, isManual = manual)

    private fun ids(courses: AssignmentCourses) = courses.asked.map { it.id }

    @Test
    fun `with nothing named every course of the term is asked, but a dropped one`() {
        for (roster in listOf(null, emptySet<String>())) {
            assertEquals(listOf(1, 2), ids(of(roster)))
            assertEquals(listOf(1), ids(of(roster, dropped = setOf(B))))
        }
    }

    @Test
    fun `with the term's only course withdrawn from none is asked, and that is why`() {
        val gone = of(emptySet(), dropped = setOf(B), from = listOf(moodle(2, B)))
        assertEquals(emptyList<Int>(), ids(gone))
        assertTrue(gone.onlyDropped)
        // Moodle has no course of the term yet: it says nothing of the assignments held.
        assertFalse(of(emptySet(), dropped = setOf(B), from = listOf(moodle(3, C, term = "1142"))).onlyDropped)
        assertFalse(of(emptySet(), dropped = setOf(B), from = emptyList()).onlyDropped)
    }

    @Test
    fun `a dropped course the list names, or one added back by hand, is asked`() {
        assertEquals(listOf(1, 2), ids(of(setOf(A, B), dropped = setOf(B))))
        assertEquals(listOf(1, 2), ids(of(null, cached = listOf(course(A), course(B, manual = true)), dropped = setOf(B))))
        // Its copy merged down, until the sync takes it.
        val copy = course(B, manual = true).copy(moodleIdNumber = "$TERM$B")
        assertEquals(listOf(1), ids(of(null, cached = listOf(course(A), copy), dropped = setOf(B))))
    }

    private companion object {
        const val TERM = "1151"
        const val A = "CS1010001"
        const val B = "CS1010002"
        const val C = "CS1010003"
    }
}
