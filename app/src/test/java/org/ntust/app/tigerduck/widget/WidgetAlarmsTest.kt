package org.ntust.app.tigerduck.widget

import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Looper
import dagger.hilt.internal.GeneratedComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.analytics.testAnalyticsLogger
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor
import org.ntust.app.tigerduck.notification.EntryPointApplication
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.ntust.app.tigerduck.util.testSignIn
import org.ntust.app.tigerduck.widget.receivers.TodayLightWidgetReceiver
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZonedDateTime

/** The class widgets' alarms are there only while a class widget is, so that no class wakes the phone to draw nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(application = EntryPointApplication::class)
class WidgetAlarmsTest {

    private val app = RuntimeEnvironment.getApplication() as EntryPointApplication
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val calendar = AcademicCalendarStore(app, OkHttpClient(), AppPreferences(app))
    private val scheduler = WidgetBoundaryScheduler(app, calendar)
    private val courses = listOf(Course.fromSchedule("CS1001301", "Calculus", schedule = mapOf(1 to listOf("3"))))
    private val updater by lazy {
        WidgetUpdater(
            context = app,
            dataCache = DataCache(app, calendar).also { runBlocking { it.saveCourses(courses, testSignIn()) } },
            boundaryScheduler = scheduler,
            analyticsLogger = testAnalyticsLogger(app),
            scope = scope,
            uiLanguage = UiLanguageMonitor(emptyFlow(), Build.VERSION_CODES.R),
        )
    }

    @Before
    fun freezeClock() {
        // A Monday morning, before the class above.
        val monday = ZonedDateTime.of(2026, 10, 12, 7, 0, 0, 0, AppConstants.TAIPEI_ZONE)
        AppClock.setOverride(ClockOverride(monday.toInstant().toEpochMilli(), frozen = true, savedAtRealMillis = 0L))
    }

    @After
    fun tearDown() {
        scope.cancel()
        AppClock.setOverride(null)
    }

    private fun alarms(): Int = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.size

    @Test
    fun `with no class widget placed a redraw and a reboot arm nothing`() = runBlocking {
        updater.updateAll()
        assertEquals(0, alarms())

        updater.armBoundaries()
        assertEquals(0, alarms())
    }

    @Test
    fun `alarms left by a class widget since removed, or by an older version, are dropped`() = runBlocking {
        scheduler.scheduleForToday(courses, ticking = true)
        assertEquals(2, alarms())

        updater.armBoundaries()

        assertEquals(0, alarms())
    }

    /** The system takes the widget off its list, then tells its receiver. */
    @Test
    fun `the last class widget's removal drops the alarms`() {
        app.component = object : ClassWidgetEntryPoint, GeneratedComponent {
            override fun widgetUpdater() = updater
        }
        scheduler.scheduleForToday(courses, ticking = true)
        assertEquals(2, alarms())
        val deleted = AppWidgetManager.ACTION_APPWIDGET_DELETED
        app.registerReceiver(TodayLightWidgetReceiver(), IntentFilter(deleted))

        app.sendBroadcast(Intent(deleted).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 41))
        shadowOf(Looper.getMainLooper()).idle()

        val deadline = System.currentTimeMillis() + 5_000
        while (alarms() > 0 && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertEquals(0, alarms())
    }

    @Test
    fun `with a class widget placed a redraw and a reboot arm the boundary and the class hours`() = runBlocking {
        WidgetRedraws(app)

        updater.armBoundaries()
        assertEquals(2, alarms())

        // A reboot drops every alarm; the boot receiver arms them again.
        scheduler.cancel()
        assertEquals(0, alarms())
        updater.armBoundaries()
        assertEquals(2, alarms())
    }
}
