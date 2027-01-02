package org.ntust.app.tigerduck.widget

import android.app.AlarmManager
import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.runComposition
import androidx.glance.state.PreferencesGlanceStateDefinition
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.analytics.testAnalyticsLogger
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CourseNameScale
import org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor
import org.ntust.app.tigerduck.data.sharing.ClassTableShareCode
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.util.testSignIn
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The class table choice as the system sees it: which widgets offer the configuration, which
 * table each widget asks the loader for, and the redraw a change to the imported people brings.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WidgetClassTableWiringTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs = AppPreferences(app).apply { appLanguage = "en" }

    @Before
    fun freezeClock() {
        // A Monday morning, before the class below.
        val monday = ZonedDateTime.of(2026, 10, 12, 7, 0, 0, 0, AppConstants.TAIPEI_ZONE)
        AppClock.setOverride(ClockOverride(monday.toInstant().toEpochMilli(), frozen = true, savedAtRealMillis = 0L))
    }

    @After
    fun tearDown() {
        scope.cancel()
        AppClock.setOverride(null)
    }

    private val providers: List<ActivityInfo> =
        app.packageManager
            .getPackageInfo(app.packageName, PackageManager.GET_RECEIVERS or PackageManager.GET_META_DATA)
            .receivers
            .orEmpty()
            .filter { it.metaData?.containsKey(AppWidgetManager.META_DATA_APPWIDGET_PROVIDER) == true }

    /** The provider's configuration activity and its widget features. */
    private fun ActivityInfo.configuration(): Pair<String?, Int> {
        val xml = app.resources.getXml(metaData.getInt(AppWidgetManager.META_DATA_APPWIDGET_PROVIDER))
        while (xml.next() != org.xmlpull.v1.XmlPullParser.START_TAG) { /* skip to the root element */ }
        return xml.getAttributeValue(ANDROID_NS, "configure") to xml.getAttributeIntValue(ANDROID_NS, "widgetFeatures", 0)
    }

    @Test
    fun `Today and Week offer the choice once placed, and Next Class and the library do not`() {
        val optional = AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE or
            AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL
        providers.forEach { provider ->
            val receiver = Class.forName(provider.name).getDeclaredConstructor().newInstance() as GlanceAppWidgetReceiver
            val showsChoice = (receiver.glanceAppWidget as? BaseClassTableWidget)?.showsChosenTable == true
            val (configure, features) = provider.configuration()

            assertEquals(provider.name, provider.name in WidgetClassTable.receivers, showsChoice)
            if (showsChoice) {
                assertEquals(provider.name, WidgetClassTableActivity::class.java.name, configure)
                assertEquals(provider.name, optional, features and optional)
            } else {
                assertNull(provider.name, configure)
            }
        }
        assertEquals(4, WidgetClassTable.receivers.size)
    }

    @Test
    fun `the configuration takes only this app's Today and Week widgets`() {
        val today = ComponentName(app, WidgetClassTable.receivers.first())

        assertTrue(WidgetClassTable.takesChoice(today, app.packageName))
        assertFalse(WidgetClassTable.takesChoice(ComponentName("org.example.other", today.className), app.packageName))
        assertFalse(
            WidgetClassTable.takesChoice(
                ComponentName(app, "org.ntust.app.tigerduck.widget.receivers.NextClassLightWidgetReceiver"),
                app.packageName,
            ),
        )
        assertFalse(WidgetClassTable.takesChoice(null, app.packageName))
    }

    /** The person [layout]'s widget asks the loader for first when it is set to "ming". */
    @OptIn(ExperimentalGlanceApi::class)
    private fun personAskedFor(layout: WidgetLayout): String? = runBlocking {
        val asked = CompletableDeferred<String?>()
        shadowOf(AppWidgetManager.getInstance(app))
            .addBoundWidget(31, AppWidgetProviderInfo().apply { provider = ComponentName(app, WidgetClassTable.receivers.first()) })
        val id = GlanceAppWidgetManager(app).getGlanceIdBy(31)
        updateAppWidgetState(app, id) { it[WidgetClassTable.PersonKey] = "ming" }
        val widget = object : BaseClassTableWidget(
            layout,
            SizeMode.Single,
            preferencesOf = { prefs },
            loadState = { _, personId ->
                asked.complete(personId)
                emptyState()
            },
        ) {}
        // One task at a time, as Glance's own session runs on the main thread: on Dispatchers.Default
        // itself, the recomposer changed the widget's tree while the session copied it on another
        // thread, a ConcurrentModificationException in RemoteViewsRoot.copy (#954).
        val drawing = launch(Dispatchers.Default.limitedParallelism(1)) {
            widget.runComposition(app, id).collect {}
        }
        try {
            withTimeout(10_000) { asked.await() }
        } finally {
            drawing.cancel()
        }
    }

    @Test
    fun `Today and Week load the table they were set to, and Next Class the user's own`() {
        assertEquals("ming", personAskedFor(WidgetLayout.Today))
        assertEquals("ming", personAskedFor(WidgetLayout.Week))
        assertNull(personAskedFor(WidgetLayout.NextClass))
    }

    @Test
    fun `a change to the imported people redraws the widgets`() = runBlocking {
        val calendar = AcademicCalendarStore(app, OkHttpClient(), prefs)
        val cache = DataCache(app, calendar)
        cache.saveCourses(listOf(Course.fromSchedule("CS1001301", "Calculus", schedule = mapOf(1 to listOf("3")))), testSignIn())
        val store = ImportedClassTableStore({ ImportedClassTableStore.fileIn(app) }, { null }, Dispatchers.IO)
        WidgetUpdater(
            context = app,
            dataCache = cache,
            boundaryScheduler = WidgetBoundaryScheduler(app, calendar),
            analyticsLogger = testAnalyticsLogger(app),
            scope = scope,
            uiLanguage = UiLanguageMonitor(emptyFlow(), Build.VERSION_CODES.R),
            importedClassTables = store,
        )
        val redraws = WidgetRedraws(app)
        Thread.sleep(500)
        assertEquals(0, redraws.count())

        val code = ClassTableShareCode(
            ClassTableShareCode.Format.TIGER_DUCK, "B11300001", null, listOf(ClassTableShareCode.Term("1151", listOf("ZZ1001301"))),
        )
        store.add(code, "Ming", emptyMap())

        assertTrue(redraws.await())
    }

    @Test
    fun `another course name size redraws the widgets, and they hold it to what they are laid out for`() = runBlocking {
        val calendar = AcademicCalendarStore(app, OkHttpClient(), prefs)
        WidgetUpdater(
            context = app,
            dataCache = DataCache(app, calendar),
            boundaryScheduler = WidgetBoundaryScheduler(app, calendar),
            analyticsLogger = testAnalyticsLogger(app),
            scope = scope,
            uiLanguage = UiLanguageMonitor(emptyFlow(), Build.VERSION_CODES.R),
            courseNameScales = prefs.courseNameScaleShown,
        )
        val redraws = WidgetRedraws(app)
        Thread.sleep(500)
        assertEquals(0, redraws.count())

        prefs.courseNameScale = 2f

        assertTrue(redraws.await())
        assertEquals(listOf(0.8f, 0.8f, 1f, 1.6f, 1.6f), listOf(0.5f, 0.8f, 1f, 1.6f, 2f).map(CourseNameScale::forWidgets))
    }

    @Test
    fun `after a reboot the boundaries of a table a placed widget shows are armed too`() = runBlocking {
        val calendar = AcademicCalendarStore(app, OkHttpClient(), prefs)
        val cache = DataCache(app, calendar)
        // The user's class is Monday 10:20; Ming's, shown on a placed Today widget, 08:10.
        cache.saveCourses(listOf(Course.fromSchedule("CS1001301", "Calculus", schedule = mapOf(1 to listOf("3")))), testSignIn())
        val semester = cache.currentSemesterCode()
        val store = ImportedClassTableStore({ ImportedClassTableStore.fileIn(app) }, { null }, Dispatchers.IO)
        val code = ClassTableShareCode(
            ClassTableShareCode.Format.TIGER_DUCK, "B11300001", null, listOf(ClassTableShareCode.Term(semester, listOf("ZZ1001301"))),
        )
        val ming = store.add(
            code, "Ming", mapOf(semester to listOf(Course.fromSchedule("ZZ1001301", "Early", schedule = mapOf(1 to listOf("1"))))),
        )!!
        val today = AppWidgetProviderInfo().apply { provider = ComponentName(app, WidgetClassTable.receivers.first()) }
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(41, today)
        updateAppWidgetState(app, GlanceAppWidgetManager(app).getGlanceIdBy(41)) { it[WidgetClassTable.PersonKey] = ming.id }
        val updater = WidgetUpdater(
            context = app,
            dataCache = cache,
            boundaryScheduler = WidgetBoundaryScheduler(app, calendar),
            analyticsLogger = testAnalyticsLogger(app),
            scope = scope,
            uiLanguage = UiLanguageMonitor(emptyFlow(), Build.VERSION_CODES.R),
            importedClassTables = store,
        )
        val realNow = System.currentTimeMillis()

        updater.armBoundaries()

        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
        val boundary = alarms.single { it.getType() == AlarmManager.RTC_WAKEUP }
        assertEquals(70.0, (boundary.triggerAtMs - realNow) / 60_000.0, 1.0)
        // And the class hours' redraws, a class widget being placed: from 08:00, the hour Ming's class starts in.
        val tick = alarms.single { it.getType() == AlarmManager.RTC }
        assertEquals(60.0, (tick.triggerAtMs - realNow) / 60_000.0, 1.0)
    }

    /**
     * A classmate imported, then paired with in place, keeps the widget set to them: their entry
     * now has the pairing's id, which the widget's stored choice must name too.
     */
    @Test
    fun `a widget set to an imported class table that became a pen pal is set to the pen pal`() = runBlocking {
        val calendar = AcademicCalendarStore(app, OkHttpClient(), prefs)
        val today = AppWidgetProviderInfo().apply { provider = ComponentName(app, WidgetClassTable.receivers.first()) }
        val week = AppWidgetProviderInfo().apply { provider = ComponentName(app, WidgetClassTable.receivers.last()) }
        val host = shadowOf(AppWidgetManager.getInstance(app))
        host.addBoundWidget(51, today)
        host.addBoundWidget(52, week)
        host.addBoundWidget(53, today)
        val glance = GlanceAppWidgetManager(app)
        updateAppWidgetState(app, glance.getGlanceIdBy(51)) { it[WidgetClassTable.PersonKey] = "copy" }
        updateAppWidgetState(app, glance.getGlanceIdBy(52)) { it[WidgetClassTable.PersonKey] = "copy" }
        updateAppWidgetState(app, glance.getGlanceIdBy(53)) { it[WidgetClassTable.PersonKey] = "someone" }
        val updater = WidgetUpdater(
            context = app,
            dataCache = DataCache(app, calendar),
            boundaryScheduler = WidgetBoundaryScheduler(app, calendar),
            analyticsLogger = testAnalyticsLogger(app),
            scope = scope,
            uiLanguage = UiLanguageMonitor(emptyFlow(), Build.VERSION_CODES.R),
        )
        suspend fun chosen(id: Int) =
            getAppWidgetState(app, PreferencesGlanceStateDefinition, glance.getGlanceIdBy(id))[WidgetClassTable.PersonKey]

        updater.followReplaced(mapOf("copy" to "pairing"))

        assertEquals("pairing", chosen(51))
        assertEquals("pairing", chosen(52))
        assertEquals("a widget set to someone else stays", "someone", chosen(53))
    }

    /**
     * The list change that turns a classmate into a pen pal redraws the widgets too, beside the
     * remap: a redraw that read a widget's choice before the remap landed must not arm the class
     * boundaries from the old id, which names no one, after the remap's own redraw armed them.
     */
    @Test
    fun `a redraw arms the boundaries of the table a widget names as it arms, after a remap landed meanwhile`() = runBlocking {
        val calendar = AcademicCalendarStore(app, OkHttpClient(), prefs)
        val cache = DataCache(app, calendar)
        // The user's class is Monday 10:20; the pen pal's, 08:10.
        cache.saveCourses(listOf(Course.fromSchedule("CS1001301", "Calculus", schedule = mapOf(1 to listOf("3")))), testSignIn())
        val semester = cache.currentSemesterCode()
        val store = ImportedClassTableStore({ ImportedClassTableStore.fileIn(app) }, { null }, Dispatchers.IO)
        val code = ClassTableShareCode(
            ClassTableShareCode.Format.TIGER_DUCK, "B11300001", null, listOf(ClassTableShareCode.Term(semester, listOf("ZZ1001301"))),
        )
        val penPal = store.add(
            code, "Ming", mapOf(semester to listOf(Course.fromSchedule("ZZ1001301", "Early", schedule = mapOf(1 to listOf("1"))))),
        )!!
        val today = AppWidgetProviderInfo().apply { provider = ComponentName(app, WidgetClassTable.receivers.first()) }
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(61, today)
        val glanceId = GlanceAppWidgetManager(app).getGlanceIdBy(61)
        updateAppWidgetState(app, glanceId) { it[WidgetClassTable.PersonKey] = "copy" }
        // The remap lands once this redraw has read every widget's choice, as its broadcast goes out.
        val remapping = object : ContextWrapper(app) {
            override fun sendBroadcast(intent: Intent) {
                runBlocking { updateAppWidgetState(app, glanceId) { it[WidgetClassTable.PersonKey] = penPal.id } }
                super.sendBroadcast(intent)
            }
        }
        val updater = WidgetUpdater(
            context = remapping,
            dataCache = cache,
            boundaryScheduler = WidgetBoundaryScheduler(app, calendar),
            analyticsLogger = testAnalyticsLogger(app),
            scope = scope,
            uiLanguage = UiLanguageMonitor(emptyFlow(), Build.VERSION_CODES.R),
            importedClassTables = store,
        )
        val realNow = System.currentTimeMillis()

        updater.updateAll()

        val boundary = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
            .single { it.getType() == AlarmManager.RTC_WAKEUP }
        assertEquals("the pen pal's 08:10 class", 70.0, (boundary.triggerAtMs - realNow) / 60_000.0, 1.0)
    }

    /**
     * An arming that read the old id and is still arming when the remap's own arming comes must
     * finish first: the other then reads the new id, and arms last.
     */
    @Test
    fun `an arming that read a widget's old id never arms after one that read the new id`() = runBlocking {
        val calendar = AcademicCalendarStore(app, OkHttpClient(), prefs)
        val cache = DataCache(app, calendar)
        cache.saveCourses(listOf(Course.fromSchedule("CS1001301", "Calculus", schedule = mapOf(1 to listOf("3")))), testSignIn())
        val semester = cache.currentSemesterCode()
        val store = ImportedClassTableStore({ ImportedClassTableStore.fileIn(app) }, { null }, Dispatchers.IO)
        val code = ClassTableShareCode(
            ClassTableShareCode.Format.TIGER_DUCK, "B11300001", null, listOf(ClassTableShareCode.Term(semester, listOf("ZZ1001301"))),
        )
        val penPal = store.add(
            code, "Ming", mapOf(semester to listOf(Course.fromSchedule("ZZ1001301", "Early", schedule = mapOf(1 to listOf("1"))))),
        )!!
        val today = AppWidgetProviderInfo().apply { provider = ComponentName(app, WidgetClassTable.receivers.first()) }
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(71, today)
        val glanceId = GlanceAppWidgetManager(app).getGlanceIdBy(71)
        updateAppWidgetState(app, glanceId) { it[WidgetClassTable.PersonKey] = "copy" }
        // The first arming is held inside the scheduler, after it read the widget's choice.
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        val armings = AtomicInteger()
        val scheduler = WidgetBoundaryScheduler(app, calendar) {
            if (armings.getAndIncrement() == 0) {
                holding.countDown()
                check(release.await(30, TimeUnit.SECONDS)) { "the held arming was never released" }
            }
            CourseChanges.EMPTY
        }
        val updater = WidgetUpdater(
            context = app,
            dataCache = cache,
            boundaryScheduler = scheduler,
            analyticsLogger = testAnalyticsLogger(app),
            scope = scope,
            uiLanguage = UiLanguageMonitor(emptyFlow(), Build.VERSION_CODES.R),
            importedClassTables = store,
        )
        val realNow = System.currentTimeMillis()

        val stale = async(Dispatchers.Default) { updater.armBoundaries() }
        assertTrue(holding.await(30, TimeUnit.SECONDS))
        updateAppWidgetState(app, glanceId) { it[WidgetClassTable.PersonKey] = penPal.id }
        val fresh = async(Dispatchers.Default) { updater.armBoundaries() }
        // Unheld, it would arm now; it waits for the held one instead.
        withTimeoutOrNull(1_000) { fresh.await() }
        release.countDown()
        stale.await()
        fresh.await()

        val boundary = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
            .single { it.getType() == AlarmManager.RTC_WAKEUP }
        assertEquals("the pen pal's 08:10 class", 70.0, (boundary.triggerAtMs - realNow) / 60_000.0, 1.0)
    }

    private fun emptyState() = WidgetState(
        courses = emptyList(),
        activeWeekdays = (1..5).toList(),
        activePeriodIds = emptyList(),
        currentWeekday = 1,
        currentMinuteOfDay = 7 * 60,
        isLoggedIn = true,
        isQuietToday = false,
        ongoingBlocks = emptyList(),
        nextTodayBlock = null,
        tomorrowFirstCourseNo = null,
        tomorrowFirstCourseWeekday = null,
        tomorrowFirstCoursePeriodId = null,
        courseColors = emptyMap(),
        courseNameScale = 1f,
    )

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}
