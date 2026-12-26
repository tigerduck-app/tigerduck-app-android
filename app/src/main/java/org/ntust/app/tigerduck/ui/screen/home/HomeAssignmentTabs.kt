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
 * emptied it (a pull, the term moving on, the pause itself), Home shows 未完成 in its place
 * ([shownTab]), and goes back to it for good ([follow]), rather than show no tab chosen over an
 * empty list. A cold start on 已忽略 starts pinned, from the saved tab, so nothing falls back
 * before the list has loaded.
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

    /**
     * Home went out of the foreground; [hasIgnored] reads whether 已忽略 has anything now. Only a
     * chosen 已忽略 can fall back, so only then is it read: it scans every assignment.
     */
    fun onPaused(hasIgnored: () -> Boolean) {
        _pinned.value = false
        if (_filter.value == AssignmentFilter.IGNORED) follow(hasIgnored())
    }

    /** The tab chosen, made the one Home shows ([shownTab]) when [hasIgnored] is what 已忽略 has now. */
    fun follow(hasIgnored: Boolean) {
        val shown = shownTab(_filter.value, hasIgnored, _pinned.value)
        if (shown != _filter.value) select(shown)
    }

    /** [follow]s each of [shown], what Home shows of its assignments, on [scope]. */
    fun follow(shown: Flow<ShownAssignments>, scope: CoroutineScope) {
        scope.launch { shown.collect { follow(it.hasIgnored) } }
    }
}

/** Whether Home shows the 已忽略 tab: while it has something ([hasIgnored]) or is [pinned]. */
internal fun ignoredTabShown(hasIgnored: Boolean, pinned: Boolean): Boolean = hasIgnored || pinned

/**
 * The tab Home shows for [filter]: 未完成 in place of a 已忽略 off the screen ([ignoredTabShown]);
 * else [filter] itself.
 */
internal fun shownTab(filter: AssignmentFilter, hasIgnored: Boolean, pinned: Boolean): AssignmentFilter {
    val offScreen = filter == AssignmentFilter.IGNORED && !ignoredTabShown(hasIgnored, pinned)
    return if (offScreen) AssignmentFilter.INCOMPLETE else filter
}
