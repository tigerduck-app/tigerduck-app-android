package org.ntust.app.tigerduck.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.CourseRosterMerge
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

    /** A 合開 course's one Moodle site answers to both codes; with no list, as 1151 now, the roster is Moodle's own. */
    @Test
    fun `a co-listed course is asked, under the code kept, when only its other code was dropped`() {
        fun coListed(own: String, other: String) =
            MoodleEnrolledCourse(id = 4, fullname = "$TERM $own Course 合開 $other", shortname = null, idnumber = "$TERM$own", startdate = null, enddate = null)

        for (site in listOf(coListed(own = A, other = B), coListed(own = B, other = A))) {
            val sites = listOf(site, moodle(5, C))
            fun asked(dropped: Set<String>, cached: List<Course>): Map<Int, String> {
                val held = cached.mapTo(mutableSetOf()) { it.courseNo }
                val roster = CourseRosterMerge.assignmentCourseNos(null, sites, dropped, held).toSet()
                return of(roster, cached, dropped, sites).asked.associate { it.id to MoodleCourseIds.assignmentCourseNo(it, roster + held) }
            }
            assertEquals(mapOf(4 to A, 5 to C), asked(setOf(B), listOf(course(A), course(C))))
            // The code dropped is the one the student had, the other another department's; or a copy of it is still held.
            assertEquals(mapOf(5 to C), asked(setOf(B), listOf(course(C))))
            assertEquals(mapOf(5 to C), asked(setOf(B), listOf(course(B), course(C))))
            assertEquals(mapOf(5 to C), asked(setOf(A, B), listOf(course(A), course(C))))
        }
    }

    private companion object {
        const val TERM = "1151"
        const val A = "CS1010001"
        const val B = "CS1010002"
        const val C = "CS1010003"
    }
}
