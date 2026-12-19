package org.ntust.app.tigerduck.ui.screen.home

import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.data.CourseIgnores
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.AssignmentFilter

class HomeAssignmentFiltersTest {

    private val now = Date(1_700_000_000_000)
    private fun at(offsetHours: Long) = Date(now.time + offsetHours * 3_600_000)

    private fun assignment(id: String, due: Date?, completed: Boolean = false) =
        Assignment(
            assignmentId = id,
            courseNo = "C1",
            courseName = "Course",
            title = "Task $id",
            dueDate = due,
            isCompleted = completed,
        )

    private fun ids(list: List<Assignment>) = list.map { it.assignmentId }

    @Test
    fun `未完成 hides done, locally-marked, and ignored work, soonest first`() {
        val all = listOf(
            assignment("late", at(48)),
            assignment("soon", at(1)),
            assignment("done", at(2), completed = true),
            assignment("marked", at(3)),
            assignment("ignored", at(4)),
        )
        val visible = HomeAssignmentFilters.visible(
            all, ignoredIds = setOf("ignored"), markedCompletedIds = setOf("marked"),
            filter = AssignmentFilter.INCOMPLETE, now = now,
        )
        assertEquals(listOf("soon", "late"), ids(visible))
    }

    @Test
    fun `全部 puts upcoming work first and pushes overdue below it, newest first`() {
        // The ordering that makes the tab readable: what is coming up, soonest
        // first; then what is already past, most recently due at the top of
        // that block — so the boundary sits at "just went overdue" rather than
        // burying it under a term's history.
        val all = listOf(
            assignment("past-old", at(-72)),
            assignment("future-far", at(72)),
            assignment("past-recent", at(-1)),
            assignment("future-near", at(1)),
        )
        val visible = HomeAssignmentFilters.visible(
            all, emptySet(), emptySet(), AssignmentFilter.ALL, now,
        )
        assertEquals(listOf("future-near", "future-far", "past-recent", "past-old"), ids(visible))
    }

    @Test
    fun `全部 shows ignored work too, interleaved by time with the rest (#930)`() {
        val all = listOf(
            assignment("ignored-open", at(1)),
            assignment("submitted", at(4), completed = true),
            assignment("marked", at(3)),
            assignment("open", at(5)),
            assignment("ignored-past", at(-2)),
            assignment("past", at(-1)),
        )
        val visible = HomeAssignmentFilters.visible(
            all, ignoredIds = setOf("ignored-open", "ignored-past"),
            markedCompletedIds = setOf("marked"),
            filter = AssignmentFilter.ALL, now = now,
        )
        assertEquals(listOf("ignored-open", "marked", "submitted", "open", "past", "ignored-past"), ids(visible))
    }

    @Test
    fun `全部 shows an ignored course's work too`() {
        val all = listOf(inCourse("kept", "C1"), inCourse("course-open", "C2"), inCourse("course-done", "C2", completed = true))
        val visible = HomeAssignmentFilters.visible(
            all, ignoredWithCourses(all), emptySet(), AssignmentFilter.ALL, now,
        )
        assertEquals(setOf("kept", "course-open", "course-done"), ids(visible).toSet())
    }

    @Test
    fun `未完成 still leaves ignored work out, on its own or with its course`() {
        val all = listOf(inCourse("kept", "C1"), inCourse("course-open", "C2"), inCourse("own", "C1"))
        val visible = HomeAssignmentFilters.visible(
            all, ignoredWithCourses(all, setOf("own")), emptySet(), AssignmentFilter.INCOMPLETE, now,
        )
        assertEquals(listOf("kept"), ids(visible))
    }

    @Test
    fun `an assignment due exactly now counts as future, not overdue`() {
        val all = listOf(assignment("now", now), assignment("past", at(-1)))
        val visible = HomeAssignmentFilters.visible(
            all, emptySet(), emptySet(), AssignmentFilter.ALL, now,
        )
        assertEquals(listOf("now", "past"), ids(visible))
    }

    @Test
    fun `已忽略 shows only ignored items, but never one Moodle reports submitted`() {
        // A submitted assignment cannot be ignored (#930): its own ignore is cleared, and until
        // then it no longer counts, as an ignored course does not count for it either.
        val all = listOf(
            assignment("ignored-done", at(1), completed = true),
            assignment("ignored-open", at(2)),
            assignment("other", at(3)),
        )
        val visible = HomeAssignmentFilters.visible(
            all, ignoredIds = setOf("ignored-done", "ignored-open"),
            markedCompletedIds = emptySet(), filter = AssignmentFilter.IGNORED, now = now,
        )
        assertEquals(listOf("ignored-open"), ids(visible))
    }

    @Test
    fun `an ignored course's submitted work is not ignored`() {
        val all = listOf(inCourse("course-open", "C2"), inCourse("course-done", "C2", completed = true))
        val ignored = ignoredWithCourses(all)

        assertEquals(
            listOf("course-open"),
            ids(HomeAssignmentFilters.visible(all, ignored, emptySet(), AssignmentFilter.IGNORED, now)),
        )
        assertEquals(false, HomeAssignmentFilters.isIgnored(all[1], ignored))
        assertEquals(true, HomeAssignmentFilters.isIgnored(all[0], ignored))
    }

    @Test
    fun `已忽略 has nothing to show when the only ignored work is submitted`() {
        val all = listOf(assignment("a", at(1), completed = true), assignment("b", at(2)))
        assertEquals(false, HomeAssignmentFilters.hasIgnored(all, setOf("a")))
    }

    @Test
    fun `the course dot ignores work the user has ignored or marked done`() {
        val all = listOf(
            assignment("a", at(1)),
            assignment("b", at(2)),
            assignment("c", at(3), completed = true),
        )
        assertEquals(
            listOf("a"),
            ids(HomeAssignmentFilters.unfinishedFor(all, "C1", setOf("b"), emptySet())),
        )
        assertEquals(
            emptyList<String>(),
            ids(HomeAssignmentFilters.unfinishedFor(all, "C1", setOf("b"), setOf("a"))),
        )
    }

    @Test
    fun `已忽略 has something to show only while an ignored id is on the list`() {
        val all = listOf(assignment("a", at(1)), assignment("b", at(2)))
        assertEquals(true, HomeAssignmentFilters.hasIgnored(all, setOf("b")))
        assertEquals(false, HomeAssignmentFilters.hasIgnored(all, emptySet()))
        // An ignored assignment that has since left the list: the tab would
        // stand over an empty list.
        assertEquals(false, HomeAssignmentFilters.hasIgnored(all, setOf("gone")))
    }

    // An ignored course reaches these filters as the ignored ids of its
    // assignments, which is how HomeViewModel hands them over.
    private val term = "1141"
    private val ignoredCourse = setOf(CourseIgnores.key(term, "C2"))

    private fun inCourse(id: String, courseNo: String, completed: Boolean = false) =
        assignment(id, at(1), completed).copy(courseNo = courseNo)

    private fun ignoredWithCourses(all: List<Assignment>, ignoredIds: Set<String> = emptySet()) =
        ignoredIds + CourseIgnores.assignmentIds(all, ignoredCourse, term)

    @Test
    fun `an ignored course's work leaves the incomplete tab for the ignored one`() {
        val all = listOf(inCourse("kept", "C1"), inCourse("new", "C2"), inCourse("marked", "C2"))
        val ignored = ignoredWithCourses(all)

        val incomplete = HomeAssignmentFilters.visible(
            all, ignored, markedCompletedIds = setOf("marked"),
            filter = AssignmentFilter.INCOMPLETE, now = now,
        )
        val ignoredTab = HomeAssignmentFilters.visible(
            all, ignored, markedCompletedIds = setOf("marked"),
            filter = AssignmentFilter.IGNORED, now = now,
        )

        assertEquals(listOf("kept"), ids(incomplete))
        assertEquals(setOf("new", "marked"), ids(ignoredTab).toSet())
        assertEquals(true, HomeAssignmentFilters.hasIgnored(all, ignored))
    }

    @Test
    fun `an ignored course's tile dot stays off`() {
        val all = listOf(inCourse("open", "C2"))

        assertEquals(
            false,
            HomeAssignmentFilters.anyUnfinishedFor(all, "C2", ignoredWithCourses(all), emptySet()),
        )
        assertEquals(
            emptyList<String>(),
            ids(HomeAssignmentFilters.unfinishedFor(all, "C2", ignoredWithCourses(all), emptySet())),
        )
    }

    @Test
    fun `an extended assignment is ordered and counted upcoming by the student's own date`() {
        val all = listOf(
            assignment("extended", at(-2)).copy(extensionDueDate = at(10)),
            assignment("soon", at(5)),
            assignment("past", at(-1)),
        )
        val incomplete = HomeAssignmentFilters.visible(all, emptySet(), emptySet(), AssignmentFilter.INCOMPLETE, now)
        assertEquals(listOf("past", "soon", "extended"), ids(incomplete))
        val everything = HomeAssignmentFilters.visible(all, emptySet(), emptySet(), AssignmentFilter.ALL, now)
        assertEquals(listOf("soon", "extended", "past"), ids(everything))
    }

    @Test
    fun `undated work still to do comes first in each tab, by title`() {
        val all = listOf(
            assignment("undated-b", null),
            assignment("past", at(-1)),
            assignment("undated-a", null),
            assignment("soon", at(1)),
        )

        fun visible(filter: AssignmentFilter) = ids(HomeAssignmentFilters.visible(all, emptySet(), emptySet(), filter, now))

        assertEquals(listOf("undated-a", "undated-b", "past", "soon"), visible(AssignmentFilter.INCOMPLETE))
        assertEquals(listOf("undated-a", "undated-b", "soon", "past"), visible(AssignmentFilter.ALL))
    }

    @Test
    fun `undated work ignored, marked done or submitted comes last, by title`() {
        val all = listOf(
            assignment("undated-ignored", null),
            assignment("undated-open", null),
            assignment("past", at(-1)),
            assignment("undated-marked", null),
            assignment("undated-submitted", null, completed = true),
            assignment("soon", at(1)),
            assignment("ignored-soon", at(2)),
        )
        val ignored = setOf("undated-ignored", "ignored-soon")
        val marked = setOf("undated-marked")

        fun visible(filter: AssignmentFilter) = ids(HomeAssignmentFilters.visible(all, ignored, marked, filter, now))

        assertEquals(
            listOf("undated-open", "soon", "ignored-soon", "past", "undated-ignored", "undated-marked", "undated-submitted"),
            visible(AssignmentFilter.ALL),
        )
        assertEquals(listOf("ignored-soon", "undated-ignored"), visible(AssignmentFilter.IGNORED))
        assertEquals(listOf("undated-open", "past", "soon"), visible(AssignmentFilter.INCOMPLETE))
    }

    /**
     * iOS's `homeOrdered` (tigerduck-app 54a319421): a submission's time dates a submitted
     * assignment Moodle gives no due date, which then sorts among the dated ones by it.
     */
    @Test
    fun `an undated submitted assignment is ordered by when it was handed in`() {
        val all = listOf(
            assignment("marked", null),
            assignment("future", at(2)),
            assignment("ignored", null),
            assignment("B", null),
            assignment("ignoredPast", at(-3)),
            assignment("handedIn", null, completed = true).copy(submittedAt = at(-1)),
            assignment("A", null),
        )

        assertEquals(
            listOf("A", "B", "future", "handedIn", "ignoredPast", "ignored", "marked"),
            ids(HomeAssignmentFilters.visible(all, setOf("ignored", "ignoredPast"), setOf("marked"), AssignmentFilter.ALL, now)),
        )
    }

    @Test
    fun `undated titles sort as iOS's localizedStandardCompare does, numbers by value`() {
        val all = listOf(assignment("10", null).copy(title = "HW 10"), assignment("9", null).copy(title = "HW 9"))
        assertEquals(
            listOf("9", "10"),
            ids(HomeAssignmentFilters.visible(all, emptySet(), emptySet(), AssignmentFilter.ALL, now)),
        )
    }

    @Test
    fun `work with no due date counts for its course's dot`() {
        assertEquals(true, HomeAssignmentFilters.anyUnfinishedFor(listOf(assignment("undated", null)), "C1", emptySet(), emptySet()))
    }

    /**
     * 全部 orders anew as the next due time still to come passes, the moment its row turns past
     * due, whatever is ignored, marked or handed in; the other tabs by date alone. A cutoff moves
     * nothing: an assignment Moodle no longer takes stays where its due time puts it.
     */
    @Test
    fun `全部 is next ordered anew as its next due time passes, and the other tabs never by the clock`() {
        val all = listOf(
            assignment("past", at(-1)).copy(cutoffDate = at(2)),
            assignment("later", at(3)),
            assignment("ignored", at(1)),
            assignment("handedIn", at(2), completed = true),
            assignment("undated", null),
        )
        val ms = now.time

        assertEquals(3_600_001L, HomeAssignmentFilters.untilReorder(all, AssignmentFilter.ALL, ms))
        assertEquals(1L, HomeAssignmentFilters.untilReorder(all, AssignmentFilter.ALL, at(3).time))
        assertEquals(null, HomeAssignmentFilters.untilReorder(all, AssignmentFilter.ALL, at(3).time + 1))
        assertEquals(null, HomeAssignmentFilters.untilReorder(all, AssignmentFilter.INCOMPLETE, ms))
        assertEquals(null, HomeAssignmentFilters.untilReorder(all, AssignmentFilter.IGNORED, ms))

        // A millisecond before and at that moment: the ignored one moves among the past ones then.
        val before = HomeAssignmentFilters.visible(all, setOf("ignored"), emptySet(), AssignmentFilter.ALL, at(1))
        val after = HomeAssignmentFilters.visible(all, setOf("ignored"), emptySet(), AssignmentFilter.ALL, Date(at(1).time + 1))
        assertEquals(listOf("undated", "ignored", "handedIn", "later", "past"), ids(before))
        assertEquals(listOf("undated", "handedIn", "later", "ignored", "past"), ids(after))
    }
}
