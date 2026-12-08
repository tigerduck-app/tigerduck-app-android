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
 * Nothing waits on it: each report goes on [scope], and one refused (400 `device_id_required`,
 * 429 `too_many_sync_reports`) or lost is dropped, never sent again. The same result again within
 * [REPEAT_AFTER_MS] of the last one sent under the sign-in is not sent, as the backend takes 30
 * reports a device an hour. Only under a sign-in that stands, and so never for the demo, which
 * never has a session with the backend to sync or report with.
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

    private val lock = Any()
    private val lastSent = SignInBound<Sent?>(null)

    /** The answer was applied: a feed whose watermark moved, or a snapshot whose settings were taken. */
    fun applied(signIn: SignIn) = send(null, signIn)

    /** The answer failed with [error]; [afterRead] when it was read before that. See [code]. */
    fun failed(error: Exception, afterRead: Boolean, signIn: SignIn) {
        code(error, afterRead)?.let { send(it, signIn) }
    }

    /**
     * A snapshot applied, which counts once the settings after it settle: [taken] waits for the
     * club document's run and the notification settings pull, and says whether both were taken.
     */
    fun afterSettings(signIn: SignIn, taken: suspend () -> Boolean) {
        if (!signIn.isCurrent) return
        scope.launch { send(if (taken()) null else SETTINGS, signIn) }
    }

    private fun send(code: String?, signIn: SignIn) {
        val at = now()
        synchronized(lock) {
            if (!signIn.isCurrent || repeats(lastSent.value, code, at)) return
            lastSent.set(Sent(code, at), signIn)
        }
        scope.launch {
            try {
                post(code, signIn)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i(TAG, "[sync] apply report not sent: ${e.logSummary()}")
            }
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
