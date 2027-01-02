package org.ntust.app.tigerduck.notification

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.liveactivity.LiveActivityManager
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.logSummary
import org.ntust.app.tigerduck.widget.WidgetUpdater
import javax.inject.Inject

@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {

    @Inject
    lateinit var scheduler: AssignmentNotificationScheduler

    @Inject
    lateinit var dataCache: DataCache

    @Inject
    lateinit var appPreferences: AppPreferences

    @Inject
    lateinit var widgetUpdater: WidgetUpdater

    @Inject
    lateinit var liveActivityManager: LiveActivityManager

    @Inject
    lateinit var sessions: AccountSessions

    override fun onReceive(context: Context, intent: Intent) {
        // Alarms & reminders taken away deletes every exact alarm, as a reboot does all of them; given
        // back, this is told, and arms them again.
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        ) return

        val pendingResult = goAsync()
        // Whose assignments are read below: a sign-out meanwhile arms none of them.
        @OptIn(StartsAccountWork::class)
        val signIn = sessions.school.current
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                withTimeout(10_000) {
                    armReminders(signIn)
                    // AlarmManager alarms don't survive reboot; without this
                    // the widget's class-boundary refresh stays dead until the
                    // user opens the app or BackgroundSyncWorker fires. The
                    // imported class tables placed widgets show count too.
                    widgetUpdater.armBoundaries()

                    // Same story for the Live Activity ongoing notification:
                    // the refresh re-arms the Live Update's boundary alarm so
                    // the CLASS_PREPARING → IN_CLASS transition still fires
                    // when the device boots before the user reopens the app.
                    // With the Live Update off it only takes it all down.
                    liveActivityManager.refreshAndWait()
                }
            } catch (e: Exception) {
                android.util.Log.w("BootReceiver", "Boot rescheduling failed: ${e.logSummary()}")
            } finally {
                pendingResult.finish()
                scope.cancel()
            }
        }
    }

    internal suspend fun armReminders(signIn: SignIn) = scheduler.rescheduleFromCache(dataCache, appPreferences, signIn)
}
