package org.ntust.app.tigerduck.push

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The syncs of the settings documents whose values each carry the time they were set, run together
 * after every full sync and at a revision poll, as iOS's `StampedDocumentSyncs`. Each document's
 * own edits ask its syncer ([StampedDocumentSyncing.requestSync]).
 */
@Singleton
class StampedDocumentSyncs internal constructor(
    private val syncers: List<StampedDocumentSyncing>,
    private val scope: CoroutineScope,
) {
    @Inject constructor(clubs: ClubSubscriptionsSyncer, @ApplicationScope scope: CoroutineScope) : this(listOf(clubs), scope)

    /** Whether any document's run failed, reading or writing, since its last one that landed. */
    val owesRun: Boolean get() = syncers.any { it.owesRun }

    /**
     * Each document's run after a full sync for [signIn] at [revision]
     * ([StampedDocumentSyncing.afterFullSync]), side by side. The job ends once every run has,
     * which the sync's apply report waits for before it reads [owesRun]. It is their parent, as one
     * document's own run was its own job: cancelling it cancels them, and it ends once they have.
     */
    fun afterFullSync(signIn: SignIn, revision: Long): Job {
        val runs = syncers.map { it.afterFullSync(signIn, revision) }
        // Started here, so a cancellation always finds it waiting below, never before it began.
        return scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                runs.joinAll()
            } catch (e: CancellationException) {
                runs.forEach { it.cancel(e) }
                withContext(NonCancellable) { runs.joinAll() }
                throw e
            }
        }
    }

    /** At a revision poll: a run of each document whose change waits to go up or whose run is owed. */
    fun retryIfOwed(signIn: SignIn) {
        syncers.forEach { it.retryIfOwed(signIn) }
    }
}
