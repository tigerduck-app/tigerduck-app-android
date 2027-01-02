package org.ntust.app.tigerduck.push

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.demo.keepsDocumentsHere
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInBound
import org.ntust.app.tigerduck.sync.SyncOutcome
import org.ntust.app.tigerduck.util.logSummary
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.EmptyCoroutineContext

/** The device's copy of a stamped document, as its syncer reads and updates it (iOS's `StampedDocumentStore`). */
interface StampedDocumentStore<D> {
    /** Whether a change made here has yet to reach the server. */
    val hasUnsentChanges: Boolean

    /**
     * Whom a run sends the copy for, or null for nobody, and then the run asks and sends nothing.
     * A run asks it again wherever it asks whether its sign-in is current: the time signed out is
     * the next sign-in's, so that alone does not tell a copy that outlasts a sign-out from the
     * next student's. A store the sign-out empties, before the next sign-in opens, holds nothing of
     * the last student's then and keeps this.
     */
    val sendsFor: String? get() = ""

    /** What a run sends: the device's copy, or less of it where a document says so. */
    fun toSend(): D

    /**
     * Takes the document as the server now holds it. A change made here since the run read the
     * device's copy is stamped later and stays; once the two agree, nothing is left to send.
     * Returns whether something follows, which the syncer's `afterAdopt` runs.
     */
    suspend fun adopt(synced: D, signIn: SignIn): Boolean
}

/** One stamped document's sync, whatever its document (iOS's `StampedDocumentSyncing`). */
interface StampedDocumentSyncing {
    /** Whether a run failed, reading or writing, since the last one that landed for this sign-in. */
    val owesRun: Boolean

    /** Sends this device's changes and takes the server's, read again. */
    suspend fun sync(signIn: SignIn): SyncOutcome

    /** [sync] on the application scope, for an edit made here. */
    fun requestSync(signIn: SignIn)

    /**
     * After a full sync for [signIn] at [revision], from the copy its snapshot carried among
     * [documents], or read when it has none; the job is the run's, a child of [parent] when one is given.
     */
    fun afterFullSync(signIn: SignIn, revision: Long, parent: Job? = null, documents: SettingsDocumentsSnapshot? = null): Job

    /** At a revision poll: a run while a change waits to go up or a run is owed. */
    fun retryIfOwed(signIn: SignIn)
}

/**
 * Runs a stamped document's sync ([syncStampedDocument]) for a sign-in while TigerSync is on, as
 * iOS's `StampedDocumentSyncer`: after each edit here ([requestSync]), after every full sync
 * ([afterFullSync]), and at a revision poll while a run is owed ([retryIfOwed]). One run goes at a
 * time; calls during a run get one more run after it, which reads the server's copy again. Nothing of
 * the demo account's is read or sent.
 *
 * Every request carries the sign-in the run is for, and is sent only while that sign-in is current,
 * TigerSync is on and the copy is still the same student's ([StampedDocumentStore.sendsFor]), asked
 * once its bearer is on it ([SettingsDocumentApiClient.write]).
 * Edits made while it is off are kept all the same, and sent once it is on.
 *
 * Home builds it with its sync and calls its checks on the main thread, so the store is asked for
 * on [scope] alone, where a store may be built off the main thread.
 */
class StampedDocumentSyncer<D> internal constructor(
    /** The document's requests, each carrying the sign-in given here ([settingsDocuments]). */
    private val documents: (SignIn) -> SettingsDocumentTransport,
    private val codec: StampedDocumentCodec<D>,
    /** The store, asked for the first time a run or a check on [scope] needs it. */
    private val store: suspend () -> StampedDocumentStore<D>,
    private val tigerSyncOn: () -> Boolean,
    private val scope: CoroutineScope,
    /** Launched on [scope] when a run's [StampedDocumentStore.adopt] says something follows, with the run's sign-in. */
    private val afterAdopt: suspend (SignIn) -> Unit = {},
) : StampedDocumentSyncing {
    private val runLock = Mutex()

    /** What a run is for, and a full sync's copy of the document to start from, or null to read it. */
    private class Wanted(val signIn: SignIn, val held: DocumentCopy?)

    /** The next run, set by each call; null once a run took it. */
    private val wanted = AtomicReference<Wanted?>(null)

    @Volatile
    private var lastOutcome = SyncOutcome.SKIPPED

    private val owed = SignInBound(false)

    /** The full sync's revision at which the last run that landed read the server's copy. */
    private val settledAt = SignInBound<Long?>(null)

    override val owesRun: Boolean get() = owed.value

    override suspend fun sync(signIn: SignIn): SyncOutcome = sync(Wanted(signIn, held = null))

    private suspend fun sync(asked: Wanted): SyncOutcome {
        // One whose sign-in has ended would run as nothing, and in the place of a run wanted for the next.
        if (!tigerSyncOn() || !asked.signIn.isCurrent) return SyncOutcome.SKIPPED
        wanted.updateAndGet { waiting -> if (waiting == null || asked.signIn.isCurrent) asked else waiting }
        return runLock.withLock {
            // A run that started after this call asked has covered it.
            val next = wanted.getAndSet(null) ?: return@withLock lastOutcome
            run(next).also { lastOutcome = it }
        }
    }

    override fun requestSync(signIn: SignIn) {
        scope.launch { sync(signIn) }
    }

    /**
     * A run over the copy the snapshot carried, which costs no read, unless nothing waits to go up
     * and the last run had the server's copy at this revision. Any device's write of the document moves the account's revision, so until it moves
     * there is nothing new to read. The job is the run's, which the sync's apply report waits for
     * before it reads [owesRun]; on [scope], under [parent] when one is given ([StampedDocumentSyncs]).
     */
    override fun afterFullSync(signIn: SignIn, revision: Long, parent: Job?, documents: SettingsDocumentsSnapshot?): Job =
        scope.launch(parent ?: EmptyCoroutineContext) {
            if (!store().hasUnsentChanges && !owed.value && settledAt.value == revision) return@launch
            if (sync(Wanted(signIn, documents?.get(codec.namespace))) == SyncOutcome.SYNCED) settledAt.set(revision, signIn)
        }

    /** A run while a change waits to go up or a run is owed, as a failed read leaves nothing unsent. */
    override fun retryIfOwed(signIn: SignIn) {
        if (!tigerSyncOn()) return
        scope.launch { if (store().hasUnsentChanges || owed.value) sync(signIn) }
    }

    private suspend fun run(asked: Wanted): SyncOutcome {
        val signIn = asked.signIn
        val mayRun = { signIn.isCurrent && tigerSyncOn() && !signIn.keepsDocumentsHere }
        if (!mayRun()) return SyncOutcome.SKIPPED
        // Whether the copy is still whose it was when the run read it.
        var isTheirs = { true }
        val mayWrite = { mayRun() && isTheirs() }
        val outcome = try {
            val store = store()
            val student = store.sendsFor ?: return SyncOutcome.SKIPPED
            isTheirs = { store.sendsFor == student }
            // The store may take a while to build or load; TigerSync turned off meanwhile reads nothing.
            val synced = if (!mayWrite()) null else
                syncStampedDocument(store.toSend(), codec, documents(signIn), asked.held, mayWrite = mayWrite)
            if (synced == null || !mayWrite()) {
                SyncOutcome.SKIPPED
            } else {
                val follows = store.adopt(synced, signIn)
                owed.set(false, signIn)
                if (follows) scope.launch { afterAdopt(signIn) }
                SyncOutcome.SYNCED
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: NotSignedInException) {
            // No session with the backend to send with: the edits stay unsent, as iOS's run with no client.
            SyncOutcome.SKIPPED
        } catch (e: Exception) {
            if (!mayWrite()) {
                SyncOutcome.SKIPPED
            } else {
                owed.set(true, signIn)
                Log.w(TAG, "${codec.namespace} sync failed: ${e.logSummary()}")
                SyncOutcome.FAILED
            }
        }
        // The copy is another student's now, who gets a run of their own, from the server's copy read as them.
        return if (outcome == SyncOutcome.SKIPPED && mayRun() && !isTheirs()) run(Wanted(signIn, held = null)) else outcome
    }

    private companion object {
        const val TAG = "StampedDocumentSync"
    }
}
