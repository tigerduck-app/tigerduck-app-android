package org.ntust.app.tigerduck.notification

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import org.junit.Assert.assertTrue
import android.app.AlarmManager
import android.app.Application
import android.content.Intent
import java.util.Date
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.util.testSignIn
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Which reminders get armed, over what every caller hands the scheduler. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AssignmentNotificationSchedulerTest {

    private lateinit var context: Application
    private lateinit var cache: DataCache
    private lateinit var scheduler: AssignmentNotificationScheduler

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        cache = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), AppPreferences(context)))
        scheduler = AssignmentNotificationScheduler(context)
    }

    private fun dueInDays(id: String, days: Long) = Assignment(
        assignmentId = id,
        courseNo = "CS1001301",
        courseName = "Course",
        title = "Task $id",
        dueDate = Date(AppClock.nowMillis() + days * 86_400_000),
    )

    /** The intent of every armed reminder, one per alarm. */
    // Robolectric 4.17 deprecates the operation field but has no getter for it.
    @Suppress("DEPRECATION")
    private fun armed(): List<Intent> =
        shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.map {
            shadowOf(it.operation).savedIntent
        }

    /** The assignment id of every armed reminder, one per alarm. */
    private fun armedIds(): List<String?> =
        armed().map { it.getStringExtra(AssignmentNotificationReceiver.EXTRA_ASSIGNMENT_ID) }

    @Test
    fun `ignored homework gets no reminder, not even one`() = runTest {
        cache.saveAssignments(
            listOf(dueInDays("open", 3), dueInDays("ignored", 3)), testSignIn()
        )
        cache.saveIgnoredAssignments(setOf("ignored"), testSignIn())

        scheduler.scheduleAll(
            cache.loadOutstandingAssignments(),
            setOf(AssignmentReminderOffset.HR24, AssignmentReminderOffset.HR2),
        )

        assertEquals(listOf("open", "open"), armedIds())
    }

    @Test
    fun `every reminder carries the due date it was armed for`() {
        val assignment = dueInDays("1", 3)

        scheduler.scheduleAll(
            listOf(assignment),
            setOf(AssignmentReminderOffset.HR24, AssignmentReminderOffset.HR2),
        )

        assertEquals(
            listOf(assignment.dueDate?.time, assignment.dueDate?.time),
            armed().map { it.getLongExtra(AssignmentNotificationReceiver.EXTRA_DUE_AT, 0L) },
        )
    }

    @Test
    fun `cancelling one assignment leaves the others' reminders armed`() {
        val offsets = setOf(AssignmentReminderOffset.HR24, AssignmentReminderOffset.HR2)
        scheduler.scheduleAll(listOf(dueInDays("1", 3), dueInDays("12", 3)), offsets)

        scheduler.cancel("1")

        assertEquals(listOf("12", "12"), armedIds())
        // Still tracked, so a full cancel finds them.
        scheduler.cancelAllTracked()
        assertEquals(emptyList<String?>(), armedIds())
    }

    @Test
    fun `an extended assignment is reminded ahead of its extension, not its due date`() {
        // Due tomorrow, so its own 24-hour reminder would already be past; extended by three days.
        val assignment = dueInDays("1", 1).copy(extensionDueDate = Date(AppClock.nowMillis() + 3 * 86_400_000))

        scheduler.scheduleAll(listOf(assignment), setOf(AssignmentReminderOffset.HR24))

        assertEquals(
            listOf(assignment.extensionDueDate!!.time),
            armed().map { it.getLongExtra(AssignmentNotificationReceiver.EXTRA_DUE_AT, 0L) },
        )
    }

    @Test
    fun `homework with no due date gets no reminder`() {
        scheduler.scheduleAll(
            listOf(dueInDays("undated", 3).copy(dueDate = null), dueInDays("dated", 3)),
            setOf(AssignmentReminderOffset.HR24),
        )

        assertEquals(listOf("dated"), armedIds())
    }

    /** What the shade holds of the assignments' reminders, the stack's summary aside, by title. */
    private fun shade(): List<String> =
        shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications
            .filter { it.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
            .map { it.extras.getString(Notification.EXTRA_TEXT).orEmpty() }

    private fun remindOf(assignment: Assignment) = AssignmentNotificationReceiver.post(
        context, "en", assignment.title, assignment.courseName, assignment.assignmentId,
        AssignmentReminderOffset.HR2, assignment.dueDate?.time,
    )

    @Test
    fun `a reminder in the shade goes when its deadline was moved to a time already past`() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannelRegistrar(context, AppPreferences(context)).ensureRegistered()
        val (moved, kept) = listOf(dueInDays("moved", 1), dueInDays("kept", 1))
        remindOf(moved)
        remindOf(kept)
        assertEquals(2, shade().size)

        val earlier = moved.copy(dueDate = Date(AppClock.nowMillis() - 60_000))
        scheduler.scheduleAll(listOf(earlier, kept), setOf(AssignmentReminderOffset.HR2))
        assertEquals(1, shade().size)
        assertTrue(shade().single(), "Task kept" in shade().single())

        scheduler.scheduleAll(listOf(earlier, kept.copy(dueDate = Date(AppClock.nowMillis() - 1))), emptySet())
        assertEquals("the stack goes with its last reminder", 0, shadowOf(context.getSystemService(NotificationManager::class.java)).size())
    }
}
