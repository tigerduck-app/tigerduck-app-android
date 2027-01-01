package org.ntust.app.tigerduck.network.moodle

import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Whether the app asks Moodle for anything now, so that what nobody waits for goes after the rest. */
internal class MoodleTraffic(private val nowMs: () -> Long = SystemClock::elapsedRealtime) {
    private var running = 0
    private var endedAtMs = Long.MIN_VALUE

    suspend fun <T> track(request: suspend () -> T): T {
        synchronized(this) { running++ }
        try {
            return request()
        } finally {
            synchronized(this) {
                running--
                endedAtMs = nowMs()
            }
        }
    }

    /** Returns once nothing has run for [quietMs]. */
    suspend fun awaitIdle(quietMs: Long) {
        while (true) {
            val wait = synchronized(this) {
                when {
                    running > 0 -> quietMs
                    endedAtMs == Long.MIN_VALUE -> 0
                    else -> quietMs - (nowMs() - endedAtMs)
                }
            }
            if (wait <= 0) return
            delay(wait)
        }
    }

    companion object {
        /** The app's own. */
        val shared = MoodleTraffic()
    }
}

/**
 * Put in a coroutine's context, its Moodle calls go with the stored token alone: one Moodle refuses
 * fails them ([MoodleWebservice.withStoredToken]), since a renewal may post the password.
 */
internal object StoredTokenOnly : AbstractCoroutineContextElement(Key), CoroutineContext.Element {
    object Key : CoroutineContext.Key<StoredTokenOnly>
}
