@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.liveactivity

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import okhttp3.OkHttpClient
import android.app.Notification
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import org.ntust.app.tigerduck.shared.AccentGradient
import org.ntust.app.tigerduck.ui.AccentSetting
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.changes
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.row
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.data.WithdrawnCourses
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.GradeStatus
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.notification.NotificationChannelRegistrar
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.ntust.app.tigerduck.util.testSignIn
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZonedDateTime

/**
 * What a refresh of the real manager wakes the phone for: the Live Update's
 * own boundaries and the term's start, and nothing with the Live Update off.
 * And that a new course changes feed, or a new gradient, brings a refresh of
 * its own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiveActivityManagerTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val appPrefs = AppPreferences(context)
    private val liveUpdate = LiveActivityPreferences(context)
    private val calendar = AcademicCalendarStore(context, OkHttpClient(), appPrefs)
    private val dataCache = DataCache(context, calendar)
    private val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
    private var signedIn = true
    private val session = AccountSession(SignInSeries(), scope)

    private val course = Course(courseNo = "CS3005301", courseName = "Data Structures", scheduleJson = """{"1":["2","3"]}""")

    /** vivo's or OPPO's own battery manager holding the app back, which turns the Live Update off. */
    private var heldBack = false

    private fun managerWith(calendar: AcademicCalendarStore) = LiveActivityManager(
        preferences = liveUpdate,
        notifier = LiveActivityNotifier(context, liveUpdate, appPrefs, NotificationChannelRegistrar(context, appPrefs)),
        dataCache = dataCache,
        isSignedIn = { signedIn },
        appPrefs = appPrefs,
        academicCalendar = calendar,
        boundaryScheduler = LiveActivityBoundaryScheduler(context),
        appScope = scope,
        session = session,
        heldBackInBackground = { heldBack },
    )

    @Before
    fun setUp() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        runBlocking { dataCache.saveCourses(listOf(course), testSignIn()) }
    }

    @After
    fun tearDown() {
        scope.cancel()
        liveScope.cancel()
        AppClock.setOverride(null)
    }

    /**
     * A manager over a calendar in which one term ends on Friday 11
     * September 2026 and the next begins on Monday the 14th, at [hour]:[minute]
     * in Taipei on [day] [month] 2026.
     */
    private fun overTwoTerms(day: Int, hour: Int, minute: Int = 0, month: Int = 9): LiveActivityManager {
        context.getSharedPreferences("academic_calendar", Context.MODE_PRIVATE).edit()
            .putString(
                "payload",
                """{"revision":1,"holidays":[],"semesters":[
                  {"code":"1142","start":"2026-02-23","end":"2026-09-11"},
                  {"code":"1151","start":"2026-09-14","end":"2027-01-15"}]}""",
            )
            .commit()
        // Running, not frozen: a frozen clock maps its alarms to real time
        // from whenever each is set, which no assertion could match.
        val at = ZonedDateTime.of(2026, month, day, hour, minute, 0, 0, AppConstants.TAIPEI_ZONE)
        AppClock.setOverride(
            ClockOverride(at.toInstant().toEpochMilli(), frozen = false, savedAtRealMillis = System.currentTimeMillis())
        )
        return managerWith(AcademicCalendarStore(context, OkHttpClient(), appPrefs))
    }

    /** Midnight, Taipei, as Monday 14 September 2026 begins: the new term's start. */
    private val newTermStarts =
        ZonedDateTime.of(2026, 9, 14, 0, 0, 0, 0, AppConstants.TAIPEI_ZONE).toInstant().toEpochMilli()

    /** When the Live Update's wake-up alarm, the one that brings a refresh, is set for, in AppClock time. */
    private fun refreshWakes(): List<Long> =
        shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms
            .filter {
                // Robolectric 4.17 deprecates the alarm's operation field without a getter to use instead.
                @Suppress("DEPRECATION")
                val operation = it.operation
                it.getType() == AlarmManager.RTC_WAKEUP &&
                    shadowOf(operation).savedIntent.action == LiveActivityBoundaryScheduler.ACTION_BOUNDARY
            }
            .map { it.triggerAtMs - AppClock.realTimeFor(0L) }

    @Test
    fun `with the Live Update off, a refresh arms no wake-up`() {
        liveUpdate.isEnabled = false

        runBlocking { overTwoTerms(day = 12, hour = 7).refreshAndWait() }

        assertEquals(emptyList<Long>(), refreshWakes())
    }

    @Test
    fun `held back in the background on vivo or OPPO, a refresh arms no wake-up`() {
        // Its alarms would be deleted or late, and the Live Update would stop where it stood.
        liveUpdate.isEnabled = true
        heldBack = true

        runBlocking { overTwoTerms(day = 13, hour = 23, minute = 50).refreshAndWait() }

        assertEquals(emptyList<Long>(), refreshWakes())
    }

    @Test
    fun `with the Live Update on, it is refreshed when the term begins`() {
        liveUpdate.isEnabled = true

        runBlocking { overTwoTerms(day = 13, hour = 23, minute = 50).refreshAndWait() }

        assertEquals(listOf(newTermStarts + 1_000L), refreshWakes())
    }

    @Test
    fun `a term change months away leaves the next class its wake`() {
        liveUpdate.isEnabled = true

        // A Monday evening in term, its classes over and no deadline ahead: the next term change
        // is the term's end, in January, and the course meets again in a week.
        val manager = overTwoTerms(day = 12, hour = 20, month = 10)
        runBlocking {
            dataCache.saveCourses(listOf(course), "1151", testSignIn())
            manager.refreshAndWait()
        }

        val next = ZonedDateTime.of(2026, 10, 19, 8, 55, 1, 0, AppConstants.TAIPEI_ZONE).toInstant().toEpochMilli()
        assertEquals(listOf(next), refreshWakes())
    }

    /** Withdrawn from (二次退選) with its Live Update up: the notification and its alarms go at the next refresh. */
    @Test
    fun `a course withdrawn from loses its Live Update and the alarms armed for it`() {
        liveUpdate.isEnabled = true
        // Monday, during the course's periods 2 and 3.
        val manager = overTwoTerms(day = 12, hour = 9, minute = 30, month = 10)
        runBlocking {
            dataCache.saveCourses(listOf(course), "1151", testSignIn())
            manager.refreshAndWait()
        }
        val notifications = shadowOf(context.getSystemService(android.app.NotificationManager::class.java))
        assertEquals(1, notifications.size())
        val armed = refreshWakes()

        val withdrew = ScoreReport.EMPTY.copy(
            courses = listOf(CourseGrade(term = "1151", code = course.courseNo, name = "", status = GradeStatus.WITHDREW)),
        )
        runBlocking {
            WithdrawnCourses.takeOff(dataCache, "1151", listed = null, withdrew, testSignIn(), System.currentTimeMillis()) { emptySet() }
            manager.refreshAndWait()
        }

        assertEquals(0, notifications.size())
        // Only the look at the next midnight is left, no boundary of the class.
        val at = ZonedDateTime.of(2026, 10, 12, 9, 30, 0, 0, AppConstants.TAIPEI_ZONE).toInstant().toEpochMilli()
        assertTrue("armed $armed, left ${refreshWakes()}", refreshWakes().none { it in armed } && refreshWakes().all { it >= at + 30 * 60_000L })
    }

    private fun managerOn(session: AccountSession) = LiveActivityManager(
        preferences = liveUpdate,
        notifier = LiveActivityNotifier(context, liveUpdate, appPrefs, NotificationChannelRegistrar(context, appPrefs)),
        dataCache = dataCache,
        isSignedIn = {
            signInStateReads++
            signedIn
        },
        appPrefs = appPrefs,
        academicCalendar = calendar,
        boundaryScheduler = LiveActivityBoundaryScheduler(context),
        appScope = liveScope,
        courseChanges = { courseChangesRead() },
        session = session,
    )

    private var signInStateReads = 0

    /** Runs as each refresh reads the course changes, past its sign-in gate. */
    private var courseChangesRead: () -> CourseChanges = { CourseChanges.EMPTY }

    @Test
    fun `a sign-out stops a refresh that has yet to run`() {
        val series = SignInSeries()
        val session = AccountSession(series, liveScope)
        val manager = managerOn(session)

        manager.refresh()
        series.end()
        session.cancelWork()
        liveDispatcher.scheduler.runCurrent()

        assertEquals(0, signInStateReads)
    }

    @Test
    fun `a refresh while the session is closed does not run, and the next sign-in's does`() {
        val series = SignInSeries()
        val session = AccountSession(series, liveScope)
        val manager = managerOn(session)
        series.end()

        manager.refresh()
        liveDispatcher.scheduler.runCurrent()
        assertEquals(0, signInStateReads)

        session.open()
        manager.refresh()
        awaitUntil { signInStateReads == 1 }
    }

    @Test
    fun `the sign-out's stop takes everything down with the session closed`() {
        val series = SignInSeries()
        val session = AccountSession(series, liveScope)
        val manager = managerOn(session)
        series.end()

        val wakeAt = AppClock.nowMillis() + 60 * 60_000L
        LiveActivityBoundaryScheduler(context).scheduleAt(wakeAt)

        manager.stop()

        assertEquals(emptyList<Long>(), refreshWakes())
    }

    /** The sign-out's stop runs as this refresh works out what to show, past its sign-in gate. */
    @Test
    fun `what a refresh arms past its sign-out's stop goes as it ends`() {
        val series = SignInSeries()
        val manager = managerOn(AccountSession(series, liveScope))
        liveUpdate.isEnabled = true
        courseChangesRead = {
            series.end()
            manager.stop()
            CourseChanges.EMPTY
        }

        runBlocking { manager.refreshAndWait() }

        assertEquals(emptyList<Long>(), refreshWakes())
    }

    // The school's course changes, over the iPhone suite's course: CC900 meets on Thursday
    // 2026-11-05, periods 2 to 4 (09:10–12:10) and 7 to 8 (14:20–16:20), in T4-501.

    private val feed = MutableStateFlow(CourseChanges.EMPTY)

    // Runs the refreshes a new feed brings on its own, as the app's scope does, but on this
    // thread, when awaitUntil lets it.
    private val liveDispatcher = StandardTestDispatcher()
    private val liveScope = CoroutineScope(SupervisorJob() + liveDispatcher)

    /** The real manager over [feed], at 07:00 on Thursday 2026-11-05, with the Live Update on, 15 minutes ahead of a class. */
    private fun overThursdayFeed(): LiveActivityManager {
        AppClock.setOverride(
            ClockOverride(
                CourseChangeFixture.at("07:00").toEpochMilli(),
                frozen = false,
                savedAtRealMillis = System.currentTimeMillis(),
            )
        )
        liveUpdate.isEnabled = true
        liveUpdate.classPreparingLeadTimeSec = 15 * 60
        runBlocking { dataCache.saveCourses(listOf(CourseChangeFixture.course()), testSignIn()) }
        return LiveActivityManager(
            preferences = liveUpdate,
            notifier = LiveActivityNotifier(context, liveUpdate, appPrefs, NotificationChannelRegistrar(context, appPrefs)),
            dataCache = dataCache,
            isSignedIn = { signedIn },
            appPrefs = appPrefs,
            academicCalendar = calendar,
            boundaryScheduler = LiveActivityBoundaryScheduler(context),
            appScope = liveScope,
            courseChanges = { feed.value },
            courseChangesUpdated = feed,
            session = AccountSession(SignInSeries(demo = true), liveScope),
        ).also {
            runBlocking { it.refreshAndWait() }
            // Past the feed it starts with, so the next one is a change.
            awaitUntil { feed.subscriptionCount.value > 0 }
        }
    }

    /** Runs [liveScope] until [condition] holds; a refresh's reads on the IO dispatcher come back to it. */
    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (true) {
            liveDispatcher.scheduler.advanceUntilIdle()
            if (condition() || System.currentTimeMillis() >= deadline) return
            Thread.sleep(20)
        }
    }

    private val movedToTen = changes(
        row(1, "start", periods = listOf("2", "3", "4"), values = mapOf("start" to "10:00")),
        row(2, "cancelled", periods = listOf("7", "8")),
    )

    @Test
    fun `a new course changes feed brings the Live Update's next wake to the changed class`() {
        overThursdayFeed()
        assertEquals(listOf(CourseChangeFixture.at("08:55").toEpochMilli() + 1_000L), refreshWakes())

        feed.value = movedToTen
        val wake = CourseChangeFixture.at("09:45").toEpochMilli() + 1_000L
        awaitUntil { refreshWakes() == listOf(wake) }

        assertEquals(listOf(wake), refreshWakes())
    }

    @Test
    fun `a holiday choice from another device brings a refresh of its own`() {
        managerOn(AccountSession(SignInSeries(), liveScope))
        liveDispatcher.scheduler.advanceUntilIdle()

        calendar.applySyncedOverrides(setOf(1))
        awaitUntil { signInStateReads == 1 }

        assertEquals(1, signInStateReads)
    }

    // Greptile on #713: the manager reads the accent only as it refreshes, so a switch flipped
    // during a class left the old colors up until another refresh.

    /** The real manager at 09:30 on Thursday, in class, with the Live Update on and sounding for a class. */
    private fun inThursdayClass(): LiveActivityManager {
        AppClock.setOverride(
            ClockOverride(CourseChangeFixture.at("09:30").toEpochMilli(), frozen = false, savedAtRealMillis = System.currentTimeMillis())
        )
        liveUpdate.isEnabled = true
        liveUpdate.soundInClass = true
        runBlocking { dataCache.saveCourses(listOf(CourseChangeFixture.course()), testSignIn()) }
        return LiveActivityManager(
            preferences = liveUpdate,
            notifier = LiveActivityNotifier(context, liveUpdate, appPrefs, NotificationChannelRegistrar(context, appPrefs)),
            dataCache = dataCache,
            isSignedIn = {
                signInStateReads++
                signedIn
            },
            appPrefs = appPrefs,
            academicCalendar = calendar,
            boundaryScheduler = LiveActivityBoundaryScheduler(context),
            appScope = liveScope,
            session = AccountSession(SignInSeries(demo = true), liveScope),
        ).also { liveDispatcher.scheduler.advanceUntilIdle() }
    }

    private fun posted(): Notification? =
        shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(LiveActivityNotifier.NOTIFICATION_ID)

    @Test
    fun `the Live Updates gradient switch flipped during a class redraws the Live Update once, quietly`() {
        val setting = AccentSetting(appPrefs).apply {
            pickAccent(requireNotNull(AccentGradient.of(listOf(0x007AFF, 0xAF52DE))))
        }
        inThursdayClass()

        setting.gradientOnLiveActivities = true
        awaitUntil { posted() != null }
        liveDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, signInStateReads)
        // Quiet: the in-class Live Update, which sounds when it first shows, does not.
        assertEquals(NotificationCompat.GROUP_KEY_SILENT, posted()?.group)
    }

    @Test
    fun `a switch that leaves the Live Update's accent alone redraws nothing`() {
        val setting = AccentSetting(appPrefs).apply {
            pickAccent(requireNotNull(AccentGradient.of(listOf(0x007AFF, 0xAF52DE))))
        }
        inThursdayClass()

        setting.gradientOnWatch = true
        setting.gradientOnWidgets = true
        liveDispatcher.scheduler.advanceUntilIdle()

        assertEquals(0, signInStateReads)
        assertNull(posted())
    }
}
