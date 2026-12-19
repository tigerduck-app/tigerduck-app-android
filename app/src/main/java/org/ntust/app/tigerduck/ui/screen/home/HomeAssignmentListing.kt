// Home's assignment list as its tab shows it, and the moments it is ordered again by the clock.

package org.ntust.app.tigerduck.ui.screen.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.AssignmentFilter
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import java.util.Date

/**
 * What Home's list is made of: every assignment, the ids ignored, those ignored with their course
 * included, the ids marked done, and the tab.
 */
internal data class HomeListInputs(
    val all: List<Assignment>,
    val ignoredIds: Set<String>,
    val markedCompletedIds: Set<String>,
    val filter: AssignmentFilter,
) {
    /** The list as [HomeAssignmentFilters.visible] gives it at [nowMillis]. */
    fun at(nowMillis: Long): List<Assignment> =
        HomeAssignmentFilters.visible(all, ignoredIds, markedCompletedIds, filter, Date(nowMillis))
}

/**
 * Home's assignment list for its tab, from [inputs], ordered at the time [clock] reads: again as
 * they change, at each minute, on each debug clock change, and on [realign]. Without the minute,
 * an assignment that came due while the app stayed open would never move among the past ones.
 */
internal class HomeAssignmentListing(
    inputs: Flow<HomeListInputs>,
    scope: CoroutineScope,
    private val clock: () -> Long,
) {
    // Each page resume restarts the minute ticks: their wait does not count a phone's deep sleep.
    private val restarts = MutableStateFlow(0)

    /** Says the time at once and waits afresh for the next minute. Fetches nothing. */
    fun realign() = restarts.update { it + 1 }

    val list: StateFlow<List<Assignment>> =
        combine(inputs, TaipeiClock.minuteTicksRestartedBy(restarts, clock)) { shown, _ -> shown.at(clock()) }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())
}
