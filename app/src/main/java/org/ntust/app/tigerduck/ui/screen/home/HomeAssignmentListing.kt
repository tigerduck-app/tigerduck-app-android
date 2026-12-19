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
 * courses ignored, the ids marked done, and the tab.
 */
internal data class HomeListInputs(
    val all: List<Assignment>,
    val ignoredIds: Set<String>,
    val courseKeys: Set<String>,
    val markedCompletedIds: Set<String>,
    val filter: AssignmentFilter,
) {
    /**
     * What Home shows at [nowMillis], with the ids ignored with their course as [courseIgnored] reads
     * them then: the list as [HomeAssignmentFilters.visible] gives it, those ids, and whether the
     * 已忽略 tab has anything ([HomeAssignmentFilters.hasIgnored]).
     */
    fun at(nowMillis: Long, courseIgnored: CourseIgnoredNow): ShownAssignments {
        val byCourse = courseIgnored(all, courseKeys)
        val ignored = ignoredIds + byCourse
        return ShownAssignments(
            list = HomeAssignmentFilters.visible(all, ignored, markedCompletedIds, filter, Date(nowMillis)),
            courseIgnoredIds = byCourse,
            hasIgnored = HomeAssignmentFilters.hasIgnored(all, ignored),
        )
    }

    /** How long after [nowMillis] that list is next ordered differently; see [HomeAssignmentFilters.untilReorder]. */
    fun untilReorder(nowMillis: Long): Long? = HomeAssignmentFilters.untilReorder(all, filter, nowMillis)
}

/** The ids of `all` ignored with their course, by its key in `courseKeys`, in the term current now. */
internal typealias CourseIgnoredNow = (all: List<Assignment>, courseKeys: Set<String>) -> Set<String>

/**
 * What Home shows of its assignments, from one ordering: the list for the tab, the rows ignored with
 * their course (their look and swipes), and whether the 已忽略 tab has anything. Read at one
 * moment, so the list, the rows and the tab agree.
 */
internal data class ShownAssignments(
    val list: List<Assignment> = emptyList(),
    val courseIgnoredIds: Set<String> = emptySet(),
    val hasIgnored: Boolean = false,
)

/**
 * What Home shows of its assignments ([ShownAssignments]) from [inputs], ordered at the time [clock]
 * reads: again as they change, at each minute, on each debug clock change, on [realign], and at the
 * moment its order next changes by the clock alone, when a due time passes and its row turns past
 * due (AssignmentRowClock), so the row moves as it turns rather than at the next whole minute. One
 * wait at a time, for the earliest such moment, and none while [isFrozen]: a frozen debug clock
 * moves only when it is set again, which the minute ticks follow. Each ordering reads the course
 * ignores again through [courseIgnored]: an assignment Moodle names no term for is ignored with its
 * course in the term current then, which the clock moves on, the inputs staying as they are.
 */
internal class HomeAssignmentListing(
    inputs: Flow<HomeListInputs>,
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
        combine(inputs, TaipeiClock.minuteTicksRestartedBy(restarts, clock, isFrozen)) { given, _ -> given }
            .transformLatest { given ->
                while (true) {
                    val now = clock()
                    emit(given.at(now, courseIgnored))
                    if (isFrozen()) break
                    delay(given.untilReorder(now) ?: break)
                }
            }
            .stateIn(scope, SharingStarted.Eagerly, ShownAssignments())
}
