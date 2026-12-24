// A request that failed for a moment, asked again before its source turns red (#882).
//
// Never after a sign-in that sent the stored school password (PasswordSentFailure), never under
// the demo, whose requests are refused as offline. A server that fails by timing out turns red
// only after four timeouts and the 9 s of waits between them, a trade-off accepted with iOS.
//
// One red dot used to follow one failed request, even with nothing wrong that a second try would
// not have got past, and the next refresh took it away again. Now a request that fails
// transiently (isTransientFailure) is asked again after 1 s, 3 s and 5 s, and its source is
// recorded failed only once the last of those fails. Until then the source counts as loading, so
// its dot shows the spinner. A failure that is an answer — a refused password, a session to sign
// in to again, any 4xx — is recorded at once and never asked again: that would send the stored
// password or token to the school again, which can lock the account or bring up a CAPTCHA.
//
// The retry wraps one source's request, never a page's whole refresh, and its caller records the
// source's status once, from what comes back. As iOS (feat/status-dot-retry).

package org.ntust.app.tigerduck.ui.component

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import org.ntust.app.tigerduck.auth.PasswordSentFailure
import org.ntust.app.tigerduck.auth.passwordAttempt
import org.ntust.app.tigerduck.network.isCancellation
import org.ntust.app.tigerduck.network.isTransientFailure
import org.ntust.app.tigerduck.network.retryAfterMs
import org.ntust.app.tigerduck.shared.RequestStop
import java.util.concurrent.atomic.AtomicBoolean

/** The waits before each retry: the fourth attempt is the last. */
internal val RETRY_DELAYS_MS = listOf(1_000L, 3_000L, 5_000L)

/**
 * The wait before asking again: [heldMs], what the server's `Retry-After` asked, which nothing
 * shortens, then [restMs], the rest of the schedule's own wait, which a pull to refresh ends.
 */
internal class RetryWait(val heldMs: Long, val restMs: Long)

/**
 * The wait before asking again after [error], [wait] by the schedule: the server's `Retry-After` is
 * honored, never asked again sooner, not even on a pull, and one that asks for longer than the
 * schedule's longest wait ends the retries, null, rather than spin the dot that long (#928).
 */
internal fun retryWait(wait: Long, error: Throwable): RetryWait? {
    val asked = retryAfterMs(error) ?: return RetryWait(heldMs = 0, restMs = wait)
    return if (asked > RETRY_DELAYS_MS.last()) null else RetryWait(heldMs = asked, restMs = (wait - asked).coerceAtLeast(0))
}

/**
 * The waits between retries, which a refresh the user asks for ends: every retry waiting then runs
 * at once, rather than beside a second request the refresh would start. [TigerPullToRefresh]'s
 * release calls [hurry].
 */
object RetryWaits {
    private val hurries = MutableStateFlow(0L)

    fun hurry() = hurries.update { it + 1 }

    /** Waits [ms], or until [hurry] is called or requests are stopped, whichever is first. */
    suspend fun await(ms: Long) {
        val seen = hurries.value
        withTimeoutOrNull(ms) { merge(hurries.filter { it != seen }, RequestStop.stopped.filter { it }).first() }
    }
}

/**
 * [request], asked again after each of [RETRY_DELAYS_MS] while it fails transiently, and the last
 * attempt's answer or failure. [source] counts as retrying from the first failure until the last
 * attempt ends ([ServerStatusTracker.retrying]); the caller records its status from what this
 * returns or throws. A cancellation goes straight through: it is no failure.
 *
 * [mayAsk] is asked as each wait ends, with the failure so far: false lets that turn go by with
 * nothing sent, as while there is no network, and throwing the failure ends the retries, as once
 * the page or the account that asked has gone.
 */
suspend fun <T> retryingTransient(
    source: ServerKind? = null,
    mayAsk: suspend (failure: Exception) -> Boolean = { true },
    request: suspend () -> T,
): T {
    var retrying = false
    var failure: Exception? = null
    try {
        // The first attempt, then one as each wait ends. An attempt the stored password went out in
        // fails final, whatever fails (#882): it says so in its failure (PasswordSentFailure).
        for (turn in 0..RETRY_DELAYS_MS.size) {
            if (failure == null || mayAsk(failure)) {
                try {
                    return passwordAttempt { request() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e
                }
            }
            val wait = RETRY_DELAYS_MS.getOrNull(turn) ?: break
            // Nor does the demo ever wait.
            if (!isTransientFailure(failure) || !ServerStatusTracker.mayWait) throw failure
            val next = retryWait(wait, failure) ?: throw failure
            if (source != null && !retrying) {
                retrying = true
                ServerStatusTracker.retryStarted(source)
            }
            // The server's own wait first, which a pull does not end, then the schedule's.
            delay(next.heldMs)
            RetryWaits.await(next.restMs)
            // Requests were stopped meanwhile: the next one would only be called off.
            if (RequestStop.isStopped) throw failure
        }
        throw checkNotNull(failure)
    } finally {
        if (retrying) source?.let(ServerStatusTracker::retryEnded)
    }
}

/**
 * [retryingTransient] for a page that shows its failure itself, no source's dot (#884): asked again
 * only with a network ([isOnline]) and while the page [isWanted] it. The failure comes as it was
 * met, one after the stored password went out too, for the page to say what it was.
 */
suspend fun <T> retryingForPage(isOnline: suspend () -> Boolean, isWanted: () -> Boolean, request: suspend () -> T): T =
    try {
        retryingTransient(
            mayAsk = { failure ->
                val online = isOnline()
                // Asked after the look for a network, which takes a while itself.
                if (!isWanted()) throw failure
                online
            },
            request = request,
        )
    } catch (e: PasswordSentFailure) {
        throw e.cause
    }

/**
 * [retryingTransient], or null once the last attempt failed, which [failed] hears first, to record
 * and log. A cancellation goes straight through, and a call cancelled underneath it
 * ([isCancellation]) is null with nothing recorded: neither is a failure (#928).
 */
suspend fun <T : Any> retryingOrNull(source: ServerKind, failed: (Exception) -> Unit, request: suspend () -> T): T? =
    try {
        retryingTransient(source, request = request)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (!isCancellation(e)) failed(e)
        null
    }

/**
 * The no-network check a refresh makes before it asks anything, looked at again after each of
 * [RETRY_DELAYS_MS] as a failed request is: a network coming back a moment later is not reported
 * as missing. One check waits at a time per page; see [online].
 */
class NetworkWait(private val now: () -> Long = { System.nanoTime() / 1_000_000 }, private val isOnline: suspend () -> Boolean) {
    private val waiting = AtomicBoolean(false)

    /**
     * True once the device is online, false when it still is not after the last wait, and null
     * when this page's check is already waiting: that one goes on (a pull has just ended its wait)
     * and this caller adds nothing. [sources] count as retrying while it waits, so their dots spin
     * on a page that shows no load of its own yet.
     */
    suspend fun online(sources: List<ServerKind> = emptyList()): Boolean? {
        // How long the looks took, a probe each, which comes off the waits: 12 s in all at most, not 21.
        var spent = 0L
        suspend fun look(): Boolean {
            val from = now()
            return isOnline().also { spent += now() - from }
        }
        if (look()) return true
        if (!ServerStatusTracker.mayWait) return false // The demo never waits.
        if (!waiting.compareAndSet(false, true)) return null
        sources.forEach(ServerStatusTracker::retryStarted)
        try {
            for (wait in RETRY_DELAYS_MS) {
                val off = minOf(spent, wait)
                spent -= off
                RetryWaits.await(wait - off)
                if (!ServerStatusTracker.mayWait) return false
                if (look()) return true
            }
            return false
        } finally {
            sources.forEach(ServerStatusTracker::retryEnded)
            waiting.set(false)
        }
    }
}
