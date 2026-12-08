package org.ntust.app.tigerduck.notification

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.util.logSummary

/**
 * Takes down what class reminders left on a phone that had them, once (tigerduck-app-android#854).
 * The "class starting soon" banner is gone, as on iOS and the backend: the Live Update alone tells
 * of a class coming, and people who had reminders on simply stop getting them.
 *
 * - Their alarms, which outlive an app update. One aimed at the receiver this build no longer has
 *   would deliver nothing, but would still wake the phone, so each the tracker recorded is
 *   cancelled by its request code.
 * - The banners still up, with their stack's summary, and then their channel, which leaves the
 *   phone's notification settings. Deleting a channel takes its notifications down as well; they
 *   go first all the same, so that does not hang on it.
 * - The tracker itself.
 *
 * Their settings in [AppPreferences] go as it opens (`forgetClassReminders`). The Live Update's own
 * "starting soon", which shares the `class_preparing` names, stays, on a channel of its own.
 *
 * Off the main thread: a phone with ten days of classes armed has dozens of alarms, each two calls
 * into the system. A call that fails, as one can while system_server restarts, leaves the whole
 * step to the next start.
 */
object ClassRemindersRemoval {

    fun runOnce(context: Context, prefs: AppPreferences) {
        if (prefs.classRemindersRemoved) return
        runCatching { removeFrom(context) }
            .onSuccess { prefs.classRemindersRemoved = true }
            .onFailure { Log.w(TAG, "Could not take down what class reminders left: ${it.logSummary()}") }
    }

    private fun removeFrom(context: Context) {
        val tracker = context.getSharedPreferences(TRACKER_PREFS, Context.MODE_PRIVATE)
        cancelAlarms(context, requestCodes(tracker.getString(KEY_CODE_MAP, null)))
        val shown = NotificationManagerCompat.from(context)
        shown.activeNotifications
            .filter { it.notification.channelId == CHANNEL_ID || it.notification.group == STACK_GROUP }
            .forEach { shown.cancel(it.tag, it.id) }
        val channels = context.getSystemService(NotificationManager::class.java)
        if (channels.getNotificationChannel(CHANNEL_ID) != null) channels.deleteNotificationChannel(CHANNEL_ID)
        // False when the file is still there; an absent one counts as deleted.
        check(context.deleteSharedPreferences(TRACKER_PREFS)) { "Could not delete the class reminder tracker" }
    }

    /** The request codes in the tracker's `slot=code;…` map; an entry that does not parse is skipped. */
    internal fun requestCodes(map: String?): Set<Int> =
        map.orEmpty().split(';').mapNotNullTo(mutableSetOf()) { it.substringAfterLast('=', "").toIntOrNull() }

    private fun cancelAlarms(context: Context, codes: Set<Int>) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        // As the scheduler armed them: the receiver by name, the flags without which no match is found.
        val intent = Intent().setClassName(context, RECEIVER)
        for (code in codes) {
            val armed = PendingIntent.getBroadcast(
                context, code, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            ) ?: continue
            alarms.cancel(armed)
            armed.cancel()
        }
    }

    /** The reminders' channel. */
    private const val CHANNEL_ID = "class_preparing"

    /** The key the reminders and their summary were stacked under. */
    private const val STACK_GROUP = "class"

    /** The receiver the reminders' alarms were aimed at, which went with them. */
    private const val RECEIVER = "org.ntust.app.tigerduck.notification.ClassPreparingNotificationReceiver"

    /** Where the scheduler kept each armed alarm's request code, by class, as `slot=code;…`. */
    private const val TRACKER_PREFS = "class_preparing_tracker"
    private const val KEY_CODE_MAP = "slot_request_codes"

    private const val TAG = "ClassRemindersRemoval"
}
