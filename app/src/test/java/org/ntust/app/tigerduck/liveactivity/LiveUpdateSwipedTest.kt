package org.ntust.app.tigerduck.liveactivity

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.os.Looper
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.notification.NotificationChannelRegistrar
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.at
import org.ntust.app.tigerduck.util.manifestReceiver
import org.ntust.app.tigerduck.util.testSignIn
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Date

/**
 * From the swipe the system tells of to what shows next, through the manifest's receivers: it comes
 * at once and without a sound, in the process that posted and in one the swipe started.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiveUpdateSwipedTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val appPrefs = AppPreferences(context)
    private val livePrefs = LiveActivityPreferences(context)
    private val calendar = AcademicCalendarStore(context, OkHttpClient(), appPrefs)
    private val dataCache = DataCache(context, calendar)
    private val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher())

    @Before
    fun setUp() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        livePrefs.isEnabled = true
        livePrefs.soundInClass = true
        // Thursday 09:01, nine minutes before the class.
        AppClock.setOverride(ClockOverride(at("09:01").toEpochMilli(), frozen = false, savedAtRealMillis = System.currentTimeMillis()))
    }

    @After
    fun tearDown() {
        scope.cancel()
        AppClock.setOverride(null)
    }

    /** The app's process as it starts: its receivers over a manager that has posted nothing. */
    private fun newProcess(): LiveActivityManager {
        val manager = LiveActivityManager(
            preferences = livePrefs,
            notifier = LiveActivityNotifier(context, livePrefs, appPrefs, NotificationChannelRegistrar(context, appPrefs)),
            dataCache = dataCache,
            isSignedIn = { true },
            appPrefs = appPrefs,
            academicCalendar = calendar,
            boundaryScheduler = LiveActivityBoundaryScheduler(context),
            appScope = scope,
            session = AccountSession(SignInSeries(), scope),
        )
        context.manifestReceiver<LiveUpdateDismissedReceiver> { preferences = livePrefs }
        context.manifestReceiver<LiveActivityBoundaryReceiver> { liveActivityManager = manager }
        return manager
    }

    private fun due(id: String, time: String) =
        Assignment(assignmentId = id, courseNo = "CC900", courseName = "Compilers", title = "Homework $id", dueDate = Date.from(at(time)))

    private fun posted(): Notification? = notifications.getNotification(LiveActivityNotifier.NOTIFICATION_ID)

    private fun title() = posted()?.extras?.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString()

    /** Swipes what is up away and waits for [next] in its place, which makes no sound. */
    private fun swipe(next: String) {
        val told = posted()!!.deleteIntent
        context.getSystemService(NotificationManager::class.java).cancel(LiveActivityNotifier.NOTIFICATION_ID)
        told.send()
        val deadline = System.nanoTime() + 10_000_000_000
        while (posted() == null && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertEquals(next, title())
        assertEquals("silent", NotificationCompat.GROUP_KEY_SILENT, posted()!!.group)
    }

    @Test
    fun `swiped in a process gone since, a deadline gives way to the next in silence`() {
        runBlocking {
            dataCache.saveAssignments(listOf(due("1", "12:00"), due("2", "13:00")), testSignIn())
            newProcess().refreshAndWait()
        }
        assertEquals("Homework 1", title())
        assertTrue("the first is heard", posted()!!.group != NotificationCompat.GROUP_KEY_SILENT)

        newProcess()
        swipe(next = "Homework 2")
    }

    @Test
    fun `swiped in the process that posted it, a deadline gives way to a class's lead-in in silence`() {
        runBlocking {
            dataCache.saveCourses(listOf(CourseChangeFixture.course()), testSignIn())
            dataCache.saveAssignments(listOf(due("1", "12:00")), testSignIn())
            newProcess().refreshAndWait()
        }
        assertEquals("Homework 1", title())

        swipe(next = CourseChangeFixture.course().displayName)
    }
}
