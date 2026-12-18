package org.ntust.app.tigerduck.ui.screen.coursemoodle

import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.moodle.MoodleAccountAssignments
import org.ntust.app.tigerduck.data.moodle.MoodleAssignmentEntry
import org.ntust.app.tigerduck.network.model.moodle.MoodleAssignmentRecord
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.component.assignmentCourseName

/**
 * The course an assignment's page is headed by, named as Home's row names it: the class table's
 * name for it, without its number (tigerduck-app 532781f7).
 */
internal object AssignmentCourseName {
    /**
     * Home's row of [entry], else that of any assignment of the same course, for one Home leaves
     * out, from the round's [records] and Home's [listed] rows; null while none is of the course.
     */
    fun row(entry: MoodleAssignmentEntry, records: List<MoodleAssignmentRecord>, listed: List<Assignment>): Assignment? {
        entry.listed?.takeIf { it.courseName.isNotEmpty() }?.let { return it }
        val courseId = entry.record.courseId.takeIf { it > 0 } ?: return entry.listed
        val siblings = records.filter { it.courseId == courseId }.map { it.assignId.toString() }.toSet()
        return listed.firstOrNull { it.assignmentId in siblings } ?: entry.listed
    }

    /** The term whose class table names the course; null for the term in session. */
    fun term(entry: MoodleAssignmentEntry, records: List<MoodleAssignmentRecord>, listed: List<Assignment>): String? =
        row(entry, records, listed)?.semester

    fun term(entry: MoodleAssignmentEntry, assignments: MoodleAccountAssignments?): String? =
        term(entry, assignments?.records?.value.orEmpty(), assignments?.listed?.value.orEmpty())

    /** The heading, of [courses], the class table of the [term]; empty while no row names the course. */
    fun of(
        entry: MoodleAssignmentEntry,
        records: List<MoodleAssignmentRecord>,
        listed: List<Assignment>,
        courses: List<Course>,
    ): String {
        val row = row(entry, records, listed) ?: return ""
        return assignmentCourseName(row, courses.firstOrNull { it.courseNo == row.courseNo })
    }

    fun of(entry: MoodleAssignmentEntry, assignments: MoodleAccountAssignments?, courses: List<Course>): String =
        of(entry, assignments?.records?.value.orEmpty(), assignments?.listed?.value.orEmpty(), courses)
}
