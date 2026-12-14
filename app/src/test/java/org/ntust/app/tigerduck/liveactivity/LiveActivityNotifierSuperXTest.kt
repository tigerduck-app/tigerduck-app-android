package org.ntust.app.tigerduck.liveactivity

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.os.SystemClock
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.notification.DeviceSkin
import org.ntust.app.tigerduck.notification.NotificationChannelRegistrar
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Date

/**
 * On a vivo whose island runs SuperX, a countdown goes to that island as vivo's own clock sends
 * it, so the island counts it down itself instead of showing a minute frozen between posts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiveActivityNotifierSuperXTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private lateinit var notifier: LiveActivityNotifier

    @Before
    fun setUp() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val appPreferences = AppPreferences(context)
        notifier = LiveActivityNotifier(
            context,
            LiveActivityPreferences(context),
            appPreferences,
            NotificationChannelRegistrar(context, appPreferences),
        )
        notifier.deviceSkin = vivo(osVersion = 7.0f)
        notifier.canPromote = { true }
        val now = System.currentTimeMillis()
        AppClock.setOverride(ClockOverride(now, frozen = false, savedAtRealMillis = now))
    }

    @After
    fun tearDown() {
        AppClock.setOverride(null)
    }

    @Test
    fun `on a vivo that runs SuperX the countdown goes to its island, which counts it down itself`() {
        val spelledOut = notifier.apply(inClass(endsInMs = 20 * MINUTE_MS))

        assertFalse("a SuperX countdown needs no post each minute", spelledOut)
        assertNull("the promoted post is left up beside it", untagged())
        val posted = requireNotNull(superX()) { "nothing under the SuperX tag" }
        assertFalse("asks for promotion, which sends it down the AOSP path", posted.extras.getBoolean(REQUEST_PROMOTED))
        assertNull("spells the minutes out as well", posted.extras.getCharSequence(SHORT_CRITICAL_TEXT))
        assertEquals(0, posted.extras.getInt("notification.superx.operation", -1))
        assertEquals(4, posted.extras.getInt("notification.superx.template", -1))

        val countdown = JSONObject(
            requireNotNull(
                posted.extras.getBundle("notification.superx.shortInfos")
                    ?.getString("notification.superx.shortInfos.coreInfoShort")
            ),
        )
        assertTrue(countdown.getBoolean("countDown"))
        assertEquals(
            (SystemClock.elapsedRealtime() + 20 * MINUTE_MS).toDouble(),
            countdown.getLong("base").toDouble(),
            5_000.0,
        )
        // vivo draws the post as its own card, which shows this line and not the status text.
        val inClass = notifier.localizedContext().getString(R.string.live_activity_status_in_class)
        assertEquals(
            "$inClass · Operating Systems · TR-614",
            posted.extras.getBundle("notification.superx.baseInfos")?.getString("notification.superx.baseInfos.content"),
        )
        // The island stops at zero but the post stays: the timeout still takes it down.
        assertEquals(
            (20 * MINUTE_MS + LIVE_UPDATE_TIMEOUT_GRACE_MS).toDouble(),
            posted.timeoutAfter.toDouble(),
            2_000.0,
        )
    }

    @Test
    fun `a vivo below the ROM SuperX came in keeps the static countdown`() {
        notifier.deviceSkin = vivo(osVersion = 6.0f)

        val spelledOut = notifier.apply(inClass(endsInMs = 20 * MINUTE_MS))

        assertTrue(spelledOut)
        assertNull(superX())
        val posted = requireNotNull(untagged())
        assertTrue(posted.extras.getBoolean(REQUEST_PROMOTED))
        assertEquals("20m", posted.extras.getCharSequence(SHORT_CRITICAL_TEXT)?.toString())
    }

    @Test
    fun `with no countdown ahead it stays the promoted post`() {
        notifier.apply(inClass(endsInMs = null))

        assertNull(superX())
        assertTrue(requireNotNull(untagged()).extras.getBoolean(REQUEST_PROMOTED))
    }

    @Test
    fun `moving between the two posts leaves one Live Update up`() {
        notifier.apply(inClass(endsInMs = 20 * MINUTE_MS))
        notifier.apply(inClass(endsInMs = null))
        assertNull("the SuperX post outlives the promoted one replacing it", superX())
        assertNotNull(untagged())

        notifier.apply(inClass(endsInMs = 19 * MINUTE_MS))
        assertNull("the promoted post outlives the SuperX one replacing it", untagged())
        assertNotNull(superX())
    }

    @Test
    fun `taking the Live Update down takes the SuperX post down`() {
        notifier.apply(inClass(endsInMs = 20 * MINUTE_MS))
        notifier.cancel()
        assertNull(superX())

        notifier.apply(inClass(endsInMs = 20 * MINUTE_MS))
        notifier.apply(null)
        assertNull(superX())
    }

    @Test
    fun `a class with an assessment says so on the SuperX card, which takes plain text`() {
        notifier.apply(inClass(endsInMs = 20 * MINUTE_MS).copy(assessment = true))

        val inClass = notifier.localizedContext().getString(R.string.live_activity_status_in_class)
        val assessment = notifier.localizedContext().getString(R.string.course_change_assessment)
        assertEquals(
            "$inClass · Operating Systems · $assessment · TR-614",
            superX()?.extras?.getBundle("notification.superx.baseInfos")?.getString("notification.superx.baseInfos.content"),
        )
    }

    @Test
    fun `a held debug clock keeps the static countdown, which a SuperX countdown would run past`() {
        val now = System.currentTimeMillis()
        AppClock.setOverride(ClockOverride(now, frozen = true, savedAtRealMillis = now))

        val spelledOut = notifier.apply(inClass(endsInMs = 20 * MINUTE_MS))

        assertNull(superX())
        val posted = requireNotNull(untagged())
        assertEquals("20m", posted.extras.getCharSequence(SHORT_CRITICAL_TEXT)?.toString())
        assertTrue(spelledOut)
    }

    @Test
    fun `where SuperX runs, a countdown is not spelled out`() {
        assertFalse(notifier.showsStaticCountdown())
        assertTrue(notifier.runsSuperXCountdown())
    }

    private fun vivo(osVersion: Float) = DeviceSkin(
        36, "vivo", "vivo", oneUiVersion = null, hyperOsVersion = null, vivoOverseas = true, vivoOsVersion = osVersion,
    )

    private fun inClass(endsInMs: Long?) = LiveActivitySnapshot(
        scenario = LiveActivityScenario.IN_CLASS,
        title = "Operating Systems",
        subtitle = "10:20–12:10",
        locationText = "TR-614",
        instructor = null,
        countdownTarget = endsInMs?.let { Date(AppClock.nowMillis() + it) },
        progress = 0.5,
        accentHex = 0,
        sourceId = "class-os",
    )

    private fun superX(): Notification? =
        shadowOf(manager).getNotification(VivoSuperX.TAG, LiveActivityNotifier.NOTIFICATION_ID)

    private fun untagged(): Notification? =
        shadowOf(manager).getNotification(null, LiveActivityNotifier.NOTIFICATION_ID)

    private companion object {
        const val MINUTE_MS = 60_000L
        const val REQUEST_PROMOTED = "android.requestPromotedOngoing"
        const val SHORT_CRITICAL_TEXT = "android.shortCriticalText"
    }
}
