package org.ntust.app.tigerduck.liveactivity

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import org.ntust.app.tigerduck.shared.clock.AppClock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Schedules a single AlarmManager exact alarm at the next Live Activity
 * scenario boundary (e.g. class start / end, assignment lead-time crossing).
 * Replaces the in-process `coroutineScope.launch { delay(...); refresh() }`
 * pattern, which silently dies when Android kills the app process — leaving
 * the ongoing notification stuck on the prior scenario (e.g. CLASS_PREPARING)
 * even after the boundary has passed.
 *
 * A second, [scheduleRetryAt], tries again after a refresh failed. The minutes
 * some islands show as text are live-updates-compat's to redraw, with alarms of
 * its own.
 */
@Singleton
class LiveActivityBoundaryScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    fun scheduleAt(triggerAtMillis: Long) =
        schedule(REQUEST_CODE, triggerAtMillis)

    /**
     * Arms a wake-up alarm at [triggerAtMillis] to refresh again after a
     * refresh failed. An alarm of its own, not [scheduleAt]'s moved: the
     * failed refresh may have been another's, such as a settings change, with
     * the boundary alarm still set for a class starting sooner than the retry,
     * and moving it would start that class late.
     */
    fun scheduleRetryAt(triggerAtMillis: Long) =
        schedule(RETRY_REQUEST_CODE, triggerAtMillis)

    /**
     * Takes down a retry still waiting, and nothing else: a refresh that
     * succeeded and armed the next boundary has done what it would.
     */
    fun cancelRetry() = cancel(RETRY_REQUEST_CODE)

    fun cancel() {
        cancel(REQUEST_CODE)
        cancel(RETRY_REQUEST_CODE)
    }

    private fun schedule(requestCode: Int, triggerAtMillis: Long) {
        // Caller works in AppClock time; AlarmManager needs wall-clock time.
        // Without the translation, an active debug-clock override would push
        // the boundary alarm to the wrong real moment (or never), mirroring
        // the pattern used by AssignmentNotificationScheduler.
        val realTrigger = AppClock.realTimeFor(triggerAtMillis)
        val pi = makePendingIntent(requestCode)
        alarmManager.cancel(pi)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                setInexact(realTrigger, pi)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, realTrigger, pi)
            }
        } catch (_: SecurityException) {
            setInexact(realTrigger, pi)
        }
    }

    /**
     * The alarm for a phone without exact alarms, which Android 14 grants no
     * app by default. A plain wake-up alarm waits for Doze's next maintenance
     * window, so a phone left on a desk would show a class as starting soon
     * long after it began; allowed while idle, it comes through, if a little
     * late.
     */
    private fun setInexact(realTrigger: Long, pi: PendingIntent) =
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, realTrigger, pi)

    private fun cancel(requestCode: Int) {
        val pi = PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, LiveActivityBoundaryReceiver::class.java).setAction(ACTION_BOUNDARY),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        pi?.let { alarmManager.cancel(it) }
    }

    private fun makePendingIntent(requestCode: Int): PendingIntent {
        val intent = Intent(context, LiveActivityBoundaryReceiver::class.java)
            .setAction(ACTION_BOUNDARY)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        internal const val ACTION_BOUNDARY = "org.ntust.app.tigerduck.LIVE_ACTIVITY_BOUNDARY"
        internal const val REQUEST_CODE = 9101
        internal const val RETRY_REQUEST_CODE = 9103
    }
}
