package org.ntust.app.tigerduck.push

import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.sync.outbox.SendResult
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Tells the backend which build runs here, once after each update.
 *
 * The backend keeps each device's app version from its last sign-in or device registration, and
 * its minimum-version gate judges this device's signed-in requests by it. Play registers at every
 * start with its FCM token, but fdroid has no token and never does, nor does a play install whose
 * token never comes: after an update their row would keep the build that ran before. So the first
 * start of a build sends a registration of the version alone ([DeviceRequests.versionRequest]),
 * until one lands or another registration with this build's version does ([recordLanded]).
 *
 * Until then an `app_version_retired` may be the backend judging the build that ran before, so
 * [holdsRetirement] holds it back from [org.ntust.app.tigerduck.network.ApiVersionGate] while a
 * report is out, and sends one when the last did not reach the backend. Once the backend has
 * answered one, or there was none to send, a retirement is about this build. The report's own
 * request is not blocked by the gate on the backend; were it refused by it all the same, that
 * refusal is held back too, and the next one latches.
 *
 * [send] makes the request and says how it went. A sign-in, which carries the version itself,
 * does not stand for a report: a sign-in this app reports may not have reached the backend yet.
 */
internal class VersionReport(
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val build: Long,
    private val clock: () -> Long,
    private val send: suspend () -> Outcome,
) {
    enum class Outcome {
        /** The backend has this build's version. */
        LANDED,

        /** The backend answered with a refusal, not a busy or failing server. */
        REFUSED,

        /** Nothing to send it with: no account, no consent yet, the demo, or a sign-out under way. */
        UNSENT,

        /** It did not reach the backend, or found it busy or failing. */
        UNREACHED,
        ;

        companion object {
            /**
             * A report that failed with [failure], by the outbox's rule: no network, a session to
             * renew or a busy or failing server says nothing of the version the backend holds.
             */
            fun after(failure: Exception): Outcome =
                if (SendResult.afterFailure(failure) == SendResult.Refused) REFUSED else UNREACHED
        }
    }

    // This process has had the backend's answer to a report, or had none to send: an
    // app_version_retired from now on is about this build.
    @Volatile
    private var settled = false

    private val sending = AtomicBoolean(false)

    // When this build's version reached the backend in this process, on [clock]; null before.
    @Volatile
    private var landedAt: Long? = null

    // The report on its way, if any.
    @Volatile
    private var job: Job? = null

    private val isDue: Boolean get() = prefs.getLong(KEY_BUILD, NONE) != build

    /** Sends this build's version, unless the backend has it or a report is on its way. */
    fun reportIfDue() {
        if (isDue) start()
    }

    /**
     * A registration of this device that carried this build's version has landed. The first one
     * of a build not reported before sets when it did, the cutoff [holdsRetirement] reads; a build
     * the backend had before this process has none, and a later one moves nothing.
     */
    @Synchronized
    fun recordLanded() {
        // Before the record, so a thread that finds the record finds the time too.
        if (isDue) landedAt = clock()
        prefs.edit().putLong(KEY_BUILD, build).apply()
    }

    /**
     * Whether an `app_version_retired` to a request sent at [sentAt] ([clock]'s time) may judge
     * the build that ran before: true for a request sent before this build's version landed in
     * this process, while a report is out, and after one that did not reach the backend, which this
     * sends again. Called from the HTTP client's threads, so it never waits.
     */
    fun holdsRetirement(sentAt: Long): Boolean {
        if (isDue && !settled) {
            start()
            return true
        }
        // Read after the record or settled, which the report writes after the time: a request
        // sent before this build's version reached the backend in this process was judged by the
        // build before.
        return landedAt?.let { sentAt - it < 0 } == true
    }

    /**
     * Waits until the report on its way, if any, is answered. A sign-out's DELETE goes after it
     * ([DepartingDeviceUnregister.awaitBeforeSending]): one that reached the backend first would
     * see the report's upsert bring the row back.
     */
    suspend fun awaitAnswered() {
        job?.join()
    }

    private fun start() {
        if (!sending.compareAndSet(false, true)) return
        // Set before it runs, so a sign-out that finds it sending also finds the job to wait for.
        val report = scope.launch(start = CoroutineStart.LAZY) {
            try {
                when (send()) {
                    Outcome.LANDED -> {
                        recordLanded()
                        settled = true
                    }
                    Outcome.REFUSED, Outcome.UNSENT -> settled = true
                    Outcome.UNREACHED -> Unit
                }
            } finally {
                sending.set(false)
            }
        }
        job = report
        report.start()
    }

    private companion object {
        const val KEY_BUILD = "reported_build"
        const val NONE = -1L
    }
}
