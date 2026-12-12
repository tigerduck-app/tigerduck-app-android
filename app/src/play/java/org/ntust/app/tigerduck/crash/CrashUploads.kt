package org.ntust.app.tigerduck.crash

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.logSummary

/** The two uploads, each answering with the HTTP status; a failure to get one throws. */
internal interface CrashSender {
    /** `POST crashes` with [signIn]'s session. */
    suspend fun signedIn(reports: List<CrashReport>, signIn: SignIn): Int

    /** `POST crashes/anonymous` with the device's id and the secret its anonymous registration bound. */
    suspend fun anonymous(deviceId: String, secret: String, reports: List<CrashReport>): Int
}

/**
 * Sends the reports kept on the phone, as iOS's `CrashReportUploads`. Nothing before onboarding,
 * which includes the privacy page, is done ([onboarded]). With a backend session ([signedIn]) they
 * go with it, each naming the account of the launch that crashed, which the backend keeps only
 * when it is the session's own. Signed out they go with the device's anonymous registration and
 * name no account, and not at all while there is no secret it could have bound ([storedSecret]).
 * A report that names an account goes only with a session: one left from before a sign-out, which
 * a moment later drops it, never leaves with the device's secret.
 *
 * A report leaves the phone once the backend took it, or refused it for good: only a body it cannot
 * read (413, 422). A device without its secret bound yet (403), without its row (404) or without a
 * device (400), a busy backend and no network keep them for the next send. One send at a time; a
 * second while one is out sends nothing, and reports kept during one go in its next upload.
 *
 * A store it cannot read or write, as on a full disk, ends the send with the reports kept for the
 * next one: a send of crash reports never crashes the app.
 */
internal class CrashUploads(
    private val store: PendingCrashReports,
    private val sender: CrashSender,
    private val onboarded: () -> Boolean,
    private val signedIn: () -> Boolean,
    private val deviceId: () -> String,
    private val storedSecret: () -> String?,
) {
    private val sending = Mutex()

    /** Sends what waits, with [signIn]'s session when there is one. */
    suspend fun send(signIn: SignIn) {
        if (!onboarded() || !sending.tryLock()) return
        try {
            withContext(Dispatchers.IO) {
                val tried = HashSet<String>()
                while (true) {
                    val pending = stored { store.pending() } ?: break
                    if (pending.all { it.id in tried }) break
                    tried += pending.map { it.id }
                    upload(pending, signIn)
                }
            }
        } finally {
            sending.unlock()
        }
    }

    private suspend fun upload(pending: List<CrashReport>, signIn: SignIn) {
        // A session that cannot be read now is tried again at the next send.
        val session = runCatching(signedIn).getOrElse { return }
        val reports = if (session) pending else pending.filter { it.userId == null }
        if (reports.isEmpty()) return
        val status = try {
            if (session) {
                sender.signedIn(reports, signIn)
            } else {
                val secret = storedSecret() ?: return
                sender.anonymous(deviceId(), secret, reports)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "crash reports not sent: ${e.logSummary()}")
            return
        }
        if (status in 200..299 || status == HTTP_TOO_LARGE || status == HTTP_UNREADABLE) {
            // Not forgotten, they stay waiting, and the next send sends them again.
            stored { store.remove(reports.mapTo(HashSet()) { it.id }) }
        } else {
            Log.i(TAG, "crash reports kept after HTTP $status")
        }
    }

    /** [block], a read or write of the store; null, logged, when it fails, as on a full disk. */
    private inline fun <T> stored(block: () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "crash report store failed: ${e.logSummary()}")
            null
        }

    private companion object {
        const val TAG = "CrashUploads"
        const val HTTP_TOO_LARGE = 413
        const val HTTP_UNREADABLE = 422
    }
}
