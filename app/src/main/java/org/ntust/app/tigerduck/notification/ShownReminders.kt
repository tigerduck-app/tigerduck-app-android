package org.ntust.app.tigerduck.notification

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.clock.AppClock

/**
 * The assignment reminders already in the shade. Each leaves by itself at the deadline it was
 * posted with; this takes out the ones that stopped being true before it.
 */
internal object ShownReminders {
    /**
     * Keeps, of the reminders in the shade, those of [outstanding], every assignment that may still
     * remind the student, whose deadline is ahead and is the one they were posted for. Homework
     * handed in, ignored or dropped takes its own with it, and so does a deadline that moved, which
     * the scheduler arms new ones for: what the old one says of the time left is wrong. One posted
     * without a deadline, as the developer menu's preview, stays.
     */
    fun settle(context: Context, outstanding: List<Assignment>) {
        val shown = NotificationManagerCompat.from(context).activeNotifications.filter {
            it.notification.group == NotificationGroup.ASSIGNMENT.key &&
                it.notification.extras.containsKey(AssignmentNotificationReceiver.EXTRA_DUE_AT)
        }
        if (shown.isEmpty()) return
        val now = AppClock.nowMillis()
        val dueAt = outstanding.associate { it.assignmentId to it.studentDueDate?.time }
        val stale = shown.filterNot {
            val extras = it.notification.extras
            val due = dueAt[extras.getString(AssignmentNotificationReceiver.EXTRA_ASSIGNMENT_ID)]
            due != null && due > now && due == extras.getLong(AssignmentNotificationReceiver.EXTRA_DUE_AT)
        }
        NotificationGroup.ASSIGNMENT.cancelAll(context, stale.map { it.id }.toSet())
    }
}
