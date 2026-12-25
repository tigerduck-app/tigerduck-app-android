package org.ntust.app.tigerduck.mail.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MailErrors
import org.ntust.app.tigerduck.mail.MarkLedger
import org.ntust.app.tigerduck.mail.PendingSeenDrops
import org.ntust.app.tigerduck.mail.PendingSeenQueue
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.imap.MailSessionFactory
import org.ntust.app.tigerduck.mail.model.FolderStatus
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.mail.notify.MailNotifier
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.store.MailStateStore
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.shared.account.SignIn
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

enum class CheckSource { FOREGROUND, ALARM, WORKER }

sealed interface CheckOutcome {
    data object NotSignedIn : CheckOutcome
    data object Disabled : CheckOutcome
    data object Throttled : CheckOutcome
    data object Busy : CheckOutcome
    data object Demo : CheckOutcome
    data object NoChange : CheckOutcome
    data class Baseline(val uidNext: Long) : CheckOutcome
    data class NewMail(val notified: Int) : CheckOutcome
    data class Failed(val error: MailError) : CheckOutcome
}

fun interface MailClock {
    fun now(): Long
}

/**
 * The new-mail check (spec §8.5), shared by every trigger. One at a time:
 * a check that finds another running returns [CheckOutcome.Busy] at once.
 * Opens its own short-lived connection.
 */
@OptIn(StartsAccountWork::class)
@Singleton
class MailChecker @Inject constructor(
    private val account: MailAccount,
    private val state: MailStateStore,
    private val sessions: MailSessionFactory,
    private val notifier: MailNotifier,
    private val cache: MailCache,
    /** Where what the server refuses of the queue is read back; none in a test that is not about it. */
    private val repository: dagger.Lazy<SchoolMailRepository>? = null,
    private val clock: MailClock,
) {
    private val mutex = Mutex()

    // Held around each read-and-write of the inbox marker: a check's and the list's.
    private val markerLock = Any()

    // The demo has no server: nothing here may open a socket, or date or mark anything of its.
    private val demo: Boolean get() = account.isDemo

    /** The read changes made on the phone that the server has yet to take (#840). */
    private val pending = PendingSeenQueue(state)

    // When the check under way began, before it asked the server anything: a mail read on the phone
    // since stands over what the server said of it ([MarkLedger]). One check runs at a time ([mutex]).
    @Volatile private var readSince = 0L

    suspend fun check(source: CheckSource): CheckOutcome {
        // Before anything is dated: the first check once requests go out again is not throttled.
        if (RequestStop.isStopped) return CheckOutcome.Failed(MailError.Network())
        val signIn = account.currentSignIn
        val outcome = if (!mutex.tryLock()) {
            CheckOutcome.Busy
        } else {
            try {
                MarkLedger.reading { since ->
                    readSince = since
                    run(source)
                }
            } finally {
                mutex.unlock()
            }
        }
        // The inbox answered, whatever it held -- unless the account it answered has signed out
        // since, and the date would land in the state its sign-out just cleared.
        val reached = outcome is CheckOutcome.Baseline || outcome is CheckOutcome.NoChange || outcome is CheckOutcome.NewMail
        if (reached) state.setFetchedAtIf(INBOX, clock.now()) { signIn.isCurrent }
        // The app opened, and the check had nothing of its own to ask: the marks go all the same.
        if (source == CheckSource.FOREGROUND && (outcome is CheckOutcome.Disabled || outcome is CheckOutcome.Throttled)) sendPendingAlone()
        return outcome
    }

    /** What is queued, on the mail screens' connection. One that fails stays queued, with the run that sends it still asked for. */
    private suspend fun sendPendingAlone() {
        try {
            if (withContext(Dispatchers.IO) { state.pendingSeen().isNotEmpty() }) repository?.get()?.sendPendingSeen()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // See above.
        }
    }

    /**
     * When [folder] (a server name) last answered this account, epoch ms, or 0: a check that
     * reached the inbox, or the list page reading the folder ([noteFetchedByPage]). What the
     * School Mail page's "Last synced" row dates, for the folder on screen; cleared with the rest
     * of the mail state at sign-out.
     */
    fun fetchedAt(folder: String): Long = state.fetchedAt(folder)

    /**
     * The list page read [folder] from the server, for the account at [signIn] when it asked; says
     * whether that dated it. Not the demo mailbox, which has no server: like every other page on the demo account, it
     * was never synced. Nor for an account that has left since -- a sign-out, or another sign-in,
     * even the same student's: the fetch was the sign-in before's, and would date folders nothing
     * was fetched for. Asked under the store's lock, which the sign-out's clear takes too
     * ([MailStateStore.setFetchedAtIf]), so a date it allows goes with that clear.
     */
    fun noteFetchedByPage(folder: String, signIn: SignIn): Boolean {
        if (demo) return false
        return state.setFetchedAtIf(folder, clock.now()) { signIn.isCurrent }
    }

    /**
     * The list page showed the inbox up to [status]; those mails must never notify later. For the
     * account at [signIn] when the page asked: a status that lands after its sign-out says
     * nothing about the next account's inbox, and must not move its marker. Nor does the demo's
     * status, which is no server's and would stand in the marker of a real account stored under
     * the demo: mail that came meanwhile would never notify.
     */
    fun noteSeenByPage(status: FolderStatus, signIn: SignIn) = synchronized(markerLock) {
        if (demo || !signIn.isCurrent) return@synchronized
        if (status.uidValidity != state.inboxUidValidity) {
            state.inboxUidValidity = status.uidValidity
            state.inboxSeenUidNext = status.uidNext
        } else if (status.uidNext > state.inboxSeenUidNext) {
            state.inboxSeenUidNext = status.uidNext
        }
    }

    private suspend fun run(source: CheckSource): CheckOutcome = withContext(Dispatchers.IO) {
        // The account with its sign-in, read together: a sign-out or a sign-in from here on,
        // even the same student's again, makes this check's results the sign-in before's.
        val signedIn = account.snapshot() ?: return@withContext CheckOutcome.NotSignedIn
        val signIn = signedIn.signIn
        val owner = signedIn.credentials.address.lowercase()
        if (state.authFailed || !state.notificationsEnabled) return@withContext CheckOutcome.Disabled
        if (source == CheckSource.FOREGROUND) {
            val now = clock.now()
            if (now - state.lastForegroundCheckAt < FOREGROUND_THROTTLE_MS) return@withContext CheckOutcome.Throttled
            state.lastForegroundCheckAt = now
        }
        if (demo) return@withContext CheckOutcome.Demo
        // The state, the cache and the notifications belong to whoever is signed in now. A check that outlives its
        // account writes, files and posts nothing more, so it asks again right before each of those. Nor does it log
        // in with a password another login was refused with meanwhile (spec §7.4).
        val stillSignedIn = { signIn.isCurrent }
        try {
            openSendingPending(signedIn) { stillSignedIn() && !state.authFailed }.use { session ->
                val status = session.status(INBOX)
                val marker = synchronized(markerLock) {
                    if (!stillSignedIn()) return@withContext CheckOutcome.NotSignedIn
                    val stored = state.inboxSeenUidNext
                    if (status.uidValidity != state.inboxUidValidity || stored <= 0) {
                        state.inboxUidValidity = status.uidValidity
                        state.inboxSeenUidNext = status.uidNext
                        return@withContext CheckOutcome.Baseline(status.uidNext)
                    }
                    stored
                }
                if (status.uidNext <= marker) return@withContext CheckOutcome.NoChange
                val fresh = session.fetchSince(INBOX, marker).filter { it.uid >= marker }
                // Max fetched UID + 1, not STATUS's UIDNEXT: mail that arrived between
                // the two commands is then neither skipped nor notified twice.
                val advanced = fresh.maxOfOrNull { it.uid + 1 } ?: status.uidNext
                // Muted mail (quiet hours, mute rules) is passed over like a notified one: the
                // marker below moves past it, so it never notifies later, and the summary
                // notification leaves it out of its count.
                val toNotify = notifiable(fresh, owner, status.uidValidity)
                // Posted after the sign-out, the departing student's sender and subject would
                // stay on the lock screen.
                if (!stillSignedIn()) return@withContext CheckOutcome.NotSignedIn
                if (toNotify.isNotEmpty()) {
                    notifier.postNewMail(INBOX, toNotify)
                    // A sign-out during the post may have run its cleanup before it landed.
                    if (!stillSignedIn()) {
                        notifier.cancelPosted(toNotify)
                        return@withContext CheckOutcome.NotSignedIn
                    }
                }
                // Spec §8.5 order: notify, then advance -- and never backwards. The page
                // poll's noteSeenByPage can move the marker further while this check runs;
                // overwriting it would re-notify mail the list has already shown. It can also
                // adopt a new UIDVALIDITY, whose marker this check's UIDs say nothing about.
                synchronized(markerLock) {
                    if (stillSignedIn() && state.inboxUidValidity == status.uidValidity) {
                        state.inboxSeenUidNext = maxOf(state.inboxSeenUidNext, advanced)
                    }
                }
                // Last, and deliberately after the marker. Warming bodies is a convenience the
                // check's real job does not depend on, and it is the slowest thing here -- up to
                // five fetches on a connection that may be on a train. Run before the advance, a
                // process death anywhere in it would leave the marker where it was and notify
                // every one of these mails again on the next check.
                prefetchBodies(session, status.uidValidity, toNotify, stillSignedIn)
                CheckOutcome.NewMail(toNotify.size)
            }
        } catch (e: CancellationException) {
            // Never on to classify, which has no case for one: the check would end as Failed:Protocol before
            // the surrounding withContext rethrew it.
            throw e
        } catch (e: Exception) {
            // A rejection of an account that has signed out would stop the next one's checks.
            if (!stillSignedIn()) return@withContext CheckOutcome.NotSignedIn
            val error = MailErrors.classify(e)
            if (error is MailError.Abandoned && state.authFailed) return@withContext CheckOutcome.Disabled
            if (error is MailError.AuthFailed) {
                // Asked again in the same step as the mark: a sign-in since is the server's
                // answer to a password it took.
                if (!account.onAuthFailure(signIn)) return@withContext CheckOutcome.NotSignedIn
                notifier.postAuthFailure()
            }
            CheckOutcome.Failed(error)
        }
    }

    /**
     * The check's connection, the read changes queued on the phone sent on it first: a mail read here
     * offline is read on the server by the time it is fetched. A STORE that cuts it off costs a fresh
     * one, without them: the check goes on, as any request behind the marks ([sendingMarksFirst]).
     * [mayLogIn] is asked right before the password goes, for either: another login can be refused it meanwhile.
     */
    private suspend fun openSendingPending(signedIn: MailAccount.Snapshot, mayLogIn: () -> Boolean): MailSession {
        val session = sessions.open(signedIn.credentials, mayLogIn)
        val logins = session.logins
        try {
            sendPending(session, signedIn)
            return session
        } catch (e: Exception) {
            val _ = runCatching { session.close() }
            if (e !is MailError.Network || session.logins != logins) throw e
        }
        return sessions.open(signedIn.credentials, mayLogIn)
    }

    /**
     * The read changes queued on the phone, sent on the check's own connection before it reads the
     * inbox, as Thunderbird runs its pending commands before a sync (#840); what the server could
     * not take is read back by the repository, as its own sends' is. Not waiting for another
     * connection that is sending them.
     */
    private suspend fun sendPending(session: MailSession, signedIn: MailAccount.Snapshot) {
        val drops = PendingSeenDrops()
        try {
            pending.sendOn(session, signedIn.credentials.address.lowercase(), signedIn.clears, drops, waits = false)
        } finally {
            // What was dropped before a later part failed too, as the repository's sends do.
            if (!drops.isEmpty) withContext(NonCancellable) { repository?.get()?.settlePendingSeen(signedIn, drops) }
        }
    }

    /**
     * Of [fresh], what notifies: unread -- as the phone has it, where a change made there has not
     * gone out yet, or went out since the check began -- not flagged `\Deleted`, and not muted, judged by when it arrived, or by now
     * where the server gave no INTERNALDATE.
     */
    private fun notifiable(fresh: List<MailSummary>, owner: String, uidValidity: Long): List<MailSummary> {
        val mute = state.muteSettings
        val checkedAt = Instant.ofEpochMilli(clock.now())
        val asOnThePhone = MarkLedger.overlay(readSince, owner, INBOX, uidValidity, pending.overlay({ owner }, INBOX, uidValidity, fresh))
        return asOnThePhone.filter {
            !it.flags.seen && !it.flags.deleted && !mute.mutes(it, it.receivedAt ?: checkedAt)
        }
    }

    /**
     * Pulls the newest arrivals' bodies down on the connection this check already has open, so
     * tapping the notification opens a mail that is already there rather than a spinner.
     *
     * Bounded to [BODY_PREFETCH_LIMIT]: a burst of mail must not turn a check that should take a
     * second into a long one, and the alarm that scheduled it is not a good place to be slow.
     * Newest first, because that is the one the notification is about.
     *
     * Never throws. This is a convenience on top of a check whose real job -- notifying, and
     * moving the marker -- has already succeeded by the time it runs; a body that will not come
     * down means only that opening that mail is as slow as it used to be.
     */
    private fun prefetchBodies(
        session: MailSession,
        uidValidity: Long,
        arrivals: List<MailSummary>,
        stillSignedIn: () -> Boolean,
    ) {
        arrivals.sortedByDescending { it.uid }.take(BODY_PREFETCH_LIMIT).forEach { summary ->
            // Filed after the sign-out emptied the cache, the departing student's mail would
            // stay on disk for whoever signs in next.
            if (!stillSignedIn()) return
            try {
                val body = session.fetchBody(INBOX, summary.uid)
                // Asked under the cache's lock, which the sign-out's clear takes too.
                if (!cache.saveBodyIf(INBOX, summary.uid, uidValidity, body, stillSignedIn)) return
            } catch (e: CancellationException) {
                // Not runCatching: that catches Throwable, so a cancellation would be swallowed
                // here and the loop would carry on fetching for a check nobody is waiting for.
                // The same rule SchoolMailListViewModel's two prefetches follow.
                throw e
            } catch (e: Exception) {
                // Silent by design (see the doc above).
            }
        }
    }

    private companion object {
        const val INBOX = "INBOX"
        const val FOREGROUND_THROTTLE_MS = 60_000L
        const val BODY_PREFETCH_LIMIT = 5
    }
}
