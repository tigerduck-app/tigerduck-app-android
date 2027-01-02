package org.ntust.app.tigerduck.liveactivity

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import org.ntust.app.tigerduck.util.logSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import javax.inject.Inject

@AndroidEntryPoint
class LiveActivityBoundaryReceiver : BroadcastReceiver() {

    @Inject
    lateinit var liveActivityManager: LiveActivityManager

    override fun onReceive(context: Context, intent: Intent) {
        val swiped = intent.action == ACTION_SWIPED
        val pending = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            try {
                runBoundaryRefresh(
                    refresh = { liveActivityManager.refreshAndWait(swiped) },
                    onFailure = liveActivityManager::scheduleRetryAfterFailure,
                )
            } finally {
                pending.finish()
                scope.cancel()
            }
        }
    }

    internal companion object {
        private const val TAG = "LiveActivityBoundary"

        /** The student swiped the Live Update away: a turning point with no alarm of its own. */
        const val ACTION_SWIPED = "org.ntust.app.tigerduck.LIVE_ACTIVITY_SWIPED"
        internal const val REFRESH_TIMEOUT_MS = 10_000L

        internal suspend fun runBoundaryRefresh(
            timeoutMs: Long = REFRESH_TIMEOUT_MS,
            refresh: suspend () -> Unit,
            onFailure: () -> Unit,
        ) {
            try {
                withTimeout(timeoutMs) { refresh() }
            } catch (t: Throwable) {
                android.util.Log.w(TAG, "boundary refresh failed: ${t.logSummary()}")
                val _ = runCatching { onFailure() }
            }
        }
    }
}
