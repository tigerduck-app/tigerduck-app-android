package org.ntust.app.tigerduck.push

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.display.HomeLayoutSyncer
import org.ntust.app.tigerduck.display.ScheduleDisplaySyncer
import org.ntust.app.tigerduck.penpal.PenPalsPageSyncer
import org.ntust.app.tigerduck.penpal.PenPalsSyncer
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The syncs of the settings documents whose values each carry the time they were set, run together
 * after every full sync and at a revision poll, as iOS's `StampedDocumentSyncs`: the club
 * subscriptions, then the pen pals and their page's order, then the class table's switches and Home's
 * layout with the bottom bar's tabs. Each document's own edits ask its syncer
 * ([StampedDocumentSyncing.requestSync]).
 */
@Singleton
class StampedDocumentSyncs internal constructor(
    private val syncers: List<StampedDocumentSyncing>,
    private val scope: CoroutineScope,
) {
    @Inject constructor(
        clubs: ClubSubscriptionsSyncer,
        penPals: PenPalsSyncer,
        penPalsPage: PenPalsPageSyncer,
        scheduleDisplay: ScheduleDisplaySyncer,
        homeLayout: HomeLayoutSyncer,
        @ApplicationScope scope: CoroutineScope,
    ) : this(listOf(clubs, penPals, penPalsPage, scheduleDisplay, homeLayout), scope)

    /** Whether any document's run failed, reading or writing, since its last one that landed. */
    val owesRun: Boolean get() = syncers.any { it.owesRun }

    /**
     * Each document's run after a full sync for [signIn] at [revision], over its copy among [documents]
     * ([StampedDocumentSyncing.afterFullSync]), side by side. The job is their parent, on [scope]:
     * it ends once every run has, which the sync's apply report waits for before it reads
     * [owesRun], and cancelling it cancels them all at once, as cancelling one document's own run
     * did. A supervisor, so one run's failure leaves the others be, as each run on [scope] alone did.
     */
    fun afterFullSync(signIn: SignIn, revision: Long, documents: SettingsDocumentsSnapshot? = null): Job {
        val parent = SupervisorJob(scope.coroutineContext[Job])
        syncers.forEach { it.afterFullSync(signIn, revision, parent, documents) }
        parent.complete()
        return parent
    }

    /** At a revision poll: a run of each document whose change waits to go up or whose run is owed. */
    fun retryIfOwed(signIn: SignIn) {
        syncers.forEach { it.retryIfOwed(signIn) }
    }
}
