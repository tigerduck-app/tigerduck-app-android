package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.sortedByDueDate
import org.ntust.app.tigerduck.network.decodeHtmlEntities
import org.ntust.app.tigerduck.penpal.PenPalAssignment
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.penpal.PenPalRefresh
import org.ntust.app.tigerduck.penpal.PenPalShared
import org.ntust.app.tigerduck.ui.screen.classtable.ShownClassTable
import java.util.Date

/**
 * A pen pal's assignments as their class table on screen shows them (iOS SharedAssignments.swift):
 * a mark on each course of the term shown with one unfinished, the course sheet's rows, and the page
 * a row opens. Only the unfinished ones of the pen pal shown, and only while they may be read
 * ([PenPalRecord.mayRead]): none on the user's own class table or an imported one, and none while
 * the pen pal is paused, frozen or keeps them. They are held in memory alone
 * ([PenPalRefresh.assignments]), and their rows ([asListed]) are never the user's own assignments:
 * nothing writes them to the cache.
 */
data class ShownPenPalAssignments(
    /** Whose class table is on screen: null for the user's own. */
    val personId: String?,
    /** The term on screen. */
    val semester: String,
    /** The pen pal's assignments as last read, while they may be read; null on anyone else's class table. */
    val held: PenPalRefresh.HeldAssignments?,
) {
    /** The courses of the term on screen with an unfinished assignment, which the grid marks. */
    val courseNos: Set<String>
        get() = held?.items.orEmpty().filter { !it.done && it.semester == semester }.mapTo(mutableSetOf()) { it.courseNo }

    /** [courseNo]'s unfinished assignments on the term on screen, as the course sheet lists them: by due date, the undated last. */
    fun listed(courseNo: String): List<Assignment> =
        held?.unfinished(courseNo, semester).orEmpty().map { it.asListed() }.sortedByDueDate()

    /**
     * The unfinished assignment [id] of [personId]'s class table while it is still listed under
     * [courseNo] in [semester], the course and term its page was opened on, whatever term is on
     * screen; null once it is done, gone or listed under another course or term, or another class
     * table shows, which closes its page (iOS SharedAssignments.swift:55-58).
     */
    fun find(personId: String, id: Long, courseNo: String, semester: String): PenPalAssignment? =
        if (personId != this.personId) null else held?.unfinished(courseNo, semester)?.firstOrNull { it.id == id }

    companion object {
        /** The `pen-pal-` prefix of a listed row's id, which no assignment of the user's own carries. */
        const val ID_PREFIX = "pen-pal-"

        /** What [shown] lists of the pen pals' assignments [held], by pairing id. */
        fun of(shown: ShownClassTable, held: Map<String, PenPalRefresh.HeldAssignments>): ShownPenPalAssignments {
            val person = shown.person
            val mayRead = person?.penPal?.mayRead(PenPalShared.ASSIGNMENTS) == true
            return ShownPenPalAssignments(person?.id, shown.semester, if (mayRead) held[person.id] else null)
        }

        /** The pen pal's id of a listed row ([asListed]); null for an assignment of the user's own. */
        fun idOf(listed: Assignment): String? = listed.assignmentId.takeIf { it.startsWith(ID_PREFIX) }?.removePrefix(ID_PREFIX)
    }
}

/**
 * The courses whose cells and cards carry the "has assignments" badge on the class table of
 * [personId] (null for the user's own) on [semester]. The page collects them apart from the class
 * table it draws, which can move to someone else or another term first: until they follow it,
 * that class table marks none ([on]) rather than someone else's.
 */
data class CourseBadges(val personId: String? = null, val semester: String? = null, val courseNos: Set<String> = emptySet()) {
    /**
     * [courseNos] on [shown] while they are its own: the user's own of no one term, a pen pal's of
     * the term on screen while [shown] still draws them as sharing their assignments.
     */
    fun on(shown: ShownClassTable): Set<String> {
        if (personId != shown.person?.id) return emptySet()
        val theirs = personId == null || (semester == shown.semester && shown.person?.penPal?.mayRead(PenPalShared.ASSIGNMENTS) == true)
        return if (theirs) courseNos else emptySet()
    }
}

/**
 * The assignment as a row of the course sheet, which lists the user's own in this type: its id
 * `pen-pal-<id>`, its title as Moodle's entities read, no link and never done. It is never kept.
 */
fun PenPalAssignment.asListed(): Assignment = Assignment(
    assignmentId = ShownPenPalAssignments.ID_PREFIX + id,
    courseNo = courseNo,
    courseName = "",
    title = title.decodeHtmlEntities(),
    dueDate = dueAt?.let(Date::from),
    cutoffDate = cutoffAt?.let(Date::from),
    semester = semester,
)
