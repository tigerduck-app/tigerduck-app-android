package org.ntust.app.tigerduck.ui.screen.penpals

import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalAssignment
import org.ntust.app.tigerduck.penpal.PenPalRefresh
import org.ntust.app.tigerduck.penpal.PenPalShared
import org.ntust.app.tigerduck.data.model.sortedByDueDate
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.asListed

/** What a pen pal shares of their unfinished assignments, on their own page (iOS SharedAssignments.swift). */
data class SharedPenPalAssignments(private val person: ImportedPerson, private val unfinished: List<PenPalAssignment>) {
    /** As Home lists the student's own, by due date, each under the name its course has on the pen pal's class table. */
    val listed: List<Assignment>
        get() = unfinished.map { shared ->
            val course = person.courses(shared.semester).firstOrNull { it.courseNo == shared.courseNo }
            shared.asListed().copy(courseName = course?.displayName.orEmpty())
        }.sortedByDueDate()

    /** The one [listed] stands for. */
    fun opened(listed: Assignment): PenPalAssignment? = unfinished.firstOrNull { it.asListed().assignmentId == listed.assignmentId }

    /** Assignment [id], listed under [courseNo] in [semester]; null once it is no longer shared there, which closes its page. */
    fun find(id: Long, semester: String, courseNo: String): PenPalAssignment? =
        unfinished.firstOrNull { it.id == id && it.semester == semester && it.courseNo == courseNo }

    companion object {
        /** Null while [person] shares none, or none were read into [held]. */
        fun of(person: ImportedPerson?, held: Map<String, PenPalRefresh.HeldAssignments>): SharedPenPalAssignments? {
            if (person?.penPal?.mayRead(PenPalShared.ASSIGNMENTS) != true) return null
            return held[person.id]?.let { read -> SharedPenPalAssignments(person, read.items.filterNot { it.done }) }
        }
    }
}
