package org.ntust.app.tigerduck.liveactivity

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Watches for screen-on and unlock events while a static-countdown Live Update
 * is showing, so the island's text can catch up sooner than the non-wakeup
 * minute alarm brings it; [LiveUpdateWakeMonitor] says when it cannot.
 */
internal interface LiveUpdateWakeObserver {
    fun setActive(active: Boolean, onWake: () -> Unit = {})

    companion object {
        val NO_OP: LiveUpdateWakeObserver = object : LiveUpdateWakeObserver {
            override fun setActive(active: Boolean, onWake: () -> Unit) = Unit
        }
    }
}

/**
 * Best effort, and only while the process runs to hear it. Neither broadcast
 * reaches a receiver in the manifest — `ACTION_SCREEN_ON` never does, and
 * `ACTION_USER_PRESENT` is an implicit broadcast Android 8 keeps from them —
 * so this one is registered at run time, and lives and dies with the process.
 *
 * Android 14 and newer hold a broadcast for a receiver registered at run time
 * while its process is cached, and deliver it, possibly merged with repeats,
 * only once the process leaves the cache. A Live Update is a notification,
 * not a service, so in the background the process is usually cached: waking or
 * unlocking straight into another app may run nothing until something else
 * starts it up, such as the minute alarm (a non-wakeup alarm that came due in
 * sleep fires as the phone wakes) or the app being opened, and the held wake
 * then arrives late, as one more redraw. An OEM freezer holding the
 * process stops it the same way. Only a foreground service would keep it
 * listening, and the Live Update deliberately runs without one, so the alarms
 * stay what moves it on; this only shortens the wait when the process is up.
 */
@Singleton
class LiveUpdateWakeMonitor internal constructor(
    private val context: Context,
    private val elapsedRealtimeMs: () -> Long = SystemClock::elapsedRealtime,
) : LiveUpdateWakeObserver {

    @Inject
    constructor(@ApplicationContext context: Context) : this(context, SystemClock::elapsedRealtime)

    private val lock = Any()
    private var registered = false
    private var lastWakeMs = Long.MIN_VALUE
    private var listener: (() -> Unit)? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_SCREEN_ON && intent.action != Intent.ACTION_USER_PRESENT) {
                return
            }
            val callback = synchronized(lock) {
                val now = elapsedRealtimeMs()
                if (lastWakeMs != Long.MIN_VALUE && now - lastWakeMs < WAKE_COALESCE_MS) return
                lastWakeMs = now
                listener
            }
            callback?.invoke()
        }
    }

    override fun setActive(active: Boolean, onWake: () -> Unit) {
        synchronized(lock) {
            if (active) {
                listener = onWake
                if (!registered) {
                    val filter = IntentFilter().apply {
                        addAction(Intent.ACTION_SCREEN_ON)
                        addAction(Intent.ACTION_USER_PRESENT)
                    }
                    ContextCompat.registerReceiver(
                        context,
                        receiver,
                        filter,
                        ContextCompat.RECEIVER_NOT_EXPORTED,
                    )
                    registered = true
                }
            } else {
                listener = null
                lastWakeMs = Long.MIN_VALUE
                if (registered) {
                    val _ = runCatching { context.unregisterReceiver(receiver) }
                    registered = false
                }
            }
        }
    }

    internal companion object {
        /**
         * Coalesces `ACTION_SCREEN_ON` followed immediately by `ACTION_USER_PRESENT`
         * on instant unlock, while still refreshing again if the user lingers on the
         * lock screen before unlocking.
         */
        internal const val WAKE_COALESCE_MS = 5_000L
    }
}
