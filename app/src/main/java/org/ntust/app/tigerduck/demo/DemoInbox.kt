package org.ntust.app.tigerduck.demo

import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.inbox.InboxContent
import org.ntust.app.tigerduck.inbox.InboxCourse
import org.ntust.app.tigerduck.inbox.InboxItem
import org.ntust.app.tigerduck.inbox.PenPalNews
import org.ntust.app.tigerduck.penpal.PenPalRequestLists
import org.ntust.app.tigerduck.shared.account.SignIn

/** Whether what runs for this sign-in may ask the school: not one that has ended, and not the demo's, which has no school behind it. */
internal val SignIn.asksTheSchool: Boolean get() = isCurrent && !isDemo

/** The demo's notifications, made of its announcements, assignments and grades, as the iPhone's. */
internal object DemoInbox {
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    /**
     * Every announcement and grade, and each assignment of [listed] as given a week before it is
     * due; those of the last three days are unread, and none is from the future.
     */
    fun items(moodle: DemoMoodle, listed: List<Assignment>, courseNames: Map<String, String>, nowMs: Long): List<InboxItem> {
        val rows = listed.associateBy { it.assignmentId }
        return moodle.courses.flatMap { course ->
            val source = InboxCourse(course.moodleId, course.courseNo, courseNames[course.courseNo].orEmpty())
            fun item(content: InboxContent, title: String, atMs: Long) =
                InboxItem(content, title, source, atMs = atMs, isRead = nowMs - atMs > 3 * DAY_MS)

            val assignments = course.assignments.flatMap { assignment ->
                val row = rows[assignment.id.toString()] ?: return@flatMap emptyList()
                listOfNotNull(
                    row.dueDate?.let { item(InboxContent.NewAssignment(assignment.id, assignment.cmid), row.title, it.time - 7 * DAY_MS) },
                    assignment.submission?.grade?.gradedAt?.let { item(InboxContent.Graded(assignment.id, assignment.cmid), row.title, it * 1000) },
                )
            }
            course.announcements.map { item(InboxContent.Announcement(it.id), it.title, it.created * 1000) } + assignments
        }.filter { it.atMs <= nowMs }
    }

    /** The requests of [received] that wait, and the pairings of [penPals] another student's step made, unread as the rest. */
    fun penPalItems(received: List<PenPalRequestLists.Received>, penPals: List<ImportedPerson>, nowMs: Long): List<InboxItem> =
        (received.filterNot { it.withdrawn }.map(PenPalNews::item) + penPals.mapNotNull(PenPalNews::item))
            .filter { it.atMs <= nowMs }
            .map { it.copy(isRead = nowMs - it.atMs > 3 * DAY_MS) }
}
