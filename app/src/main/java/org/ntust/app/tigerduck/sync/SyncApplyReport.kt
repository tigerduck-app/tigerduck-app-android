package org.ntust.app.tigerduck.sync

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.push.SyncApiClient
import org.ntust.app.tigerduck.push.UnreadableSyncAnswerException
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInBound
import org.ntust.app.tigerduck.util.logSummary
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether this device applied a sync answer it read, which the portal's Student page lists
 * (`POST /v4/sync/applied`), as iOS's `SyncApplyReport` (tigerduck-app#1075), with its codes, so
 * the portal groups both apps: `decode` for an answer that could not be read, `apply` for one read
 * and not applied, `settings` for a snapshot whose club subscriptions or notification settings
 * were not taken. A failure before an answer was read, or a lost connection, sends nothing: the
 * next sync retries it.
 *
 * Nothing waits on it: the reports go on [scope], one POST at a time in the order they were made,
 * as nothing on the wire orders them: a `decode` whose POST stalls, and the full sync that then
 * recovered, reach the backend in that order. One still waiting when a newer one of its sign-in is
 * made is dropped for it, and one whose sign-in has ended is not sent. One refused (400
 * `device_id_required`, 429 `too_many_sync_reports`) or lost is dropped, never sent again. The
 * same result again within [REPEAT_AFTER_MS] of the last one made under the sign-in is not sent,
 * as the backend takes 30 reports a device an hour. Only under a sign-in that stands, and so never
 * for the demo, which never has a session with the backend to sync or report with.
 */
@Singleton
class SyncApplyReport internal constructor(
    /** Sends one report under the sign-in: [code] null for applied, else why not. */
    private val post: suspend (code: String?, signIn: SignIn) -> Unit,
    private val scope: CoroutineScope,
    /** A clock that never steps back, in milliseconds. */
    private val now: () -> Long,
) {
    @Inject constructor(client: SyncApiClient, @ApplicationScope scope: CoroutineScope) :
        this(client::reportApplied, scope, SystemClock::elapsedRealtime)

    private class Sent(val code: String?, val at: Long)

    private class Report(val code: String?, val signIn: SignIn, val place: Long)

    /**
     * A snapshot's place among the reports, taken as its pass lands ([reserve]), so a newer pass
     * that fails before the snapshot's settings settle is reported after it, and stands.
     */
    class Place internal constructor(internal val signIn: SignIn, internal val at: Long)

    private val lock = Any()
    private val lastSent = SignInBound<Sent?>(null)

    // Under [lock]: the reports made and not yet sent, oldest first, and whether a sender runs.
    private val waiting = ArrayDeque<Report>()
    private var sending = false

    // Under [lock]: the place of the last report made, of any sign-in, and of the sign-in's own. A
    // report takes its place when its answer is done with, so one that waits for its settings is
    // not sent over a newer one made meanwhile.
    private var made = 0L
    private val lastMade = SignInBound(0L)

    /** The answer was applied: a feed whose watermark moved, or a snapshot whose settings were taken. */
    fun applied(signIn: SignIn) = send(null, signIn)

    /** The answer failed with [error]; [afterRead] when it was read before that. See [code]. */
    fun failed(error: Exception, afterRead: Boolean, signIn: SignIn) {
        code(error, afterRead)?.let { send(it, signIn) }
    }

    /**
     * A snapshot applied, which counts once the settings after it settle: [taken] waits for the
     * club document's run and the notification settings pull, and says whether both were taken.
     * [place] is the one [reserve] took as the pass landed.
     */
    fun afterSettings(place: Place?, taken: suspend () -> Boolean) {
        if (place == null || !place.signIn.isCurrent) return
        scope.launch { send(if (taken()) null else SETTINGS, place.signIn, place.at) }
    }

    /** A snapshot's place, taken as its pass lands, before the next pass can start; null signed out. */
    fun reserve(signIn: SignIn): Place? =
        if (!signIn.isCurrent) null else synchronized(lock) { Place(signIn, takePlace(signIn)) }

    /** The next place in the order the reports are made, now the sign-in's last. Under [lock]. */
    private fun takePlace(signIn: SignIn): Long = (++made).also { lastMade.set(it, signIn) }

    /** Sends [code] at [place], or at the next place; a report made after [place] stands over it. */
    private fun send(code: String?, signIn: SignIn, place: Long? = null) {
        val at = now()
        val startsSender = synchronized(lock) {
            val mine = place ?: takePlace(signIn)
            if (signIn.isCurrent && mine >= lastMade.value) {
                if (!repeats(lastSent.value, code, at)) {
                    lastSent.set(Sent(code, at), signIn)
                    waiting.removeAll { it.signIn === signIn }
                    waiting.addLast(Report(code, signIn, mine))
                } else {
                    // Held as the same result again: one of it still waiting is that latest result.
                    for (i in waiting.indices) {
                        val held = waiting[i]
                        if (held.signIn === signIn && held.code == code) waiting[i] = Report(code, signIn, mine)
                    }
                }
            }
            // Also for a report not sent: one a cancelled sender left waiting goes now.
            if (waiting.isEmpty() || sending) false else true.also { sending = true }
        }
        if (startsSender) scope.launch { sendWaiting() }
    }

    /** The one sender: the waiting reports, one POST at a time, until none waits. */
    private suspend fun sendWaiting() {
        var drained = false
        try {
            while (true) {
                val next = synchronized(lock) {
                    waiting.removeFirstOrNull().also { if (it == null) sending = false }
                }
                if (next == null) {
                    drained = true
                    return
                }
                // A report made after this one, not sent yet (a snapshot still settling), stands over it.
                val stands = synchronized(lock) { next.signIn.isCurrent && next.place >= lastMade.value }
                if (stands) postOne(next)
            }
        } finally {
            // Cancelled: the next report starts a sender of its own.
            if (!drained) synchronized(lock) { sending = false }
        }
    }

    private suspend fun postOne(report: Report) {
        try {
            post(report.code, report.signIn)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i(TAG, "[sync] apply report not sent: ${e.logSummary()}")
        }
    }

    companion object {
        /** The backend keeps every report and takes 30 from a device an hour. */
        const val REPEAT_AFTER_MS = 10 * 60 * 1000L

        private const val TAG = "SyncApplyReport"
        private const val SETTINGS = "settings"

        /** Why an answer was not applied; null for a failure before one was read and for a lost connection. */
        fun code(error: Exception, afterRead: Boolean): String? = when {
            error is UnreadableSyncAnswerException -> "decode"
            afterRead && error !is IOException -> "apply"
            else -> null
        }

        private fun repeats(last: Sent?, code: String?, at: Long): Boolean =
            last != null && last.code == code && at - last.at < REPEAT_AFTER_MS
    }
}
