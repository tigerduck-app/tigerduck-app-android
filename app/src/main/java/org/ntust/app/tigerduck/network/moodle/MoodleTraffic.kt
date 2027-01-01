package org.ntust.app.tigerduck.network.moodle

import android.os.SystemClock
import java.io.IOException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.delay

/** Whether the app asks Moodle for anything now, so that what nobody waits for goes after the rest. */
internal class MoodleTraffic(private val nowMs: () -> Long = SystemClock::elapsedRealtime) {
    private var running = 0
    private var runningBehind = 0
    private var endedAtMs = Long.MIN_VALUE

    suspend fun <T> track(request: suspend () -> T): T = track(behind = false, request)

    /** As [track], for what nobody waits for: with anything else running, [request] is not sent at all. */
    suspend fun <T> trackBehind(request: suspend () -> T): T = track(behind = true, request)

    /** Refuses a further request of what [trackBehind] runs, once anything else has begun. */
    fun orStopBehind() = synchronized(this) { if (running > 0) throw MoodleNotNow() }

    private suspend fun <T> track(behind: Boolean, request: suspend () -> T): T {
        synchronized(this) {
            if (behind && running > 0) throw MoodleNotNow()
            if (behind) runningBehind++ else running++
        }
        try {
            return request()
        } finally {
            synchronized(this) {
                if (behind) runningBehind-- else running--
                endedAtMs = nowMs()
            }
        }
    }

    /** Returns once nothing has run for [quietMs]. */
    suspend fun awaitIdle(quietMs: Long) {
        while (true) {
            val wait = synchronized(this) {
                when {
                    running + runningBehind > 0 -> quietMs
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
internal class StoredTokenOnly(
    /** Asked before each request: whether it may still go, as while the app is in front. */
    private val mayAsk: () -> Boolean = { true },
) : AbstractCoroutineContextElement(Key) {
    fun orStop(traffic: MoodleTraffic) {
        if (!mayAsk()) throw MoodleNotNow()
        traffic.orStopBehind()
    }

    companion object Key : CoroutineContext.Key<StoredTokenOnly>
}

/** A request nobody waits for that was not sent, as it would have been in the way. */
internal class MoodleNotNow : IOException("not now")
