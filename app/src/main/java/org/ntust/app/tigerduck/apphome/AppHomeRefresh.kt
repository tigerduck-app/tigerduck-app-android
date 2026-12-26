package org.ntust.app.tigerduck.apphome

import org.ntust.app.tigerduck.data.preferences.AppIconPreference
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.finishedCurrentOnboarding
import org.ntust.app.tigerduck.shared.RequestStop
import javax.inject.Inject

/**
 * What a launch and each return to the app do with the portal's Home settings, as the iPhone's
 * scene activation (MOCK-SPEC 3.4-3.5, cadence agreed with iOS 4.1.2, tigerduck-app#1082): the
 * answer revalidated ([AppHomeStore.refresh]), then a fresh one's icon order handed to the Default
 * icon ([AppIconPreference.follow]), offline too while the answer is fresh. Nothing until the
 * wizard this build ships is finished, as on the iPhone, an older one shown again included
 * ([finishedCurrentOnboarding]): a new icon can close the window the launcher opened, the wizard
 * with it. That holds for an answer landing after a full reset sent the student back to the
 * wizard too: it is not applied ([AppIconPreference.forgetting]).
 */
class AppHomeRefresh internal constructor(
    private val store: AppHomeStore,
    private val onboarded: () -> Boolean,
    private val icon: AppIconPreference,
) {
    @Inject constructor(store: AppHomeStore, prefs: AppPreferences) : this(
        store,
        { prefs.finishedCurrentOnboarding },
        prefs.appIcon,
    )

    suspend fun run() {
        // While this version must be updated, asked in the wizard too, which an update can show again
        // under the update page: this answer alone can free the app (#611). Only a device that has
        // asked the backend before can be blocked, so it is told nothing new; no icon follows.
        if (!onboarded() && !RequestStop.isStopped) return
        val since = icon.resetCount
        store.refresh()
        val answer = store.fresh() ?: return
        // Checked again under the lock a full reset takes: one that came while the request was
        // out sent the student back to the wizard, and this answer was asked for before it.
        icon.follow(answer.iconOrder, since, onboarded)
    }

    /**
     * The wizard's end, a rerun's and one after a full reset included: the answer nothing asked for
     * until now, as no return to the app comes then, so a build below the minimum version is told at
     * once (#611). The icon order waits for the next launch or return, which follows it as always: a
     * new icon could close the window the wizard has just ended in, with Home or the update dialog up.
     */
    suspend fun afterWizard() {
        if (onboarded()) store.refresh()
    }
}
