// Which assignments Home shows, and in what order — extracted from
// HomeViewModel so the rules can be tested without a ViewModel.
//
// The ordering is not obvious and is easy to regress: the 全部 tab pins
// not-yet-due work at the top (soonest first) and puts everything already
// past its due date below it in reverse order, so "what just went overdue"
// sits at the boundary rather than at the bottom of a long history. Work
// with no due date goes above it all while it still asks something of the
// user, and below it all once it does not, unless it was handed in: then the
// hand-in's time dates it, as iOS's `homeOrdered` (tigerduck-app-android#930).

package org.ntust.app.tigerduck.ui.screen.home

import java.util.Date
import org.ntust.app.tigerduck.data.OutstandingAssignments
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.AssignmentFilter
import org.ntust.app.tigerduck.data.model.AssignmentOrder
import org.ntust.app.tigerduck.ui.component.listedDate
import org.ntust.app.tigerduck.ui.component.untilDatePasses

object HomeAssignmentFilters {

    /**
     * "Effectively done" is either side saying so: Moodle reports a
     * submission, or the user marked it done here. Both are treated the
     * same for filtering and sorting — a locally-marked item must not
     * reappear in 未完成 just because Moodle has not caught up.
     */
    fun isDone(assignment: Assignment, markedCompletedIds: Set<String>): Boolean =
        assignment.isCompleted || assignment.assignmentId in markedCompletedIds

    /**
     * Whether [assignment] counts as ignored, on its own or with its course, both of which
     * [ignoredIds] holds: never once Moodle reports it submitted, which no ignore outweighs
     * (tigerduck-app-android#930).
     */
    fun isIgnored(assignment: Assignment, ignoredIds: Set<String>): Boolean =
        !assignment.isCompleted && assignment.assignmentId in ignoredIds

    /** The list for [filter], ordered as the tab expects. */
    fun visible(
        all: List<Assignment>,
        ignoredIds: Set<String>,
        markedCompletedIds: Set<String>,
        filter: AssignmentFilter,
        now: Date,
    ): List<Assignment> {
        val settled = { a: Assignment -> isDone(a, markedCompletedIds) || isIgnored(a, ignoredIds) }
        return when (filter) {
            AssignmentFilter.INCOMPLETE -> ordered(all.filterNot(settled), settled) { it.sortedByListedDate() }

            // 全部 is every assignment, ignored ones included, interleaved by time
            // (tigerduck-app-android#930): future first (soonest on top), then past
            // (most recently due first).
            AssignmentFilter.ALL -> ordered(all, settled) {
                AssignmentOrder.partitioned(it, Assignment::listedDate, Assignment::title, now)
            }

            AssignmentFilter.IGNORED ->
                ordered(all.filter { isIgnored(it, ignoredIds) }, settled) { it.sortedByListedDate() }
        }
    }

    /**
     * How long after [nowMillis] the list [visible] gives for [filter] first orders [all]
     * differently by the clock alone, or null when it never will: in 全部, as the next due time
     * still to come passes and moves its assignment among the past ones, the moment its row turns
     * past due ([untilDatePasses]). The other tabs order by date alone, and a cutoff moves no row on
     * any tab: what is listed and where follows the marks, never whether Moodle still takes a hand-in.
     */
    fun untilReorder(all: List<Assignment>, filter: AssignmentFilter, nowMillis: Long): Long? =
        if (filter != AssignmentFilter.ALL) null else all.mapNotNull { untilDatePasses(it, nowMillis) }.minOrNull()

    private fun List<Assignment>.sortedByListedDate() = AssignmentOrder.sorted(this, Assignment::listedDate, Assignment::title)

    /**
     * [list] as Home lists it: the undated that still ask something of the user first, by title,
     * then the dated as [byDate] orders them, a hand-in's time dating a submitted one Moodle gives
     * no due date ([listedDate]), then the undated the user or Moodle has settled ([settled]), by title.
     */
    private fun ordered(
        list: List<Assignment>,
        settled: (Assignment) -> Boolean,
        byDate: (List<Assignment>) -> List<Assignment>,
    ): List<Assignment> {
        val (dated, undated) = list.partition { it.listedDate != null }
        val (done, open) = undated.partition(settled)
        val titles = compareBy(AssignmentOrder.titles(), Assignment::title)
        return open.sortedWith(titles) + byDate(dated) + done.sortedWith(titles)
    }

    /**
     * Whether the 已忽略 tab has anything to show: the test its [visible]
     * list applies, so the tab is up exactly when that list is not empty.
     * The ignored set on its own is not enough — it keeps the ids of ignored
     * assignments that have since left the list, or been submitted.
     */
    fun hasIgnored(all: List<Assignment>, ignoredIds: Set<String>): Boolean =
        all.any { isIgnored(it, ignoredIds) }

    /**
     * Assignments for one course that still need doing. Drives the course
     * tile's "has work outstanding" dot, so ignored items must not count —
     * ignoring is the user saying they do not want to be reminded.
     */
    fun unfinishedFor(
        all: List<Assignment>,
        courseNo: String,
        ignoredIds: Set<String>,
        markedCompletedIds: Set<String>,
    ): List<Assignment> = all.filter { it.isUnfinishedFor(courseNo, ignoredIds, markedCompletedIds) }

    /**
     * Whether [unfinishedFor] would return anything, without building the list.
     *
     * The course tile only needs the dot, and Home asks once per tile on every
     * recomposition of the today-courses carousel — so the list version scans
     * the whole assignment set and allocates, per tile, to answer a yes/no.
     * Shares [isUnfinishedFor] with [unfinishedFor] so the two cannot drift.
     */
    fun anyUnfinishedFor(
        all: List<Assignment>,
        courseNo: String,
        ignoredIds: Set<String>,
        markedCompletedIds: Set<String>,
    ): Boolean = all.any { it.isUnfinishedFor(courseNo, ignoredIds, markedCompletedIds) }

    private fun Assignment.isUnfinishedFor(
        courseNo: String,
        ignoredIds: Set<String>,
        markedCompletedIds: Set<String>,
    ): Boolean =
        this.courseNo == courseNo &&
            OutstandingAssignments.isOutstanding(this, ignoredIds, markedCompletedIds)

}
