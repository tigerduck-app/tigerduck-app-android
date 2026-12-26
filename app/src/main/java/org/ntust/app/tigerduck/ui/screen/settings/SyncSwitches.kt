package org.ntust.app.tigerduck.ui.screen.settings

import kotlinx.coroutines.Job
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncPolicies

/**
 * Stores the sync choices and does what a flip of one needs (iOS SyncSwitches): what starts to sync
 * again with it is compared with the server first ([ReenableCheck]), and the backend hears what this
 * device syncs. A category is marked before its switch is stored, so no sync in between applies the
 * server's copy over this phone's.
 */
internal class SyncSwitches(
    private val policies: SyncPolicies,
    /** Marks a category for the re-enable check ([SettingsViewModel.markCategoryReenabled]). */
    private val mark: (SyncCategory) -> Unit,
    /** Runs that check, and then a full sync ([SettingsViewModel.checkSwitchedOn]). */
    private val check: () -> Unit,
    /** Sends every switch as stored ([SettingsViewModel.pushSyncPreferences]). */
    private val send: () -> Job,
) {
    constructor(viewModel: SettingsViewModel) : this(
        policies = SyncPolicies(viewModel.prefs),
        mark = { viewModel.markCategoryReenabled(it.stored) },
        check = viewModel::checkSwitchedOn,
        send = viewModel::pushSyncPreferences,
    )

    fun chooses(category: SyncCategory): Boolean = policies.chooses(category)

    /** Turns [category]'s own switch, and returns the PATCH that tells the backend. */
    fun set(category: SyncCategory, on: Boolean): Job {
        val starts = policies.switchedOn(category to on) - policies.switchedOn()
        starts.forEach(mark)
        policies.choose(category, on)
        val sent = send()
        if (starts.isNotEmpty()) check()
        return sent
    }

    /** TigerSync is about to come on, and what the choices sync with it. */
    fun tigerSyncComesOn() {
        policies.switchedOn().forEach(mark)
        check()
    }
}
