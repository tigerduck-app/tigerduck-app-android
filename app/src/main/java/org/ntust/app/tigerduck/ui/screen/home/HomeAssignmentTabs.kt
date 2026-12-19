// Home's assignment tabs: which one is chosen, and the 已忽略 tab staying on screen while the user
// is on it.

package org.ntust.app.tigerduck.ui.screen.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.data.model.AssignmentFilter
import org.ntust.app.tigerduck.data.preferences.AppPreferences

/**
 * The tab Home's assignment list shows ([filter]), kept in [prefs], and the 已忽略 tab's pin
 * ([pinned]), the "sticky" visibility of that tab during one Home visit. Once the user picks it,
 * it stays on screen even if its list empties out, so un-ignoring the last one or switching to
 * 未完成 doesn't yank the control mid-interaction. The visit ends at Home's pause ([onPaused]).
 *
 * The 已忽略 tab is on screen while it has something or is pinned. Chosen with neither, whatever
 * emptied it (a pull, the term moving on, the pause itself), Home goes back to 未完成 and keeps it
 * ([follow]), rather than show no tab chosen over an empty list. A cold start on 已忽略 starts
 * pinned, from the saved tab, so nothing falls back before the list has loaded.
 */
internal class HomeAssignmentTabs(private val prefs: AppPreferences) {
    private val _filter = MutableStateFlow(prefs.homeAssignmentFilter)
    val filter: StateFlow<AssignmentFilter> = _filter

    private val _pinned = MutableStateFlow(prefs.homeAssignmentFilter == AssignmentFilter.IGNORED)
    val pinned: StateFlow<Boolean> = _pinned

    /**
     * The user picked [filter]; 已忽略 is pinned for the rest of the visit. Pinned and saved before
     * the tab is published: publishing it may order Home's list at once, and a fallback from there
     * would otherwise land between, leaving 未完成 on screen and 已忽略 saved.
     */
    fun select(filter: AssignmentFilter) {
        if (filter == AssignmentFilter.IGNORED) _pinned.value = true
        prefs.homeAssignmentFilter = filter
        _filter.value = filter
    }

    /** Home went out of the foreground; [hasIgnored] is whether 已忽略 has anything now. */
    fun onPaused(hasIgnored: Boolean) {
        _pinned.value = false
        follow(hasIgnored)
    }

    /** Back to 未完成 when 已忽略 is chosen but off the screen: nothing in it ([hasIgnored]), and unpinned. */
    fun follow(hasIgnored: Boolean) {
        if (_filter.value == AssignmentFilter.IGNORED && !hasIgnored && !_pinned.value) select(AssignmentFilter.INCOMPLETE)
    }

    /** [follow]s each of [shown], what Home shows of its assignments, on [scope]. */
    fun follow(shown: Flow<ShownAssignments>, scope: CoroutineScope) {
        scope.launch { shown.collect { follow(it.hasIgnored) } }
    }
}
