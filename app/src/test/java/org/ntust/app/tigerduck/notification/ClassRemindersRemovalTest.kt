package org.ntust.app.tigerduck.notification

import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The update that removes class reminders (tigerduck-app-android#854) takes down what they left
 * on the phone, once: their alarms, the banners still up, their channel, the alarms' bookkeeping
 * and their settings.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ClassRemindersRemovalTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val tracker = context.getSharedPreferences("class_preparing_tracker", Context.MODE_PRIVATE)
    private val start = System.currentTimeMillis() + 60 * 60_000L

    /** A reminder's alarm as the removed scheduler armed it: aimed at its receiver, by request code. */
    private fun armReminder(code: Int) {
        val intent = Intent().setClassName(context, RECEIVER)
            .putExtra("start_ms", start)
            .putExtra("notification_id", code)
        val operation = PendingIntent.getBroadcast(
            context, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, start - 10 * 60_000L, operation)
    }

    /** What an older build left: two reminders armed and tracked, one up in its stack, and its channel. */
    private fun leftByAnOlderBuild() {
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Class starting soon", NotificationManager.IMPORTANCE_HIGH))
        notifications.createNotificationChannel(NotificationChannel(OTHER_CHANNEL, "Assignments", NotificationManager.IMPORTANCE_HIGH))
        armReminder(3)
        armReminder(4)
        tracker.edit()
            .putString("slot_request_codes", "CS3005301@2026-12-10#2-3=3;CS3005301@2026-12-11#2-3=4")
            .putStringSet("scheduled_ids", setOf("CS3005301@2026-12-10#2-3", "CS3005301@2026-12-11#2-3"))
            .putInt("next_request_code", 5)
            .commit()
        notifications.notify(3, banner(CHANNEL, "class"))
        notifications.notify("group_summary", 1, banner(CHANNEL, "class", summary = true))
        notifications.notify(7, banner(OTHER_CHANNEL, "assignment"))
    }

    private fun banner(channel: String, group: String, summary: Boolean = false): Notification =
        Notification.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Class starting soon: Data Structures")
            .setGroup(group)
            .setGroupSummary(summary)
            .build()

    private fun remindersArmed(): Int =
        shadowOf(alarms).scheduledAlarms.count {
            @Suppress("DEPRECATION")
            val operation = it.operation
            shadowOf(operation).savedIntent.component?.className == RECEIVER
        }

    @Test
    fun `the update takes down the reminders' alarms, banners, channel and bookkeeping`() {
        leftByAnOlderBuild()
        val prefs = AppPreferences(context)
        assertEquals(2, remindersArmed())

        ClassRemindersRemoval.runOnce(context, prefs)

        assertEquals(0, remindersArmed())
        assertNull(notifications.getNotificationChannel(CHANNEL))
        assertEquals(listOf(7), notifications.activeNotifications.map { it.id })
        assertNotNull(notifications.getNotificationChannel(OTHER_CHANNEL))
        assertTrue(context.getSharedPreferences("class_preparing_tracker", Context.MODE_PRIVATE).all.isEmpty())
        assertTrue(prefs.classRemindersRemoved)
    }

    @Test
    fun `it runs once, and a later start leaves everything alone`() {
        val prefs = AppPreferences(context)
        ClassRemindersRemoval.runOnce(context, prefs)

        leftByAnOlderBuild()
        ClassRemindersRemoval.runOnce(context, prefs)

        assertEquals(2, remindersArmed())
        assertNotNull(notifications.getNotificationChannel(CHANNEL))
    }

    @Test
    fun `a tracker that could not be deleted leaves the step to the next start`() {
        leftByAnOlderBuild()
        val prefs = AppPreferences(context)
        val stuck = object : ContextWrapper(context) {
            override fun deleteSharedPreferences(name: String): Boolean = false
        }

        ClassRemindersRemoval.runOnce(stuck, prefs)

        assertFalse(prefs.classRemindersRemoved)
    }

    @Test
    fun `a new install has nothing to take down, and is done`() {
        val prefs = AppPreferences(context)

        ClassRemindersRemoval.runOnce(context, prefs)

        assertTrue(prefs.classRemindersRemoved)
        assertEquals(0, remindersArmed())
    }

    @Test
    fun `the settings class reminders kept are gone once the preferences open`() {
        val raw = context.getSharedPreferences("tigerduck_prefs", Context.MODE_PRIVATE)
        val keys = listOf(
            "classReminderEnabled", "classReminderLeadMinutes", "hasPickedClassReminderLead",
            "hasUnconfirmedClassReminderSyncEdit", "lastSyncedClassReminderSettings", "classReminderSettingsMigrated",
        )
        raw.edit()
            .putBoolean("classReminderEnabled", true)
            .putInt("classReminderLeadMinutes", 30)
            .putBoolean("hasPickedClassReminderLead", true)
            .putBoolean("hasUnconfirmedClassReminderSyncEdit", true)
            .putString("lastSyncedClassReminderSettings", """{"enabled":true,"reminder_offsets_minutes":[30]}""")
            .putBoolean("classReminderSettingsMigrated", true)
            .putBoolean("hasCompletedOnboarding", true)
            .commit()

        AppPreferences(context)

        keys.forEach { assertFalse(it, raw.contains(it)) }
        assertTrue(raw.getBoolean("hasCompletedOnboarding", false))
    }

    private companion object {
        const val CHANNEL = "class_preparing"
        const val OTHER_CHANNEL = "assignment_due"
        const val RECEIVER = "org.ntust.app.tigerduck.notification.ClassPreparingNotificationReceiver"
    }
}
