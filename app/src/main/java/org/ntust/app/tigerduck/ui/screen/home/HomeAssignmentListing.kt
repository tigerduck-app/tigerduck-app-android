// Home's assignment list as its tab shows it, with the rows ignored with their course and whether
// the ignored tab has anything, and the moments they are read again by the clock.

package org.ntust.app.tigerduck.ui.screen.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.AssignmentFilter
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import java.util.Date

/**
 * What Home's list is made of: every assignment, the ids ignored on their own, the keys of the
 * courses ignored, and the ids marked done.
 */
internal data class HomeListInputs(
    val all: List<Assignment>,
    val ignoredIds: Set<String>,
    val courseKeys: Set<String>,
    val markedCompletedIds: Set<String>,
) {
    /**
     * What Home shows at [nowMillis] with [filter] chosen and the 已忽略 tab [pinned] or not, the ids
     * ignored with their course as [courseIgnored] reads them then: whether 已忽略 has anything
     * ([HomeAssignmentFilters.hasIgnored]) and is shown ([ignoredTabShown]), the tab shown for that
     * ([shownTab]), its list as [HomeAssignmentFilters.visible] gives it, and those ids.
     */
    fun at(
        nowMillis: Long,
        filter: AssignmentFilter,
        pinned: Boolean,
        courseIgnored: CourseIgnoredNow,
    ): ShownAssignments {
        val byCourse = courseIgnored(all, courseKeys)
        val ignored = ignoredIds + byCourse
        val hasIgnored = HomeAssignmentFilters.hasIgnored(all, ignored)
        val tab = shownTab(filter, hasIgnored, pinned)
        return ShownAssignments(
            filter = tab,
            list = HomeAssignmentFilters.visible(all, ignored, markedCompletedIds, tab, Date(nowMillis)),
            courseIgnoredIds = byCourse,
            hasIgnored = hasIgnored,
            ignoredTabShown = ignoredTabShown(hasIgnored, pinned),
        )
    }
}

/** The ids of `all` ignored with their course, by its key in `courseKeys`, in the term current now. */
internal typealias CourseIgnoredNow = (all: List<Assignment>, courseKeys: Set<String>) -> Set<String>

/**
 * What Home shows of its assignments, from one ordering: the tab shown ([filter]), its list, the
 * rows ignored with their course (their look and swipes), whether the 已忽略 tab has anything, and
 * whether it is on screen. Read at one moment, so the tab, its list, the rows and the 已忽略 tab
 * agree.
 */
internal data class ShownAssignments(
    val filter: AssignmentFilter = AssignmentFilter.INCOMPLETE,
    val list: List<Assignment> = emptyList(),
    val courseIgnoredIds: Set<String> = emptySet(),
    val hasIgnored: Boolean = false,
    val ignoredTabShown: Boolean = false,
)

/**
 * What Home shows of its assignments ([ShownAssignments]) from [inputs] and the tab chosen in
 * [tabs], ordered at the time [clock] reads: again as they change, at each minute, on each debug
 * clock change, on [realign], and at the moment its order next changes by the clock alone, when a
 * due time passes and its row turns past due (AssignmentRowClock), so the row moves as it turns
 * rather than at the next whole minute. One wait at a time, for the earliest such moment, and none
 * while [isFrozen]: a frozen debug clock moves only when it is set again, which the minute ticks
 * follow. Each ordering reads the course ignores again through [courseIgnored]: an assignment
 * Moodle names no term for is ignored with its course in the term current then, which the clock
 * moves on, the inputs staying as they are. A tab the ordering shows in place of the chosen one is
 * made the chosen one ([HomeAssignmentTabs.follow]).
 */
internal class HomeAssignmentListing(
    inputs: Flow<HomeListInputs>,
    tabs: HomeAssignmentTabs,
    scope: CoroutineScope,
    private val clock: () -> Long,
    private val courseIgnored: CourseIgnoredNow,
    private val isFrozen: () -> Boolean = AppClock::isFrozen,
) {
    // Each page resume restarts the minute ticks: their wait does not count a phone's deep sleep.
    private val restarts = MutableStateFlow(0)

    /** Says the time at once and waits afresh for the next minute. Fetches nothing. */
    fun realign() = restarts.update { it + 1 }

    @OptIn(ExperimentalCoroutinesApi::class)
    val shown: StateFlow<ShownAssignments> =
        combine(inputs, tabs.filter, tabs.pinned, TaipeiClock.minuteTicksRestartedBy(restarts, clock, isFrozen)) {
                given, filter, pinned, _ -> Triple(given, filter, pinned)
        }
            .transformLatest { (given, filter, pinned) ->
                while (true) {
                    val now = clock()
                    val shown = given.at(now, filter, pinned, courseIgnored)
                    emit(shown)
                    if (isFrozen()) break
                    delay(HomeAssignmentFilters.untilReorder(given.all, shown.filter, now) ?: break)
                }
            }
            // The chosen tab before the first ordering, so a cold start draws no other.
            .stateIn(
                scope, SharingStarted.Eagerly,
                ShownAssignments(filter = tabs.filter.value, ignoredTabShown = tabs.pinned.value),
            )

    init { tabs.follow(shown, scope) }
}
