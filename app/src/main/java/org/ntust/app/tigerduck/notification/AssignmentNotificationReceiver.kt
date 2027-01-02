package org.ntust.app.tigerduck.notification

import android.Manifest
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.ntust.app.tigerduck.AppLink
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.AssignmentReminderPrefs
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.openAppPendingIntent
import org.ntust.app.tigerduck.pendingIntent
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject

@AndroidEntryPoint
class AssignmentNotificationReceiver : BroadcastReceiver() {

    @Inject
    lateinit var appPreferences: AppPreferences

    @Inject
    lateinit var notificationChannels: NotificationChannelRegistrar

    @Inject
    lateinit var reminderCheck: AssignmentReminderCheck

    @Inject
    lateinit var sessions: AccountSessions

    @Inject
    @ApplicationScope
    lateinit var appScope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra(EXTRA_TITLE) ?: return
        val courseName = intent.getStringExtra(EXTRA_COURSE_NAME) ?: ""
        val assignmentId = intent.getStringExtra(EXTRA_ASSIGNMENT_ID) ?: return
        // Armed by an older version for homework the user had ignored or
        // marked done, which gets no reminder now. Alarms outlive an update.
        if (intent.getIntExtra(EXTRA_KIND, 0) == LEGACY_KIND_SAFETY_NET) return
        val offset = AssignmentReminderOffset.fromRawValue(intent.getStringExtra(EXTRA_OFFSET))
        val armedDueAtMs =
            if (intent.hasExtra(EXTRA_DUE_AT)) intent.getLongExtra(EXTRA_DUE_AT, 0L) else null

        // Every path that turns reminders off cancels the alarms already
        // armed, but one armed in a race with that cancel would still fire
        // here. The switch has the last word, so it is read at fire time, and
        // again before posting.
        if (!mayPost(context, appPreferences)) return

        // The assignment may have been handed in since this was armed: on the
        // web, on another device or by a teammate. Shown only when the cache
        // and Moodle both still have it due; anything else drops it.
        val pending = goAsync()
        @OptIn(StartsAccountWork::class)
        val signIn = sessions.school.current
        appScope.launch(Dispatchers.IO) {
            try {
                remindIfStillDue(
                    context,
                    appPreferences,
                    dueAtMs = armedDueAtMs,
                    verdict = { reminderCheck.verdict(assignmentId, armedDueAtMs, signIn) },
                ) {
                    notificationChannels.ensureRegistered()
                    post(context, appPreferences.appLanguage, title, courseName, assignmentId, offset, armedDueAtMs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "reminder check failed: ${e.logSummary()}")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val CHANNEL_ID = NotificationChannels.ASSIGNMENT_DUE
        const val EXTRA_TITLE = "title"
        const val EXTRA_COURSE_NAME = "course_name"
        const val EXTRA_ASSIGNMENT_ID = "assignment_id"

        private const val EXTRA_KIND = "kind"
        private const val LEGACY_KIND_SAFETY_NET = 1

        private const val TAG = "AssignmentReminder"

        // goAsync() work should end within about 10 s, and an allow-while-idle
        // alarm lets the app use the network in Doze for about as long.
        private const val CHECK_BUDGET_MS = 8_000L

        // rawValue of the AssignmentReminderOffset that produced this
        // reminder; null on legacy single-shot intents pending from before
        // per-offset scheduling shipped.
        const val EXTRA_OFFSET = "offset"

        // Epoch milliseconds of the due date the reminder was armed for;
        // absent on alarms armed by a version without it.
        const val EXTRA_DUE_AT = "due_at"

        /**
         * Runs [post] once [verdict], given [CHECK_BUDGET_MS], says the reminder
         * is still due, and the switch and the permission still allow it: either
         * can be turned off in the seconds the check takes. Anything else drops
         * it, and so does [dueAtMs] passed, as Doze or a phone that was off can
         * bring an alarm after it. Returns what was decided.
         */
        internal suspend fun remindIfStillDue(
            context: Context,
            prefs: AssignmentReminderPrefs,
            dueAtMs: Long? = null,
            verdict: suspend () -> ReminderVerdict,
            post: () -> Unit,
        ): ReminderVerdict {
            fun isPastDue() = dueAtMs != null && dueAtMs <= AppClock.nowMillis()
            val checked = if (isPastDue()) {
                ReminderVerdict.Drop(ReminderDropReason.PAST_DUE)
            } else {
                withTimeoutOrNull(CHECK_BUDGET_MS) { verdict() } ?: ReminderVerdict.Drop(ReminderDropReason.TIMED_OUT)
            }
            val decided = when {
                checked != ReminderVerdict.Show -> checked
                !mayPost(context, prefs) -> ReminderVerdict.Drop(ReminderDropReason.TURNED_OFF)
                isPastDue() -> ReminderVerdict.Drop(ReminderDropReason.PAST_DUE)
                else -> checked
            }
            if (decided is ReminderVerdict.Drop) {
                Log.i(TAG, "reminder dropped: ${decided.reason}")
            } else {
                post()
            }
            return decided
        }

        /** The reminder switch is on, and the app may post notifications. */
        private fun mayPost(context: Context, prefs: AssignmentReminderPrefs): Boolean =
            prefs.notifyAssignments &&
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED)

        /**
         * Post the reminder, past every check onReceive makes first; the
         * developer menu's preview posts through here too. The channels must
         * exist.
         *
         * In [appLanguage], the language chosen in the app: a receiver's
         * context carries the phone's, and below API 33 the in-app choice
         * never reaches it, so the reminder came out in the phone's language
         * under an otherwise translated app. Taken here rather than left to
         * the caller, so no path can post without it.
         *
         * A tap opens the assignment's page in the app, through
         * `tigerduck://assignment/<id>`, as on iOS. An id no link can carry,
         * such as the preview's, opens the app.
         *
         * The system takes it out of the shade at [dueAtMs], when it has nothing
         * left to remind of, as iOS does (tigerduck-app's `removeExpiredReminders`).
         */
        fun post(
            baseContext: Context,
            appLanguage: String,
            title: String,
            courseName: String,
            assignmentId: String,
            offset: AssignmentReminderOffset?,
            dueAtMs: Long? = null,
        ) {
            val context = AppLanguageManager.localizedContext(baseContext, appLanguage)
            val notificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val (titleText, bodyText) = if (offset != null) {
                // Per-offset wording (mirrors iOS). `notification_assignment_reminder_title`
                // takes the course name; the body templates take (course, title).
                context.getString(R.string.notification_assignment_reminder_title, courseName) to
                    context.getString(offset.bodyRes, courseName, title)
            } else {
                // Legacy single-shot reminder (pre-upgrade pending alarms with no
                // EXTRA_OFFSET) keeps the original "due soon" wording so users
                // who upgrade mid-week still see something coherent for alarms
                // we didn't get a chance to re-arm.
                context.getString(R.string.notification_assignment_due_title) to
                    context.getString(R.string.notification_assignment_due_body, courseName, title)
            }

            val tap = AppLink.assignment(assignmentId)?.pendingIntent(context)
                ?: openAppPendingIntent(context)

            // 0 is no expiry, for a preview or an alarm armed without its due date.
            val timeLeftMs = dueAtMs?.let { (AppClock.realTimeFor(it) - System.currentTimeMillis()).coerceAtLeast(1) } ?: 0L

            val notification = context.brandedNotification(CHANNEL_ID)
                .setContentTitle(titleText)
                .setContentText(bodyText)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(tap)
                .setGroup(NotificationGroup.ASSIGNMENT.key)
                .setTimeoutAfter(timeLeftMs)
                .build()

            // Unique per (assignment × offset) so reminders for the same
            // assignment don't collapse into one another in the shade.
            notificationManager.notify(notificationId(assignmentId, offset), notification)
            NotificationGroup.ASSIGNMENT.postSummary(context, timeoutAfterMs = timeLeftMs)
        }

        private fun notificationId(assignmentId: String, offset: AssignmentReminderOffset?): Int =
            (assignmentId + "::" + (offset?.rawValue ?: "legacy")).hashCode() and 0x7FFFFFFF

        /** Takes the reminders in the shade of those of [assignments] whose deadline is past out of it. */
        fun removePastDue(context: Context, assignments: List<Assignment>) {
            val shown = NotificationManagerCompat.from(context).activeNotifications
                .filter { it.notification.group == NotificationGroup.ASSIGNMENT.key }.map { it.id }.toSet()
            if (shown.isEmpty()) return
            val now = AppClock.nowMillis()
            assignments.filter { it.studentDueDate?.let { due -> due.time <= now } == true }
                .flatMap { past -> (AssignmentReminderOffset.entries + null).map { notificationId(past.assignmentId, it) } }
                .filter { it in shown }
                .forEach { NotificationGroup.ASSIGNMENT.cancel(context, it) }
        }
    }
}
