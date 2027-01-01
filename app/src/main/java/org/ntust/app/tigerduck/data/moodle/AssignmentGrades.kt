package org.ntust.app.tigerduck.data.moodle

import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.inbox.InboxContent
import org.ntust.app.tigerduck.inbox.InboxItem
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseGrades
import org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem

/**
 * Which assignments are graded, and with what, by the course module in their link: from the grades
 * already on the phone for the course pages, and from the notifications of a grade a course's copy
 * is too old to have. Nothing is asked of the school for it, as iOS's `AssignmentGrades`
 * (tigerduck-app#1366).
 */
internal data class AssignmentGrades(
    private val reported: Map<Int, MoodleGradeItem> = emptyMap(),
    private val announced: Set<Int> = emptySet(),
) {
    fun isGraded(assignment: Assignment): Boolean =
        MoodleAssignmentEntries.cmidOf(assignment.moodleUrl)?.let { it in reported || it in announced } ?: false

    /** The grade as the gradebook has it; null for one only a notification told of. */
    fun gradeOf(assignment: Assignment): MoodleGradeItem? = MoodleAssignmentEntries.cmidOf(assignment.moodleUrl)?.let(reported::get)

    /** A course's grades as kept on the phone, and when Moodle gave them. */
    class Report(val grades: MoodleCourseGrades, val fetchedAtMs: Long)

    companion object {
        /**
         * From each Moodle course's [reports] and the notifications page's [news]. A course's copy
         * newer than a notification outweighs it: a grade it does not show was taken back or hidden.
         */
        fun from(reports: Map<Int, Report>, news: List<InboxItem>): AssignmentGrades = AssignmentGrades(
            reported = reports.values.flatMap { it.grades.items }
                .filter { it.isAssignmentGrade && it.isShown && it.cmid != null }
                .associateBy { it.cmid ?: 0 },
            announced = news.mapNotNullTo(mutableSetOf()) { item ->
                val graded = item.content as? InboxContent.Graded ?: return@mapNotNullTo null
                val readAt = item.course?.let { reports[it.moodleId] }?.takeIf { it.grades.items.isNotEmpty() }?.fetchedAtMs
                graded.cmid.takeIf { readAt == null || item.atMs >= readAt }
            },
        )
    }
}
