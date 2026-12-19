@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.liveactivity

import android.Manifest
import android.app.AlarmManager
import android.app.Application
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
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
 * times out, without moving a boundary due sooner, and that no alarm is left
 * armed whenever the Live Update stops.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiveUpdateRecoveryTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val appPrefs = AppPreferences(context)
    private val livePrefs = LiveActivityPreferences(context)
    private val calendar = AcademicCalendarStore(context, OkHttpClient(), appPrefs)
    private val dataCache = DataCache(context, calendar)
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val notifier = LiveActivityNotifier(context, livePrefs, appPrefs, NotificationChannelRegistrar(context, appPrefs))
    private var signedIn = true

    private fun manager(series: SignInSeries = SignInSeries(demo = true)) = LiveActivityManager(
        preferences = livePrefs,
        notifier = notifier,
        dataCache = dataCache,
        isSignedIn = { signedIn },
        appPrefs = appPrefs,
        academicCalendar = calendar,
        boundaryScheduler = LiveActivityBoundaryScheduler(context),
        appScope = scope,
        session = AccountSession(series, scope),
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
    fun `retry alarm is skipped with the Live Update off`() {
        val manager = manager()
        livePrefs.isEnabled = false

        manager.scheduleRetryAfterFailure()

        assertEquals(emptyList<Long>(), refreshWakes())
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
        // A refresh at 09:01:01 fails; the next refresh, at 09:02, succeeds before the retry is
        // due and arms the class start, so the retry would only wake the phone again.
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

    @Test
    fun `with the Live Update turned off, a refresh takes down a retry an earlier failure left`() {
        val manager = manager()
        livePrefs.isEnabled = true
        manager.scheduleRetryAfterFailure()
        assertTrue("retry armed", LiveActivityBoundaryScheduler.RETRY_REQUEST_CODE in refreshWakesByCode())

        livePrefs.isEnabled = false
        runBlocking { manager.refreshAndWait() }

        assertEquals(emptyMap<Int, Long>(), refreshWakesByCode())
    }

    /**
     * Posts the Live Update at [at] over [courses], by default the Thursday class at 09:10, shown
     * coming [leadMinutes] ahead, with every scenario's sound on.
     */
    private fun showClassComing(
        at: String,
        leadMinutes: Long = 15,
        courses: List<Course> = listOf(CourseChangeFixture.course()),
    ): LiveActivityManager {
        runBlocking { dataCache.saveCourses(courses, testSignIn()) }
        livePrefs.isEnabled = true
        livePrefs.showClassPreparing = true
        livePrefs.classPreparingLeadTimeSec = leadMinutes * 60
        livePrefs.soundInClass = true
        livePrefs.soundClassPreparing = true
        setClock(at)
        val manager = manager().also { dispatcher.scheduler.advanceUntilIdle() }
        runBlocking { manager.refreshAndWait() }
        return manager
    }

    private fun setClock(time: String) = AppClock.setOverride(
        ClockOverride(CourseChangeFixture.at(time).toEpochMilli(), frozen = false, savedAtRealMillis = System.currentTimeMillis())
    )

    @Test
    fun `stop takes down every alarm the Live Update armed`() = runBlocking {
        val manager = showClassComing(at = "09:01")
        assertTrue("boundary armed", refreshWakes().isNotEmpty())

        manager.stop()

        assertEquals(emptyList<Long>(), refreshWakes())
    }

    @Test
    fun `a sign-out racing with a refresh takes down what it armed in finally`() = runBlocking {
        val series = SignInSeries(demo = true)
        val manager = LiveActivityManager(
            preferences = livePrefs,
            notifier = LiveActivityNotifier(context, livePrefs, appPrefs, NotificationChannelRegistrar(context, appPrefs)),
            dataCache = dataCache,
            isSignedIn = { signedIn },
            appPrefs = appPrefs,
            academicCalendar = calendar,
            boundaryScheduler = LiveActivityBoundaryScheduler(context),
            appScope = scope,
            courseChanges = {
                series.end()
                org.ntust.app.tigerduck.shared.timeline.CourseChanges.EMPTY
            },
            session = AccountSession(series, scope),
        )
        livePrefs.isEnabled = true

        manager.refreshAndWait()

        assertEquals(emptyList<Long>(), refreshWakes())
    }
}
