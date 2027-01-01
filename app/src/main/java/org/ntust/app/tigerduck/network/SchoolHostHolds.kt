package org.ntust.app.tigerduck.network

import android.os.SystemClock
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException

private const val TOO_MANY_REQUESTS = 429

/**
 * The school's servers that answered 429, each left alone until its wait is over: nothing more goes
 * to it from any page, widget or background run, and a pull does not shorten the wait (#1052). The
 * wait is its `Retry-After`, or else a minute, twice as long with each further 429 up to
 * [LONGEST_UNASKED_MS]. Other servers are not affected. As iOS's `SchoolHostPauses`
 * (tigerduck-app#1369). In memory: a start of the app asks anew.
 */
class SchoolHostHolds(
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
    private val isSchool: (host: String) -> Boolean = { it == "ntust.edu.tw" || it.endsWith(".ntust.edu.tw") },
) {
    private class Hold(val waitMs: Long, val untilMs: Long)

    private val holds = HashMap<String, Hold>()

    /** How long [host] is still to be left alone, or null. */
    @Synchronized
    fun leftMs(host: String): Long? = holds[host]?.let { it.untilMs - nowMs() }?.takeIf { it > 0 }

    @Synchronized
    internal fun note(host: String, code: Int, retryAfterMs: Long?) {
        if (!isSchool(host)) return
        val now = nowMs()
        val earlier = holds[host]
        val isHeld = earlier != null && earlier.untilMs > now
        if (code != TOO_MANY_REQUESTS) {
            // The answer to a request sent before the 429 does not end the wait.
            if (!isHeld) holds -= host
            return
        }
        val asked = retryAfterMs?.takeIf { it > 0 }?.coerceAtMost(LONGEST_ASKED_MS)
        // Further 429s of requests already out say nothing new.
        if (isHeld && asked == null) return
        val wait = asked ?: earlier?.let { (it.waitMs * 2).coerceAtMost(LONGEST_UNASKED_MS) } ?: FIRST_MS
        if (earlier != null && earlier.untilMs >= now + wait) return
        holds[host] = Hold(wait, now + wait)
    }

    /**
     * Refuses a request to a held server, and reads each answer. Installed twice: in front, where
     * a refused request opens no connection, and at each exchange, which alone sees a redirect.
     */
    val interceptor = Interceptor { chain ->
        val host = chain.request().url.host
        leftMs(host)?.let { throw SchoolHostHeldException(host, it) }
        chain.proceed(chain.request()).also(::note)
    }

    private fun note(answer: Response) = note(answer.request.url.host, answer.code, answer.retryAfterMs())

    companion object {
        /** The app's own, which every client to the school shares. */
        val shared = SchoolHostHolds()

        const val FIRST_MS = 60_000L
        const val LONGEST_UNASKED_MS = 15 * 60_000L
        private const val LONGEST_ASKED_MS = 24 * 60 * 60_000L
    }
}

/**
 * A request not sent, as [host] answered 429 and its wait is not over, for another [leftMs]. It never
 * left the device: no answer, no failure to ask again after ([isTransientFailure]), and where it was
 * to carry the stored password, no password sent ([PasswordNotSentException]).
 */
class SchoolHostHeldException(host: String, val leftMs: Long) : IOException("not sent: $host answered 429, $leftMs ms left")

internal fun OkHttpClient.Builder.leavesBusySchoolHostsAlone(holds: SchoolHostHolds = SchoolHostHolds.shared): OkHttpClient.Builder =
    addInterceptor(holds.interceptor).addNetworkInterceptor(holds.interceptor)
