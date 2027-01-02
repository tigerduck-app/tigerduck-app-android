package org.ntust.app.tigerduck.notification

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the receiver does with the check's verdict, on the default API 33 with its notification permission. */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class AssignmentNotificationReceiverTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(context)
    private var posted = 0

    @Before
    fun setUp() {
        prefs.notifyAssignments = true
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun tearDown() = AppClock.setOverride(null)

    private suspend fun remind(dueAtMs: Long? = null, verdict: suspend () -> ReminderVerdict) =
        AssignmentNotificationReceiver.remindIfStillDue(context, prefs, dueAtMs, verdict) { posted++ }

    private fun post(offset: AssignmentReminderOffset, dueAtMs: Long?) = AssignmentNotificationReceiver.post(
        context, "en", "Homework 3", "Data Structures", "900001", offset, dueAtMs,
    )

    private fun timeouts(): Map<Boolean, List<Long>> =
        shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications
            .groupBy({ it.flags and Notification.FLAG_GROUP_SUMMARY != 0 }, { it.timeoutAfter })

    @Test
    fun `a reminder leaves the shade at its deadline, and the stack at the last one`() {
        val now = System.currentTimeMillis()
        NotificationChannelRegistrar(context, prefs).ensureRegistered()
        // The later one last: Robolectric does not say when one was posted, which the stack asks.
        post(AssignmentReminderOffset.MIN30, now + 1_800_000)
        post(AssignmentReminderOffset.HR2, now + 7_200_000)

        val shown = timeouts()
        listOf(7_200_000L, 1_800_000L).zip(shown.getValue(false).sortedDescending()).forEach { (left, timeout) ->
            assertTrue("$timeout", timeout in left - 60_000..left)
        }
        assertTrue("${shown[true]}", shown.getValue(true).single() in 7_140_000L..7_200_000L)
    }

    @Test
    fun `a reminder armed without its deadline stays`() {
        post(AssignmentReminderOffset.HR2, null)
        assertEquals(listOf(0L), timeouts().getValue(false))
    }

    @Test
    fun `a reminder that comes after its deadline is not posted`() = runTest {
        val passed = ReminderVerdict.Drop(ReminderDropReason.PAST_DUE)
        assertEquals(passed, remind(dueAtMs = AppClock.nowMillis() - 1) { error("nothing to ask") })

        val due = AppClock.nowMillis() + 60_000
        val decided = remind(due) {
            AppClock.setOverride(ClockOverride(due, savedAtRealMillis = System.currentTimeMillis(), frozen = true))
            ReminderVerdict.Show
        }
        assertEquals(passed, decided)
        assertEquals(0, posted)
    }

    @Test
    fun `a reminder still due is posted`() = runTest {
        assertEquals(ReminderVerdict.Show, remind { ReminderVerdict.Show })
        assertEquals(1, posted)
    }

    @Test
    fun `a reminder the check drops is not posted`() = runTest {
        val dropped = ReminderVerdict.Drop(ReminderDropReason.SUBMITTED_ON_MOODLE)

        assertEquals(dropped, remind { dropped })
        assertEquals(0, posted)
    }

    @Test
    fun `a check that runs past its budget is not posted`() = runTest {
        assertEquals(
            ReminderVerdict.Drop(ReminderDropReason.TIMED_OUT),
            remind {
                delay(9_000)
                ReminderVerdict.Show
            },
        )
        assertEquals(0, posted)
    }

    @Test
    fun `reminders turned off while the check ran are not posted`() = runTest {
        val decided = remind {
            prefs.notifyAssignments = false
            ReminderVerdict.Show
        }

        assertEquals(ReminderVerdict.Drop(ReminderDropReason.TURNED_OFF), decided)
        assertEquals(0, posted)
    }

    @Test
    fun `notifications denied while the check ran are not posted`() = runTest {
        val decided = remind {
            shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            ReminderVerdict.Show
        }

        assertEquals(ReminderVerdict.Drop(ReminderDropReason.TURNED_OFF), decided)
        assertEquals(0, posted)
    }
}
