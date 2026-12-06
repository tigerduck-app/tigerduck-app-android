@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.liveactivity

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.notification.ClassPreparingNotificationReceiver
import org.ntust.app.tigerduck.notification.ClassPreparingNotificationScheduler
import org.ntust.app.tigerduck.notification.ClassReminderAlarms
import org.ntust.app.tigerduck.notification.DeviceSkin
import org.ntust.app.tigerduck.notification.NotificationChannelRegistrar
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture
import org.ntust.app.tigerduck.util.testSignIn
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Pins self-healing boundary refresh recovery when a receiver tick throws or
 * times out, without moving a boundary due sooner; that the redraw as the
 * screen comes on chimes only for a change just crossed; and that [LiveUpdateWakeObserver] is torn down
 * whenever the Live Update stops.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiveUpdateRecoveryTest {

    /** As LiveUpdateWakeMonitor: a wake reaches the manager only while it has the observer on. */
    private class FakeWakeObserver : LiveUpdateWakeObserver {
        val states = mutableListOf<Boolean>()
        var active = false
            private set
        private var onWake: () -> Unit = {}

        override fun setActive(active: Boolean, onWake: () -> Unit) {
            states += active
            this.active = active
            this.onWake = if (active) onWake else ({})
        }

        /** The screen comes on. */
        fun wake() = onWake()
    }

    /** Class reminder alarms that arm nothing, and fail to while [failing], as a store that throws. */
    private class NoOpClassReminderAlarms : ClassReminderAlarms {
        var failing = false
        var armed = 0

        override fun scheduleAll(
            coursesByTerm: Map<String, List<Course>>,
            skippedDates: Map<String, List<String>>,
            leadTimeSec: Long,
            calendar: AcademicCalendar,
            optedInHolidayIds: Set<Int>,
            startedFor: String?,
        ): ClassReminderAlarms.Armed {
            if (failing) error("alarm store unavailable")
            armed++
            return ClassReminderAlarms.Armed(null)
        }

        override fun cancelAllTracked() = Unit
    }

    private val context: Application = RuntimeEnvironment.getApplication()
    private val appPrefs = AppPreferences(context)
    private val livePrefs = LiveActivityPreferences(context)
    private val calendar = AcademicCalendarStore(context, OkHttpClient(), appPrefs)
    private val dataCache = DataCache(context, calendar)
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val wakeObserver = FakeWakeObserver()
    private val notifier = LiveActivityNotifier(context, livePrefs, appPrefs, NotificationChannelRegistrar(context, appPrefs))
    private var signedIn = true

    private fun manager(
        series: SignInSeries = SignInSeries(demo = true),
        reminders: ClassReminderAlarms = NoOpClassReminderAlarms(),
        studentId: () -> String? = { null },
    ) = LiveActivityManager(
        preferences = livePrefs,
        notifier = notifier,
        dataCache = dataCache,
        isSignedIn = { signedIn },
        appPrefs = appPrefs,
        classPreparingScheduler = reminders,
        storedStudentId = studentId,
        academicCalendar = calendar,
        boundaryScheduler = LiveActivityBoundaryScheduler(context),
        appScope = scope,
        session = AccountSession(series, scope),
        wakeMonitor = wakeObserver,
    )

    /** The wake-up alarms armed for a refresh, by request code, in AppClock time. */
    private fun refreshWakesByCode(): Map<Int, Long> =
        shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms
            .filter {
                @Suppress("DEPRECATION")
                val operation = it.operation
                it.getType() == AlarmManager.RTC_WAKEUP &&
                    shadowOf(operation).savedIntent.action == LiveActivityBoundaryScheduler.ACTION_BOUNDARY
            }
            .associate {
                @Suppress("DEPRECATION")
                val operation = it.operation
                shadowOf(operation).requestCode to it.triggerAtMs - AppClock.realTimeFor(0L)
            }

    private fun refreshWakes(): List<Long> =
        shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms
            .filter {
                @Suppress("DEPRECATION")
                val operation = it.operation
                it.getType() == AlarmManager.RTC_WAKEUP &&
                    shadowOf(operation).savedIntent.action == LiveActivityBoundaryScheduler.ACTION_BOUNDARY
            }
            .map { it.triggerAtMs - AppClock.realTimeFor(0L) }

    @Before
    fun setUp() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val now = 1_800_000_000_000L
        AppClock.setOverride(ClockOverride(now, frozen = false, savedAtRealMillis = System.currentTimeMillis()))
    }

    @After
    fun tearDown() {
        scope.cancel()
        AppClock.setOverride(null)
    }

    @Test
    fun `a throwing boundary refresh triggers the failure retry hook`() = runBlocking {
        val manager = manager()
        livePrefs.isEnabled = true

        LiveActivityBoundaryReceiver.runBoundaryRefresh(
            refresh = { error("transient cache read error") },
            onFailure = manager::scheduleRetryAfterFailure,
        )

        val wake = refreshWakes().single()
        val expected = AppClock.nowMillis() + LIVE_UPDATE_RETRY_DELAY_MS
        assertTrue("retry at $wake, expected near $expected", kotlin.math.abs(wake - expected) < 5_000L)
    }

    @Test
    fun `a timed-out boundary refresh triggers the failure retry hook`() = runBlocking {
        val manager = manager()
        livePrefs.isEnabled = true

        LiveActivityBoundaryReceiver.runBoundaryRefresh(
            timeoutMs = 20L,
            refresh = { delay(5_000L) },
            onFailure = manager::scheduleRetryAfterFailure,
        )

        assertEquals(1, refreshWakes().size)
    }

    @Test
    fun `a succeeding boundary refresh does not trigger failure recovery`() = runBlocking {
        var failed = false

        LiveActivityBoundaryReceiver.runBoundaryRefresh(
            refresh = {},
            onFailure = { failed = true },
        )

        assertFalse(failed)
    }

    @Test
    fun `retry alarm is skipped when both live updates and class reminders are off`() {
        val manager = manager()
        livePrefs.isEnabled = false
        appPrefs.classReminderEnabled = false

        manager.scheduleRetryAfterFailure()

        assertEquals(emptyList<Long>(), refreshWakes())
    }

    @Test
    fun `retry alarm still schedules when only class reminders are on`() {
        val manager = manager()
        livePrefs.isEnabled = false
        appPrefs.classReminderEnabled = true

        manager.scheduleRetryAfterFailure()

        assertEquals(1, refreshWakes().size)
    }

    @Test
    fun `retry alarm is skipped when signed out or the session has ended`() {
        val series = SignInSeries(demo = true)
        val manager = manager(series)
        livePrefs.isEnabled = true

        signedIn = false
        manager.scheduleRetryAfterFailure()
        assertEquals(emptyList<Long>(), refreshWakes())

        signedIn = true
        series.end()
        manager.scheduleRetryAfterFailure()
        assertEquals(emptyList<Long>(), refreshWakes())
    }

    @Test
    fun `a retry never postpones a boundary alarm that comes sooner`() {
        // A minute-change refresh fails at 10:19:55 with the class's start armed for 10:20:01:
        // a retry that took the boundary alarm's place would start the class a minute late.
        val manager = manager()
        livePrefs.isEnabled = true
        val classStart = AppClock.nowMillis() + 6_000L
        LiveActivityBoundaryScheduler(context).scheduleAt(classStart)

        manager.scheduleRetryAfterFailure()

        val wakes = refreshWakes().sorted()
        assertEquals("both alarms armed: $wakes", 2, wakes.size)
        assertEquals(classStart, wakes.first())
        val retry = AppClock.nowMillis() + LIVE_UPDATE_RETRY_DELAY_MS
        assertTrue("retry at ${wakes.last()}, expected near $retry", kotlin.math.abs(wakes.last() - retry) < 5_000L)
    }

    @Test
    fun `a refresh that succeeds after a failed one takes the retry down and keeps its boundary`() {
        // The minute refresh at 09:01:01 fails; the next refresh, at 09:02, succeeds before the
        // retry is due and arms the class start, so the retry would only wake the phone again.
        val manager = showClassComing(at = "09:01")
        runBlocking {
            LiveActivityBoundaryReceiver.runBoundaryRefresh(
                refresh = { error("transient cache read error") },
                onFailure = manager::scheduleRetryAfterFailure,
            )
        }
        assertTrue("retry armed", LiveActivityBoundaryScheduler.RETRY_REQUEST_CODE in refreshWakesByCode())

        setClock("09:02")
        runBlocking { manager.refreshAndWait() }

        val wakes = refreshWakesByCode()
        assertFalse("retry still armed: $wakes", LiveActivityBoundaryScheduler.RETRY_REQUEST_CODE in wakes)
        assertEquals(
            "boundary at the class start",
            CourseChangeFixture.at("09:10:01").toEpochMilli(),
            wakes[LiveActivityBoundaryScheduler.REQUEST_CODE],
        )
    }

    /**
     * A 09:10 class with its reminder 20 minutes ahead and the Live Update's 15, so the next
     * boundary after 08:40 is 08:55, past the 08:50 reminder; at [at], with the account read by
     * [account] and the reminders armed by [reminders].
     */
    private fun remindersOwed(at: String, reminders: ClassReminderAlarms, account: () -> String?): LiveActivityManager {
        runBlocking { dataCache.saveCourses(listOf(CourseChangeFixture.course()), testSignIn()) }
        livePrefs.classPreparingLeadTimeSec = 15 * 60
        appPrefs.classReminderEnabled = true
        appPrefs.classReminderLeadMinutes = 20
        setClock(at)
        return manager(reminders = reminders, studentId = account)
    }

    /** The class reminders armed, by their class's start. */
    private fun reminderAlarms(): List<Long> =
        shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.mapNotNull {
            @Suppress("DEPRECATION")
            val operation = it.operation
            shadowOf(operation).savedIntent.getLongExtra(ClassPreparingNotificationReceiver.EXTRA_START_MS, 0L).takeIf { start -> start > 0L }
        }

    private val retryArmed: Boolean
        get() = LiveActivityBoundaryScheduler.RETRY_REQUEST_CODE in refreshWakesByCode()

    @Test
    fun `a refresh that cannot arm the class reminders keeps the retry, and only a whole one takes it down`() {
        livePrefs.isEnabled = true
        var account: () -> String? = { "B00015999" }
        val reminders = NoOpClassReminderAlarms().apply { failing = true }
        val manager = remindersOwed(at = "08:40", reminders) { account() }

        // 08:40: arming the reminders fails, and the boundary receiver leaves a retry.
        runBlocking {
            LiveActivityBoundaryReceiver.runBoundaryRefresh(
                refresh = manager::refreshAndWait,
                onFailure = manager::scheduleRetryAfterFailure,
            )
        }
        assertTrue("retry armed", retryArmed)

        // 08:40:30: the store is back, but the account cannot be read, so the reminders are
        // skipped while the Live Update's part goes through. The 08:50 reminder is still owed.
        reminders.failing = false
        account = { error("keystore unavailable") }
        setClock("08:40:30")
        runBlocking { manager.refreshAndWait() }
        assertTrue("retry taken down with the reminders unarmed", retryArmed)

        // 08:41: everything goes through, the reminders with it.
        account = { "B00015999" }
        setClock("08:41")
        runBlocking { manager.refreshAndWait() }
        assertEquals(1, reminders.armed)
        assertFalse("retry still armed after a whole refresh", retryArmed)
    }

    @Test
    fun `with the Live Update off, a refresh that cannot read the account keeps a retry for the reminders`() {
        livePrefs.isEnabled = false
        val manager = remindersOwed(at = "08:40", NoOpClassReminderAlarms()) { error("keystore unavailable") }

        runBlocking { manager.refreshAndWait() }

        assertTrue("no retry for the reminders", retryArmed)
    }

    @Test
    fun `reminders the scheduler skips for an account it cannot read keep the retry`() {
        // The real scheduler reads the student again as it arms. Here the manager's read works
        // and the scheduler's fails, so nothing is armed and the 08:50 reminder is still owed.
        livePrefs.isEnabled = true
        var schedulerRead: () -> String? = { error("keystore unavailable") }
        val scheduler = ClassPreparingNotificationScheduler(context, storedStudentId = { schedulerRead() })
        val manager = remindersOwed(at = "08:40", scheduler) { "B00015999" }
        // An earlier arming failed and left a retry.
        manager.scheduleRetryAfterFailure()

        setClock("08:40:30")
        runBlocking { manager.refreshAndWait() }
        assertEquals("armed with the account unreadable", emptyList<Long>(), reminderAlarms())
        assertTrue("retry taken down with no reminder armed", retryArmed)

        schedulerRead = { "B00015999" }
        setClock("08:41")
        runBlocking { manager.refreshAndWait() }
        assertTrue("the 09:10 class's reminder", CourseChangeFixture.at("09:10").toEpochMilli() in reminderAlarms())
        assertFalse("retry still armed after a whole refresh", retryArmed)
    }

    @Test
    fun `waking to a class that began while the screen was off redraws it without a chime`() {
        showClassComing(at = "09:00")

        // The boundary alarm at 09:10:01 held back while the phone slept; the screen comes on at 09:30.
        val inClass = wakeAt("09:30")

        assertEquals("chimed for a class that began while the screen was off", NotificationCompat.GROUP_KEY_SILENT, inClass.group)
    }

    @Test
    fun `a wake held back until just after the class starts still chimes for it`() {
        // Android 14 holds a screen-on for a cached process: the screen came on at 09:09, and the
        // broadcast lands at 09:10:05, as other work starts the process just after the class began.
        showClassComing(at = "09:09")

        val inClass = wakeAt("09:10:05")

        assertNotEquals("silent for a class that began with the screen on", NotificationCompat.GROUP_KEY_SILENT, inClass.group)
    }

    @Test
    fun `an overdue progress tick does not silence the next class coming as this one ends`() {
        // Compilers runs 09:10–10:00, Networks 10:20–11:10, and Networks is shown coming 25
        // minutes ahead, so from 10:00 as Compilers ends. In class at 09:51, the progress bar's
        // tick is armed for 09:53:01; the phone sleeps holding it, and the screen comes on at
        // 10:00:05, five seconds into the new scenario, with the tick seven minutes overdue.
        showClassComing(
            at = "09:51",
            leadMinutes = 25,
            courses = listOf(
                CourseChangeFixture.course(listOf("2")),
                CourseChangeFixture.course(listOf("3")).copy(courseNo = "CC901", courseName = "Networks"),
            ),
        )

        val preparing = wakeAt("10:00:05", R.string.live_activity_status_class_preparing)

        assertNotEquals("silent for a class coming as the last one ended", NotificationCompat.GROUP_KEY_SILENT, preparing.group)
    }

    @Test
    fun `a wake on a phone whose island runs its own clock redraws nothing`() {
        // No static countdown to keep fresh, so the manager never turns the observer on.
        showClassComing(at = "09:00", staticCountdown = false)
        val before = requireNotNull(posted())
        assertFalse("observer on", wakeObserver.active)

        setClock("09:30")
        wakeObserver.wake()
        awaitUntil(timeoutMs = 1_000) { posted() !== before }

        assertSame("redrawn on a wake while the observer was off", before, posted())
    }

    /**
     * Posts the Live Update at [at] over [courses], by default the Thursday class at 09:10, shown
     * coming [leadMinutes] ahead, with every scenario's sound on and class reminders off. With
     * [staticCountdown], on a phone whose island shows the countdown as text (a vivo on Android
     * 16, promotion granted), for which the manager turns the wake observer on.
     */
    private fun showClassComing(
        at: String,
        leadMinutes: Long = 15,
        courses: List<Course> = listOf(CourseChangeFixture.course()),
        staticCountdown: Boolean = true,
    ): LiveActivityManager {
        if (staticCountdown) {
            notifier.deviceSkin = DeviceSkin(36, "vivo", "vivo", oneUiVersion = null, hyperOsVersion = null, vivoOverseas = false)
            notifier.canPromote = { true }
        }
        runBlocking { dataCache.saveCourses(courses, testSignIn()) }
        livePrefs.isEnabled = true
        livePrefs.showClassPreparing = true
        livePrefs.classPreparingLeadTimeSec = leadMinutes * 60
        livePrefs.soundInClass = true
        livePrefs.soundClassPreparing = true
        appPrefs.classReminderEnabled = false
        setClock(at)
        val manager = manager().also { dispatcher.scheduler.advanceUntilIdle() }
        runBlocking { manager.refreshAndWait() }
        return manager
    }

    /** Runs what the manager asked to run as the screen comes on, at [time], and returns what it posts, which shows [status]. */
    private fun wakeAt(time: String, status: Int = R.string.live_activity_status_in_class): Notification {
        val before = requireNotNull(posted())
        assertTrue("the manager left the observer off", wakeObserver.active)
        setClock(time)
        wakeObserver.wake()
        awaitUntil { posted() !== before }

        val after = requireNotNull(posted())
        val expected = notifier.localizedContext().getString(status)
        val text = after.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue("expected $expected: $text", text.startsWith(expected))
        return after
    }

    private fun setClock(time: String) = AppClock.setOverride(
        ClockOverride(CourseChangeFixture.at(time).toEpochMilli(), frozen = false, savedAtRealMillis = System.currentTimeMillis())
    )

    private fun posted(): Notification? =
        shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(LiveActivityNotifier.NOTIFICATION_ID)

    /** Runs [scope] until [condition] holds; a refresh's reads on the IO dispatcher come back to it. */
    private fun awaitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            dispatcher.scheduler.advanceUntilIdle()
            if (condition() || System.currentTimeMillis() >= deadline) return
            Thread.sleep(20)
        }
    }

    @Test
    fun `stop and disabled refresh both deactivate the wake observer`() = runBlocking {
        val manager = manager()
        livePrefs.isEnabled = false

        manager.refreshAndWait()
        manager.stop()

        assertTrue(wakeObserver.states.isNotEmpty())
        assertTrue(wakeObserver.states.all { !it })
    }

    @Test
    fun `a sign-out racing with a refresh deactivates the wake observer in finally`() = runBlocking {
        val series = SignInSeries(demo = true)
        val manager = LiveActivityManager(
            preferences = livePrefs,
            notifier = LiveActivityNotifier(context, livePrefs, appPrefs, NotificationChannelRegistrar(context, appPrefs)),
            dataCache = dataCache,
            isSignedIn = { signedIn },
            appPrefs = appPrefs,
            classPreparingScheduler = NoOpClassReminderAlarms(),
            academicCalendar = calendar,
            boundaryScheduler = LiveActivityBoundaryScheduler(context),
            appScope = scope,
            courseChanges = {
                series.end()
                org.ntust.app.tigerduck.shared.timeline.CourseChanges.EMPTY
            },
            session = AccountSession(series, scope),
            wakeMonitor = wakeObserver,
        )
        livePrefs.isEnabled = true

        manager.refreshAndWait()

        assertEquals(listOf(false), wakeObserver.states)
    }
}
