package org.ntust.app.tigerduck.apphome

import org.ntust.app.tigerduck.data.preferences.AppPreferences
import javax.inject.Inject

/**
 * What a launch and each return to the app do with the portal's Home settings, as the iPhone's
 * scene activation (MOCK-SPEC 3.4-3.5, cadence agreed with iOS 4.1.2, tigerduck-app#1082): the
 * answer revalidated ([AppHomeStore.refresh]), then a fresh one's icon order handed to the Default
 * icon ([follow], [org.ntust.app.tigerduck.data.preferences.AppIconPreference.follow]), offline
 * too while the answer is fresh. Nothing before onboarding ends, as on the iPhone: a new icon can
 * close the window the launcher opened, which onboarding should not see.
 */
class AppHomeRefresh internal constructor(
    private val store: AppHomeStore,
    private val onboarded: () -> Boolean,
    private val follow: (List<String>) -> Unit,
) {
    @Inject constructor(store: AppHomeStore, prefs: AppPreferences) : this(
        store,
        { prefs.hasCompletedOnboarding },
        { order -> prefs.appIcon.follow(order) },
    )

    suspend fun run() {
        if (!onboarded()) return
        store.refresh()
        store.fresh()?.let { follow(it.iconOrder) }
    }
}
