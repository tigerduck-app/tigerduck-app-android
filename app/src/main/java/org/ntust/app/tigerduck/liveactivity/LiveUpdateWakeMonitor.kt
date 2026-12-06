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
 * is showing, so the island's text catches up even when Doze or an OEM
 * scheduler deferred the non-wakeup minute alarm.
 */
internal interface LiveUpdateWakeObserver {
    fun setActive(active: Boolean, onWake: () -> Unit = {})

    companion object {
        val NO_OP: LiveUpdateWakeObserver = object : LiveUpdateWakeObserver {
            override fun setActive(active: Boolean, onWake: () -> Unit) = Unit
        }
    }
}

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
                    runCatching { context.unregisterReceiver(receiver) }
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
