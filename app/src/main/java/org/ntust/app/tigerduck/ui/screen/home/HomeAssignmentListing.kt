// Home's assignment list as its tab shows it, and the moments it is ordered again by the clock.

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
     * The list as [HomeAssignmentFilters.visible] gives it at [nowMillis], with the ids ignored, on
     * their own or with their course, as [ignored] reads them then.
     */
    fun at(nowMillis: Long, ignored: IgnoredNow): List<Assignment> =
        HomeAssignmentFilters.visible(all, ignored(all, ignoredIds, courseKeys), markedCompletedIds, filter, Date(nowMillis))

    /** How long after [nowMillis] that list is next ordered differently; see [HomeAssignmentFilters.untilReorder]. */
    fun untilReorder(nowMillis: Long): Long? = HomeAssignmentFilters.untilReorder(all, filter, nowMillis)
}

/** The ids of `all` ignored, on their own (`ids`) or with their course (`courseKeys`), in the term current now. */
internal typealias IgnoredNow = (all: List<Assignment>, ids: Set<String>, courseKeys: Set<String>) -> Set<String>

/**
 * Home's assignment list for its tab, from [inputs], ordered at the time [clock] reads: again as
 * they change, at each minute, on each debug clock change, on [realign], and at the moment its
 * order next changes by the clock alone, when a due time passes and its row turns past due
 * (AssignmentRowClock), so the row moves as it turns rather than at the next whole minute. One wait
 * at a time, for the earliest such moment, and none while [isFrozen]: a frozen debug clock moves
 * only when it is set again, which the minute ticks follow. Each ordering reads the ignored ids
 * again through [ignored]: an assignment Moodle names no term for is ignored with its course in the
 * term current then, which the clock moves on, the inputs staying as they are.
 */
internal class HomeAssignmentListing(
    inputs: Flow<HomeListInputs>,
    scope: CoroutineScope,
    private val clock: () -> Long,
    private val ignored: IgnoredNow,
    private val isFrozen: () -> Boolean = AppClock::isFrozen,
) {
    // Each page resume restarts the minute ticks: their wait does not count a phone's deep sleep.
    private val restarts = MutableStateFlow(0)

    /** Says the time at once and waits afresh for the next minute. Fetches nothing. */
    fun realign() = restarts.update { it + 1 }

    @OptIn(ExperimentalCoroutinesApi::class)
    val list: StateFlow<List<Assignment>> =
        combine(inputs, TaipeiClock.minuteTicksRestartedBy(restarts, clock, isFrozen)) { shown, _ -> shown }
            .transformLatest { shown ->
                while (true) {
                    val now = clock()
                    emit(shown.at(now, ignored))
                    if (isFrozen()) break
                    delay(shown.untilReorder(now) ?: break)
                }
            }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())
}
