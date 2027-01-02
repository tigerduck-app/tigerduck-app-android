// The syncs of the `schedule_display` and `home_layout` settings documents (`GET/PUT
// …/settings/{namespace}`), two more stamped documents beside the clubs' and the pen pals', and the
// student's edits, which ask for them.

package org.ntust.app.tigerduck.display

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.HomeSection
import org.ntust.app.tigerduck.data.preferences.ClassTableSwitch
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.push.SettingsDocumentApiClient
import org.ntust.app.tigerduck.push.SettingsDocumentTransport
import org.ntust.app.tigerduck.push.StampedDocumentSyncer
import org.ntust.app.tigerduck.push.StampedDocumentSyncing
import org.ntust.app.tigerduck.push.settingsDocuments
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncPolicies
import javax.inject.Inject
import javax.inject.Singleton

/** Runs the sync of the document of the class table's switches and course name size while TigerSync is on, which is off on fdroid; they have no switch of their own, as on iOS. */
@Singleton
class ScheduleDisplaySyncer private constructor(
    syncer: StampedDocumentSyncer<ScheduleDisplayDocument>,
) : StampedDocumentSyncing by syncer {
    internal constructor(
        /** The document's requests, each carrying the sign-in given here. */
        documents: (SignIn) -> SettingsDocumentTransport,
        choices: DisplayChoices,
        tigerSyncOn: () -> Boolean,
        scope: CoroutineScope,
    ) : this(StampedDocumentSyncer(documents, ScheduleDisplayCodec, { choices.scheduleDisplay }, tigerSyncOn, scope))

    @Inject constructor(
        client: SettingsDocumentApiClient,
        choices: DisplayChoices,
        policies: SyncPolicies,
        @ApplicationScope scope: CoroutineScope,
    ) : this(settingsDocuments(client, ScheduleDisplayCodec.namespace), choices, { policies.current.tigerSyncOn }, scope)
}

/** Runs the home layout's and the bottom bar's document's sync, as [ScheduleDisplaySyncer] runs the other. */
@Singleton
class HomeLayoutSyncer private constructor(
    syncer: StampedDocumentSyncer<HomeLayoutDocument>,
) : StampedDocumentSyncing by syncer {
    internal constructor(
        /** The document's requests, each carrying the sign-in given here. */
        documents: (SignIn) -> SettingsDocumentTransport,
        choices: DisplayChoices,
        tigerSyncOn: () -> Boolean,
        scope: CoroutineScope,
    ) : this(StampedDocumentSyncer(documents, HomeLayoutCodec, { choices.homeLayout }, tigerSyncOn, scope))

    @Inject constructor(
        client: SettingsDocumentApiClient,
        choices: DisplayChoices,
        policies: SyncPolicies,
        @ApplicationScope scope: CoroutineScope,
    ) : this(settingsDocuments(client, HomeLayoutCodec.namespace), choices, { policies.current.tigerSyncOn }, scope)
}

/**
 * The student's edits of [DisplayChoices], each saved at once under the sign-in the screen read and
 * sent once they pause for [SETTLE_MS]: a drag on Home saves every step it passes, and so do the
 * course name size's buttons. One cut short
 * before that stays marked unsent and goes after the next full sync.
 */
@Singleton
class DisplayEdits @Inject constructor(
    private val choices: DisplayChoices,
    schedule: ScheduleDisplaySyncer,
    layout: HomeLayoutSyncer,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val schedule = Settling(schedule)
    private val layout = Settling(layout)

    fun set(switch: ClassTableSwitch, on: Boolean, signIn: SignIn) {
        if (choices.set(switch, on, signIn)) schedule.send(signIn)
    }

    fun setCourseNameScale(scale: Float, signIn: SignIn) {
        if (choices.setCourseNameScale(scale, signIn)) schedule.send(signIn)
    }

    fun setSections(sections: List<HomeSection>, signIn: SignIn) {
        if (choices.setSections(sections, signIn)) layout.send(signIn)
    }

    fun setTabs(tabs: List<AppFeature>, signIn: SignIn) {
        if (choices.setTabs(tabs, signIn)) layout.send(signIn)
    }

    private inner class Settling(private val syncer: StampedDocumentSyncing) {
        private var waiting: Job? = null

        fun send(signIn: SignIn) = synchronized(this) {
            waiting?.cancel()
            waiting = scope.launch {
                delay(SETTLE_MS)
                syncer.requestSync(signIn)
            }
        }
    }

    internal companion object {
        const val SETTLE_MS = 1_000L
    }
}
