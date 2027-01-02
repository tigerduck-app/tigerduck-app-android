package org.ntust.app.tigerduck.notification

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
import org.ntust.app.tigerduck.shared.clock.ClockOverride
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
    fun `a reminder due but not delivered yet outlives a rebuild, while its homework still stands`() {
        val offsets = setOf(AssignmentReminderOffset.HR24, AssignmentReminderOffset.HR2)
        val homework = listOf(dueInDays("1", 3), dueInDays("2", 3))
        scheduler.scheduleAll(homework, offsets)
        // Half an hour past the 24-hour ones, which Doze still holds: nothing was delivered.
        val late = AppClock.nowMillis() + 2 * 86_400_000L + 30 * 60_000
        AppClock.setOverride(ClockOverride(late, frozen = true, savedAtRealMillis = System.currentTimeMillis()))
        try {
            scheduler.scheduleAll(homework, offsets)
            assertEquals(mapOf("1" to 2, "2" to 2), armedIds().groupingBy { it }.eachCount())

            // Handed in meanwhile, it is reminded of no more; and the other goes with a full cancel.
            scheduler.scheduleAll(homework.drop(1), offsets)
            assertEquals(mapOf("2" to 2), armedIds().groupingBy { it }.eachCount())
            scheduler.scheduleAll(homework.drop(1), setOf(AssignmentReminderOffset.HR2))
            assertEquals("its offset turned off", listOf("2"), armedIds())
            scheduler.scheduleAll(homework.drop(1), offsets)
            scheduler.cancelAllTracked()
            assertEquals(emptyList<String?>(), armedIds())
        } finally {
            AppClock.setOverride(null)
        }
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
}
