package org.ntust.app.tigerduck.liveactivity

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.notification.NotificationChannelRegistrar
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.at
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.changes
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.row
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.util.testSignIn
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.util.Date
import java.util.TimeZone

/**
 * What wakes the phone once today's classes are over: the first class of the next day with any, in
 * time for its lead-in, whatever deadline lies further off; and with none near, one look a day.
 *
 * The course meets on Thursdays and Fridays at 09:10 in a term from 7 September 2026 to
 * 15 January 2027, its Friday 20 November a holiday, and the lead-in is 15 minutes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiveActivityNextClassWakeTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val appPrefs = AppPreferences(context)
    private val liveUpdate = LiveActivityPreferences(context)
    private val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
    private val zone = TimeZone.getDefault()

    private val thursday = LocalDate.of(2026, 11, 5)
    private val friday = thursday.plusDays(1)
    private val course = Course.fromSchedule(
        courseNo = "CC900", courseName = "Compilers", classroom = "T4-501", schedule = mapOf(4 to listOf("2", "3"), 5 to listOf("2", "3")),
    )

    @Before
    fun setUp() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        liveUpdate.isEnabled = true
        liveUpdate.classPreparingLeadTimeSec = 15 * 60
        context.getSharedPreferences("academic_calendar", Context.MODE_PRIVATE).edit().putString(
            "payload",
            """{"revision":1,"holidays":[{"id":1,"name_zh":"假日","name_en":"Holiday","start":"2026-11-20","end":"2026-11-20"}],
               "semesters":[{"code":"1151","start":"2026-09-07","end":"2027-01-15"},{"code":"1152","start":"2027-02-22","end":"2027-06-25"}]}""",
        ).commit()
    }

    @After
    fun tearDown() {
        scope.cancel()
        AppClock.setOverride(null)
        TimeZone.setDefault(zone)
    }

    /** When the wake-up a refresh arms at [now] is set for, with an assignment due at each of [due]. */
    private fun wakeAfter(
        now: Instant,
        vararg due: Instant,
        changes: CourseChanges = CourseChanges.EMPTY,
        courses: List<Course> = listOf(course),
    ): Instant {
        // Running, not frozen: a frozen clock maps its alarms to real time from whenever each is set.
        AppClock.setOverride(ClockOverride(now.toEpochMilli(), frozen = false, savedAtRealMillis = System.currentTimeMillis()))
        val calendar = AcademicCalendarStore(context, OkHttpClient(), appPrefs)
        val dataCache = DataCache(context, calendar)
        val manager = LiveActivityManager(
            preferences = liveUpdate,
            notifier = LiveActivityNotifier(context, liveUpdate, appPrefs, NotificationChannelRegistrar(context, appPrefs)),
            dataCache = dataCache,
            isSignedIn = { true },
            appPrefs = appPrefs,
            academicCalendar = calendar,
            boundaryScheduler = LiveActivityBoundaryScheduler(context),
            appScope = scope,
            courseChanges = { changes },
            session = AccountSession(SignInSeries(), scope),
        )
        runBlocking {
            dataCache.saveCourses(courses, "1151", testSignIn())
            dataCache.saveAssignments(
                due.mapIndexed { i, at ->
                    Assignment(assignmentId = "$i", courseNo = "CC900", courseName = "Compilers", title = "Homework", dueDate = Date.from(at))
                },
                testSignIn(),
            )
            manager.refreshAndWait()
        }
        val alarm = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.single()
        return Instant.ofEpochMilli(alarm.triggerAtMs - AppClock.realTimeFor(0L))
    }

    /** [time] on [day] in Taipei, and the second a wake lands after its boundary. */
    private fun wake(time: String, day: LocalDate): Instant = at(time, day).plusSeconds(1)

    @Test
    fun `tomorrow's first class is woken for, with a deadline further off`() {
        assertEquals(wake("08:55", friday), wakeAfter(at("20:00"), at("23:59", thursday.plusDays(6))))
    }

    @Test
    fun `a deadline before the next class still comes first`() {
        // Eight hours ahead, the assignment's lead.
        assertEquals(wake("15:59", friday.plusDays(1)), wakeAfter(at("20:00", friday), at("23:59", friday.plusDays(1))))
    }

    @Test
    fun `a deadline swiped away leaves the next one its lead-in`() {
        val saturday = friday.plusDays(1)
        val due = arrayOf(at("18:00", saturday), at("23:00", saturday))
        assertEquals(wake("18:00", saturday), wakeAfter(at("12:00", saturday), *due))

        val _ = liveUpdate.dismiss("$saturday/assignment-0", liveUpdate.swipedUnder(), today = "$saturday")
        assertEquals(wake("15:00", saturday), wakeAfter(at("12:00", saturday), *due))
    }

    @Test
    fun `a class swiped away leaves the next one its lead-in, where that opens before the first starts`() {
        liveUpdate.classPreparingLeadTimeSec = 2 * 60 * 60
        fun on(period: String, no: String) = Course.fromSchedule(courseNo = no, courseName = no, schedule = mapOf(4 to listOf(period)))
        val courses = listOf(on("2", "CC901"), on("3", "CC902"))
        assertEquals(wake("09:10", thursday), wakeAfter(at("08:00"), courses = courses))

        val _ = liveUpdate.dismiss("$thursday/CC901-2", liveUpdate.swipedUnder(), today = "$thursday")
        assertEquals(wake("08:20", thursday), wakeAfter(at("08:00"), courses = courses))
    }

    @Test
    fun `a weekend with nothing ahead sleeps through to the next class`() {
        assertEquals(wake("08:55", thursday.plusWeeks(1)), wakeAfter(at("20:00", friday)))
    }

    @Test
    fun `the phone in another zone is woken for Taipei's class`() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
        assertEquals(wake("08:55", friday), wakeAfter(at("20:00")))
    }

    @Test
    fun `a holiday is passed over`() {
        assertEquals(wake("08:55", LocalDate.of(2026, 11, 26)), wakeAfter(at("20:00", LocalDate.of(2026, 11, 19))))
    }

    @Test
    fun `a class the school cancels tomorrow is passed over, and a moved one woken for at its new start`() {
        val cancelled = changes(row(1, "cancelled", days = listOf("2026-11-06")))
        assertEquals(wake("08:55", thursday.plusWeeks(1)), wakeAfter(at("20:00"), changes = cancelled))

        val moved = changes(row(1, "start", periods = listOf("2", "3"), days = listOf("2026-11-06"), values = mapOf("start" to "10:00")))
        assertEquals(wake("09:45", friday), wakeAfter(at("20:00"), changes = moved))
    }

    @Test
    fun `the term's end and the next one's start are woken for, and the break between once a day`() {
        val lastDay = LocalDate.of(2027, 1, 15)
        assertEquals(wake("00:00", lastDay.plusDays(1)), wakeAfter(at("20:00", lastDay)))

        val inTheBreak = LocalDate.of(2027, 2, 1)
        assertEquals(wake("00:00", inTheBreak.plusDays(1)), wakeAfter(at("00:00:01", inTheBreak)))
        // And with a deadline after classes are back, which must not stand in for them.
        assertEquals(wake("00:00", inTheBreak.plusDays(1)), wakeAfter(at("12:00", inTheBreak), at("23:59", LocalDate.of(2027, 3, 5))))

        val newTerm = LocalDate.of(2027, 2, 22)
        assertEquals(wake("00:00", newTerm), wakeAfter(at("20:00", newTerm.minusDays(1))))
    }
}
