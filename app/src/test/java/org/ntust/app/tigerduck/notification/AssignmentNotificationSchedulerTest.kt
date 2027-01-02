package org.ntust.app.tigerduck.notification

import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowNotificationManager
import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import org.junit.Assert.assertFalse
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
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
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
        allowReminders()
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

    private fun allowReminders() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannelRegistrar(context, AppPreferences(context)).ensureRegistered()
    }

    @Test
    fun `a reminder in the shade goes with homework handed in or ignored, and one of a deadline that moved`() = runTest {
        allowReminders()
        val (done, sooner, later, ignored, kept) = listOf("done", "sooner", "later", "ignored", "kept").map { dueInDays(it, 2) }
        listOf(done, sooner, later, ignored, kept).forEach(::remindOf)
        // The developer menu's preview is of no homework the app has.
        AssignmentNotificationReceiver.post(context, "en", "Task preview", "Course", "preview", AssignmentReminderOffset.HR2)
        assertEquals(6, shade().size)

        cache.saveAssignments(
            listOf(
                done.copy(isCompleted = true),
                sooner.copy(dueDate = Date(AppClock.nowMillis() + 3_600_000)),
                later.copy(dueDate = Date(AppClock.nowMillis() + 5 * 86_400_000L)),
                ignored,
                kept,
            ),
            testSignIn(),
        )
        cache.saveIgnoredAssignments(setOf("ignored"), testSignIn())
        scheduler.scheduleAll(cache.loadOutstandingAssignments(), emptySet())

        assertEquals(listOf("kept", "preview"), shade().map { it.substringAfter("Task ").substringBefore(" ").trim { c -> !c.isLetter() } }.sorted())
    }

    /** What the receiver does with a reminder whose check came out as still due; the homework of it. */
    private fun postChecked(assignment: Assignment, signIn: SignIn = testSignIn()): Boolean =
        scheduler.postIfStillDue(assignment.assignmentId, assignment.dueDate?.time, signIn) { remindOf(assignment) }

    @Test
    fun `homework handed in or moved between its reminder's check and the posting is not reminded of`() {
        allowReminders()
        val (done, moved, kept) = listOf("done", "moved", "kept").map { dueInDays(it, 2) }
        scheduler.scheduleAll(listOf(done, moved, kept), setOf(AssignmentReminderOffset.HR2))
        // All three are found still due here; then a sync writes its news and settles the shade.
        scheduler.scheduleAll(listOf(moved.copy(dueDate = Date(AppClock.nowMillis() + 3_600_000)), kept), emptySet())

        assertEquals(listOf(false, false, true), listOf(done, moved, kept).map(::postChecked))
        assertEquals(1, shade().size)
    }

    @Test
    fun `a reminder Android still holds is not posted once its homework was handed in or moved`() {
        val offsets = setOf(AssignmentReminderOffset.HR24)
        val (done, moved, kept) = listOf("done", "moved", "kept").map { dueInDays(it, 3) }
        scheduler.scheduleAll(listOf(done, moved, kept), offsets)
        val held = armed()
        val late = AppClock.nowMillis() + 2 * 86_400_000L + 30 * 60_000
        AppClock.setOverride(ClockOverride(late, frozen = true, savedAtRealMillis = System.currentTimeMillis()))
        try {
            // An hour earlier, so the 24-hour reminder of its new deadline is past too, and the alarm stays.
            scheduler.scheduleAll(listOf(moved.copy(dueDate = Date(moved.dueDate!!.time - 3_600_000)), kept), offsets)
            assertEquals(setOf<String?>("moved", "kept"), armedIds().toSet())
        } finally {
            AppClock.setOverride(null)
        }

        // Delivered now, the one of the homework handed in just ahead of its cancelling.
        val posted = held.map {
            it.getStringExtra(AssignmentNotificationReceiver.EXTRA_ASSIGNMENT_ID)!! to
                it.getLongExtra(AssignmentNotificationReceiver.EXTRA_DUE_AT, 0)
        }.filter { (id, due) -> scheduler.postIfStillDue(id, due, testSignIn()) {} }
        assertEquals(listOf("kept"), posted.map { it.first })
    }

    @Test
    fun `a reminder armed before the app's process started, with or without its deadline, is posted`() {
        allowReminders()
        val homework = dueInDays("1", 2)
        assertTrue(postChecked(homework))
        scheduler.scheduleAll(listOf(homework), emptySet())
        assertTrue(scheduler.postIfStillDue("1", null, testSignIn()) { remindOf(homework) })
        assertFalse(scheduler.postIfStillDue("2", null, testSignIn()) { remindOf(homework) })
    }

    @Test
    fun `a reminder checked for a student who has signed out is not posted`() {
        allowReminders()
        val signIns = SignInSeries()
        val signIn = signIns.current
        signIns.end()

        assertFalse(postChecked(dueInDays("1", 2), signIn))
        assertEquals(emptyList<String>(), shade())
    }

    @Test
    fun `a sign-out waits for the reminder being posted, and then takes it down`() {
        allowReminders()
        val signOut = Thread { scheduler.cancelAllTracked() }
        scheduler.postIfStillDue("1", null, testSignIn()) {
            signOut.start()
            signOut.join(300)
            assertTrue("it went by while the reminder was on its way", signOut.isAlive)
        }
        signOut.join(5_000)
        assertFalse(signOut.isAlive)
    }

    /** The system takes a notification out of the shade a while after it is told to. */
    @Implements(NotificationManager::class)
    class SlowShade : ShadowNotificationManager() {
        @Implementation
        override fun cancel(tag: String?, id: Int) {
            if (tag == null) cancelled += id else super.cancel(tag, id)
        }
        val cancelled = mutableListOf<Int>()
    }

    @Test
    @Config(shadows = [SlowShade::class])
    fun `the stack goes with reminders cancelled together, though the system still lists them`() {
        allowReminders()
        val homework = dueInDays("1", 1)
        for (offset in listOf(AssignmentReminderOffset.HR24, AssignmentReminderOffset.HR2)) {
            AssignmentNotificationReceiver.post(context, "en", "Task", "Course", "1", offset, homework.dueDate?.time)
        }
        assertEquals(2, shade().size)

        scheduler.scheduleAll(emptyList(), emptySet())

        val shadow = shadowOf(context.getSystemService(NotificationManager::class.java)) as SlowShade
        assertEquals(2, shadow.cancelled.size)
        assertEquals("the empty stack stays", 0, shadow.allNotifications.count { it.flags and Notification.FLAG_GROUP_SUMMARY != 0 })
    }
}
