package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.moodle.MoodleAccountAssignments
import org.ntust.app.tigerduck.data.moodle.MoodleAssignmentEntry
import org.ntust.app.tigerduck.network.model.moodle.MoodleAssignmentRecord
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.component.assignmentCourseName
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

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

    /**
     * The course the heading opens, for the assignment's [row]: [held]'s, the class table of its
     * [term], as it stands; else what [lookUp] has of it; else its number and name alone.
     */
    suspend fun course(row: Assignment, term: String, held: List<Course>, lookUp: suspend (courseNo: String) -> Course?): Course =
        held.firstOrNull { it.courseNo == row.courseNo }
            ?: lookUp(row.courseNo)
            ?: Course.fromSchedule(row.courseNo, assignmentCourseName(row, null), moodleIdNumber = term + row.courseNo)

    /**
     * The class table of each of [terms], the assignment's term, null for the term in session, read
     * through [load] when the term changes and again each time [coursesVersion] says a term's
     * courses were saved: a rename, or a course a sync brings in, renames an open page's heading.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun classTables(terms: Flow<String?>, coursesVersion: Flow<Int>, load: suspend (term: String?) -> List<Course>): Flow<List<Course>> =
        combine(terms.distinctUntilChanged(), coursesVersion) { term, _ -> term }.mapLatest { load(it) }
}

/** The course's name over the assignment's: a tap opens the course's details, as on the iPhone (tigerduck-app#1315). */
@Composable
internal fun AssignmentCourseHeading(name: String, onOpen: (() -> Unit)?) {
    if (name.isEmpty()) return
    Text(
        text = name,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
        modifier = if (onOpen == null) Modifier else {
            Modifier.clickable(role = Role.Button, onClick = onOpen).heightIn(min = 48.dp).wrapContentHeight()
        },
    )
}
