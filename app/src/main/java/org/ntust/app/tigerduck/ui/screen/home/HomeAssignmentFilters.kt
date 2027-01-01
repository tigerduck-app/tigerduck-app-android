// Which assignments Home shows, and in what order — extracted from
// HomeViewModel so the rules can be tested without a ViewModel.
//
// The ordering is not obvious and is easy to regress: 未完成 runs from the
// earliest date to the latest. 全部 and 已忽略 put what is still to come at the
// top, soonest first, and everything already past below it in reverse order, so
// "what just went overdue" sits at the boundary rather than at the bottom of a
// long history. Work with no due date takes its place by another of its dates,
// and only one with no date at all comes last, as iOS's `homeOrdered`
// (tigerduck-app#1379).

package org.ntust.app.tigerduck.ui.screen.home

import java.util.Date
import org.ntust.app.tigerduck.data.OutstandingAssignments
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.AssignmentFilter
import org.ntust.app.tigerduck.data.model.AssignmentOrder
import org.ntust.app.tigerduck.ui.component.listedDate
import org.ntust.app.tigerduck.ui.component.untilPassed

/** The date Home orders an assignment by: the one its row shows, or with none when it opened or last changed. */
private val Assignment.orderDate: Date?
    get() = listedDate ?: publishedAt

object HomeAssignmentFilters {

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
        filter: AssignmentFilter,
        now: Date,
    ): List<Assignment> = when (filter) {
        AssignmentFilter.INCOMPLETE ->
            AssignmentOrder.sorted(all.filterNot { it.isCompleted || isIgnored(it, ignoredIds) }, Assignment::orderDate, Assignment::title)

        // 全部 is every assignment, ignored ones included, interleaved by time
        // (tigerduck-app-android#930).
        AssignmentFilter.ALL -> all.byTime(now)
        AssignmentFilter.IGNORED -> all.filter { isIgnored(it, ignoredIds) }.byTime(now)
    }

    /**
     * How long after [nowMillis] the list [visible] gives for [filter] first orders [all]
     * differently by the clock alone, or null when it never will: in 全部 and 已忽略, as the next
     * date still to come passes and moves its assignment among the past ones, which for a due time
     * is the moment its row turns past due. 未完成 orders by date alone, and a cutoff moves no row on
     * any tab: what is listed and where follows the marks, never whether Moodle still takes a hand-in.
     */
    fun untilReorder(all: List<Assignment>, filter: AssignmentFilter, nowMillis: Long): Long? =
        if (filter == AssignmentFilter.INCOMPLETE) null else all.mapNotNull { a -> untilPassed(a.orderDate, nowMillis) }.minOrNull()

    private fun List<Assignment>.byTime(now: Date) = AssignmentOrder.partitioned(this, Assignment::orderDate, Assignment::title, now)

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
    ): List<Assignment> = all.filter { it.isUnfinishedFor(courseNo, ignoredIds) }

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
    ): Boolean = all.any { it.isUnfinishedFor(courseNo, ignoredIds) }

    private fun Assignment.isUnfinishedFor(
        courseNo: String,
        ignoredIds: Set<String>,
    ): Boolean =
        this.courseNo == courseNo &&
            OutstandingAssignments.isOutstanding(this, ignoredIds)

}
