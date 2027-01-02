package org.ntust.app.tigerduck.liveactivity

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.core.app.NotificationCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.notification.NotificationChannelRegistrar
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.Date

/** A Live Update swiped away stays away for its class or deadline, through every redraw, and the next one shows. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiveUpdateDismissedTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val preferences = LiveActivityPreferences(context)
    private var notifier = notifier()

    private fun notifier() = AppPreferences(context).let {
        LiveActivityNotifier(context, preferences, it, NotificationChannelRegistrar(context, it))
    }

    @Before
    fun setUp() = shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun snapshot(
        sourceId: String,
        scenario: LiveActivityScenario = LiveActivityScenario.IN_CLASS,
        inMinutes: Long = 30,
    ) = LiveActivitySnapshot(
        scenario = scenario,
        title = "Operating Systems",
        subtitle = "",
        locationText = null,
        instructor = null,
        countdownTarget = Date(System.currentTimeMillis() + inMinutes * 60_000),
        progress = 0.5,
        accentHex = 0,
        sourceId = sourceId,
        duringClass = scenario == LiveActivityScenario.IN_CLASS,
    )

    private fun posted(): Notification? = shadowOf(manager).getNotification(LiveActivityNotifier.NOTIFICATION_ID)

    /** What the system does as the student swipes the Live Update away, or as [post]'s timeout runs out. */
    private fun swipe(post: Notification = posted()!!) {
        val told: Intent = shadowOf(post.deleteIntent).savedIntent
        assertEquals(LiveUpdateDismissedReceiver::class.java.name, told.component?.className)
        manager.cancel(LiveActivityNotifier.NOTIFICATION_ID)
        val _ = LiveUpdateDismissedReceiver.note(told, preferences)
    }

    @Test
    fun `swiped away, it stays away through the class's redraws, in a new process too`() {
        notifier.apply(snapshot("class-CS2001301-3"))
        swipe()

        notifier.apply(snapshot("class-CS2001301-3"))
        assertNull(posted())

        notifier = notifier()
        notifier.apply(snapshot("class-CS2001301-3"))
        assertNull(posted())
    }

    @Test
    fun `the next class shows again, and sounds as a new one`() {
        preferences.soundClassPreparing = true
        notifier.apply(snapshot("class-CS2001301-3"))
        swipe()
        notifier.apply(snapshot("class-CS2001301-3"))

        notifier.apply(snapshot("prep-CS3005301-6", LiveActivityScenario.CLASS_PREPARING))

        assertNotNull(posted())
        assertTrue(posted()!!.group != NotificationCompat.GROUP_KEY_SILENT)
    }

    @Test
    fun `its lead-in swiped away takes the class with it, the same class another day not`() {
        notifier.apply(snapshot("prep-CS2001301-3", LiveActivityScenario.CLASS_PREPARING, inMinutes = 0).copy(countdownTarget = Date(System.currentTimeMillis() + 5_000)))
        swipe()
        notifier.apply(snapshot("class-CS2001301-3").copy(countdownTarget = Date(System.currentTimeMillis() + 5_000)))
        assertNull(posted())

        notifier.apply(snapshot("class-CS2001301-3", inMinutes = 7 * 24 * 60))
        assertNotNull(posted())
    }

    @Test
    fun `a deadline swiped away during a class takes down nothing else`() {
        notifier.apply(snapshot("assignment-900002", LiveActivityScenario.ASSIGNMENT_URGENT))
        swipe()
        notifier.apply(snapshot("class-CS2001301-3"))

        assertNotNull(posted())
    }

    @Test
    fun `one that was showing goes as a swiped one takes its turn`() {
        notifier.apply(snapshot("assignment-900002", LiveActivityScenario.ASSIGNMENT_URGENT))
        swipe()
        notifier.apply(snapshot("class-CS2001301-3"))

        notifier.apply(snapshot("assignment-900002", LiveActivityScenario.ASSIGNMENT_URGENT))

        assertNull(posted())
    }

    /** The lead-in posted [beforeMs] before its class starts, heard of [afterMs] later. */
    private fun leadIn(beforeMs: Long, afterMs: Long) {
        notifier.apply(
            snapshot("prep-CS2001301-3", LiveActivityScenario.CLASS_PREPARING).copy(countdownTarget = Date(System.currentTimeMillis() + beforeMs)),
        )
        ShadowSystemClock.advanceBy(Duration.ofMillis(afterMs))
        swipe()
        notifier.apply(snapshot("class-CS2001301-3"))
    }

    @Test
    fun `the post's own timeout is no swipe`() {
        leadIn(beforeMs = 5_000, afterMs = 40_000)

        assertNotNull(posted())
    }

    @Test
    fun `a swipe past the countdown, the post still up, is one`() {
        leadIn(beforeMs = 5_000, afterMs = 20_000)

        assertNull(posted())
    }

    @Test
    fun `the post still up tells its own class while the next one's is made`() {
        notifier.apply(snapshot("class-CS2001301-3"))
        val shown = posted()!!
        // The next redraw, stopped after its post was made and before it went up.
        notifier.liveUpdateFor(snapshot("class-CS3005301-4"), alerting = false).customize!!(NotificationCompat.Builder(context, "any").setSmallIcon(1))

        swipe(shown)

        notifier.apply(snapshot("class-CS3005301-4"))
        assertNotNull(posted())
        notifier.apply(snapshot("class-CS2001301-3"))
        assertNull(posted())
    }

    @Test
    fun `a swipe heard after the sign-out holds nothing back from the next account`() {
        notifier.apply(snapshot("class-CS2001301-3"))
        val departing = posted()!!
        preferences.forgetDismissed()
        swipe(departing)

        notifier.apply(snapshot("class-CS2001301-3"))
        assertNotNull(posted())
        // Nor once the next account's own post is up.
        swipe(departing)
        notifier.apply(snapshot("class-CS2001301-3"))
        assertNotNull(posted())
    }

    @Test
    fun `turned on again, or after a sign-out, nothing is held back`() {
        notifier.apply(snapshot("class-CS2001301-3"))
        swipe()
        preferences.isEnabled = true
        notifier.apply(snapshot("class-CS2001301-3"))
        assertNotNull(posted())

        swipe()
        preferences.forgetDismissed()
        notifier.apply(snapshot("class-CS2001301-3"))
        assertNotNull(posted())
    }

    @Test
    fun `what was swiped away on earlier days is let go of`() {
        val under = preferences.swipedUnder()
        assertTrue(preferences.dismiss("2026-10-01/CS2001301-3", under, today = "2026-10-01"))
        assertTrue(preferences.dismiss("2026-10-02/CS3005301-6", under, today = "2026-10-02"))

        assertEquals(false, preferences.isDismissed("2026-10-01/CS2001301-3"))
        assertEquals(true, preferences.isDismissed("2026-10-02/CS3005301-6"))
    }
}
