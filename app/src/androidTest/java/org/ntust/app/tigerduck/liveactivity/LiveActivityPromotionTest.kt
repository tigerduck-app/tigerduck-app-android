package org.ntust.app.tigerduck.liveactivity

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.tigerduck.liveupdates.DeviceSkin
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.notification.NotificationChannelRegistrar
import org.ntust.app.tigerduck.shared.clock.AppClock
import java.util.Date

/**
 * Guards the Android 16 "Live Update" status-bar chip.
 *
 * Promotion is decided by the system, silently: a notification that fails any
 * one of `Notification.hasPromotableCharacteristics()` simply posts as an
 * ordinary ongoing notification with no error anywhere. That is how a
 * `setColorized(true)` call sat in [LiveActivityNotifier] disqualifying the
 * chip for an entire release cycle. This asserts the outcome rather than the
 * call, so the next well-meaning builder change fails here instead of in a
 * user's status bar.
 *
 * The Samsung case is guarded separately. One UI ignores AOSP promotion and
 * runs its own Now Bar pipeline, which the notifier reaches with a single
 * undocumented extra; losing that extra would cost the chip on every Galaxy
 * without failing anything else.
 */
@RunWith(AndroidJUnit4::class)
class LiveActivityPromotionTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(NotificationManager::class.java)

    @Before
    fun grantPostNotifications() {
        // The Gradle connectedAndroidTest task installs the app under test
        // without -g, so on API 33+ POST_NOTIFICATIONS starts denied and the
        // notifier returns before posting anything — which reads as "the chip
        // is broken" rather than "the test has no permission". Only when
        // missing: HyperOS refuses the grant outright unless "USB debugging
        // (Security settings)" is on, even for a permission already held.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(context.packageName, POST_NOTIFICATIONS)
        }
    }

    @After
    fun tearDown() {
        manager.cancel(LiveActivityNotifier.NOTIFICATION_ID)
        manager.cancel(SUPERX_TAG, LiveActivityNotifier.NOTIFICATION_ID)
    }

    @Test
    fun inClassNotificationIsPromotedToAStatusBarChip() {
        assumeTrue(
            "Promoted notifications need API 36+",
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA,
        )
        assumeTrue(
            "The user must allow promoted notifications for this app",
            NotificationManagerCompat.from(context).canPostPromotedNotifications(),
        )
        assumeTrue("vivo's SuperX island takes the countdown unpromoted; covered below", !expectsSuperX())

        postInClass()

        // Promotion is decided during ranking, a step or two after the post
        // itself lands, so read until the flag settles rather than once.
        val promoted = awaitPosted { it.notification.flags and FLAG_PROMOTED_ONGOING != 0 } != null

        assertTrue(
            "Live Update was posted but the system declined to promote it; " +
                "check hasPromotableCharacteristics() — most likely a new " +
                "setColorized(true), a custom RemoteViews, or a style the " +
                "platform will not promote.",
            promoted,
        )
    }

    /**
     * On a vivo whose island runs SuperX, the countdown goes there instead, as vivo's own clock
     * sends it: unpromoted, since a promoted post takes the AOSP path, which shows the title.
     */
    @Test
    fun superXIslandsGetTheCountdownUnpromoted() {
        assumeTrue("Only a vivo whose island runs SuperX", expectsSuperX())

        // Under vivo's tag; the post before it, under none, can still be listed a moment after
        // its cancel. The SuperX extras themselves are not handed back to the app (the system's
        // record has them, with the framework's SUPERX_VALUE): the unit test covers those.
        val extras = postInClass { it.tag == SUPERX_TAG }.extras

        assertTrue("a SuperX post asks for no promotion", !extras.getBoolean(REQUEST_PROMOTED))
        assertNull(extras.getString(SHORT_CRITICAL_TEXT))
    }

    /**
     * The progress bar is what the shade shows; the chip only carries the
     * countdown. Posting through the real notifier keeps this honest about
     * the fraction actually reaching the notification.
     */
    @Test
    fun inClassNotificationCarriesAProgressBar() {
        val extras = postInClass().extras
        assertEquals(100, extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        assertEquals(32, extras.getInt(Notification.EXTRA_PROGRESS))
        assertTrue(extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
    }

    /**
     * The Samsung half of the same guarantee.
     *
     * `android.ongoingActivityNoti.automation` is what gets the Live Update
     * past One UI's Now Bar allowlist — see [LiveActivityNotifier.apply]. It is
     * an undocumented private extra, so nothing in the SDK will complain if a
     * refactor drops it, and the only symptom is a chip that quietly stops
     * appearing on Galaxy devices.
     *
     * Asserting the extra rather than the rendering is deliberate: whether
     * SystemUI then draws it depends on the One UI version, on the app being
     * backgrounded, and on the screen being on and unlocked, none of which an
     * instrumented test controls.
     */
    @Test
    fun samsungDevicesCarryTheNowBarAutomationExtra() {
        assumeTrue(
            "Only One UI reads these extras",
            Build.MANUFACTURER.equals("samsung", ignoreCase = true),
        )

        val extras = postInClass().extras

        assertTrue(
            "The Now Bar automation extra is missing; One UI will fall back to " +
                "its allowlist and show no chip.",
            extras.getBoolean(SAMSUNG_AUTOMATION),
        )
        assertEquals(context.packageName, extras.getString(SAMSUNG_AUTOMATION_PACKAGE))
        // style >= 1 sends NotificationEntry.isOngoingActivity() down Samsung's
        // private-card lane, which sets mIsRon = false and cancels the bypass
        // the extra above just bought. Absent is the only correct value.
        assertEquals(0, extras.getInt(SAMSUNG_STYLE))
    }

    /**
     * The HyperOS, ColorOS and OriginOS islands show short critical text when
     * it is set and never the chronometer — so without it they read the class
     * name or the app name where every other device shows a countdown.
     */
    @Test
    fun staticTextIslandsGetTheCountdownAsText() {
        assumeTrue(
            "Only an island that ignores the chronometer, with promotion on, gets text",
            expectsStaticCountdown(),
        )

        val text = postInClass().extras.getString(SHORT_CRITICAL_TEXT)

        // postInClass counts down from 34 minutes; allow for the post landing
        // a moment later. ICU spells the unit, so match the number only.
        assertTrue("Expected a 34-minute countdown, got <$text>", text?.contains("34") == true)
    }

    /**
     * Everywhere else short critical text would outrank the chronometer and
     * freeze a clock that already ticks on its own.
     */
    @Test
    fun otherChipsKeepTheLiveChronometer() {
        assumeTrue(
            "Islands that need the countdown as text are covered above",
            !expectsStaticCountdown(),
        )

        assertNull(postInClass().extras.getString(SHORT_CRITICAL_TEXT))
    }

    /**
     * ColorOS's card shows the countdown where the content text would go and
     * reads only sub text and ProgressStyle besides, so the details and the
     * bar have to travel there or the card is the title and a clock.
     */
    @Test
    fun colorOsCardGetsTheDetailsAsSubTextAndTheBarAsAProgressStyle() {
        assumeTrue("Only the ColorOS card, with promotion on", expectsColorOsCard())

        val notification = postInClass()
        val extras = notification.extras

        assertEquals(
            "TR-412 · Instrumentation · 09:10–10:00",
            extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
        )
        assertEquals(PROGRESS_STYLE, extras.getString(Notification.EXTRA_TEMPLATE))
        assertNull("the card never shows big text", extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
        val style = Notification.Builder.recoverBuilder(context, notification).style
            as Notification.ProgressStyle
        assertEquals(32, style.progress)
        assertEquals(100, style.progressMax)
    }

    /** Every other surface reads the big text, and gets no sub text to repeat it. */
    @Test
    fun otherCardsKeepTheDetailsAsBigText() {
        assumeTrue("The ColorOS card is covered above", !expectsColorOsCard())

        val extras = postInClass().extras

        assertEquals(
            "TR-412\nInstrumentation\n09:10–10:00",
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
        )
        assertNull(extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
    }

    // What live-updates-compat decides for this phone, from the same flags and the platform's
    // own answer on promotion; the library posts, this checks what the phone was sent.
    private val skin = DeviceSkin.current()

    private fun promoted(): Boolean = NotificationManagerCompat.from(context).canPostPromotedNotifications()

    private fun expectsColorOsCard(): Boolean = skin.cardHidesTextBehindClock && promoted()

    private fun expectsSuperX(): Boolean = skin.islandRunsSuperXCountdown && !AppClock.isFrozen()

    private fun expectsStaticCountdown(): Boolean = !expectsSuperX() && skin.chipShowsStaticText && promoted()

    private fun newNotifier(): LiveActivityNotifier {
        val prefs = AppPreferences(context)
        // Its own registrar, which has not registered yet: the notifier
        // creates the channel itself before posting, whichever Application
        // the runner starts.
        return LiveActivityNotifier(
            context,
            LiveActivityPreferences(context),
            prefs,
            NotificationChannelRegistrar(context, prefs),
        )
    }

    private fun postInClass(posted: (StatusBarNotification) -> Boolean = { true }): Notification {
        newNotifier().apply(
            LiveActivitySnapshot(
                scenario = LiveActivityScenario.IN_CLASS,
                title = "Promotion Test",
                subtitle = "09:10–10:00",
                locationText = "TR-412",
                instructor = "Instrumentation",
                // AppClock, as the resolver uses: the notifier counts down
                // against it, and a debug clock set elsewhere would put a
                // wall-clock target hours away.
                countdownTarget = Date(AppClock.nowMillis() + 34 * 60_000L),
                progress = 0.32,
                accentHex = 0xF5A623,
                sourceId = "promotion-test",
            )
        )
        return requireNotNull(awaitPosted(posted)?.notification) { "Live Update was not posted at all" }
    }

    /**
     * `NotificationManager.notify` hands off to a system-server handler and
     * returns, so the notification is not in `activeNotifications` the instant
     * we ask. Poll instead of sleeping a magic number.
     */
    private fun awaitPosted(predicate: (StatusBarNotification) -> Boolean): StatusBarNotification? {
        val deadline = System.currentTimeMillis() + POST_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            manager.activeNotifications
                .firstOrNull { it.id == LiveActivityNotifier.NOTIFICATION_ID && predicate(it) }
                ?.let { return it }
            Thread.sleep(POLL_INTERVAL_MS)
        }
        return null
    }

    private companion object {
        /** `Notification.FLAG_PROMOTED_ONGOING`, which is @FlaggedApi and not always resolvable. */
        const val FLAG_PROMOTED_ONGOING = 0x00040000
        const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
        const val SAMSUNG_AUTOMATION = "android.ongoingActivityNoti.automation"
        const val SAMSUNG_AUTOMATION_PACKAGE = "android.ongoingActivityNoti.automationPackage"
        const val SAMSUNG_STYLE = "android.ongoingActivityNoti.style"

        /** The tag live-updates-compat posts a SuperX countdown under. */
        const val SUPERX_TAG = "VIVO_SUPERX_TAG"
        /** `Notification.EXTRA_REQUEST_PROMOTED_ONGOING`, API 36. */
        const val REQUEST_PROMOTED = "android.requestPromotedOngoing"
        /** `Notification.EXTRA_SHORT_CRITICAL_TEXT`, API 36. */
        const val SHORT_CRITICAL_TEXT = "android.shortCriticalText"
        /** `Notification.ProgressStyle`'s template name, as a string so API 35 never loads it. */
        const val PROGRESS_STYLE = "android.app.Notification\$ProgressStyle"
        const val POST_TIMEOUT_MS = 5_000L
        const val POLL_INTERVAL_MS = 50L
    }
}
