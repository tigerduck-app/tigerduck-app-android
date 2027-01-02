package org.ntust.app.tigerduck.liveactivity

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.text.TextUtils
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.tigerduck.liveupdates.DeviceSkin
import app.tigerduck.liveupdates.LiveUpdate
import app.tigerduck.liveupdates.LiveUpdateIcon
import app.tigerduck.liveupdates.LiveUpdates
import dagger.hilt.android.qualifiers.ApplicationContext
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.notification.NotificationChannelRegistrar
import org.ntust.app.tigerduck.notification.NotificationChannels
import org.ntust.app.tigerduck.openAppPendingIntent
import org.ntust.app.tigerduck.pendingIntent
import org.ntust.app.tigerduck.shared.clock.AppClock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Renders / updates / ends the single "Live Update" ongoing notification used
 * as the Android analogue of the iOS Dynamic Island live activity.
 *
 * What it shows, and when it sounds, is decided here; how each phone's skin
 * needs it sent is live-updates-compat's ([LiveUpdates.post]): the promoted
 * ongoing post the platform turns into a status-bar chip on Android 16 QPR1
 * and newer, Samsung's Now Bar extra, vivo's SuperX countdown, the minutes as
 * text (and posted again as each one changes) on the islands that never read
 * the chronometer, ColorOS's Live Alerts card, the small icon each skin draws
 * right, and a timeout past the countdown's end. tigerduck-app/IslandCheck
 * measures a phone for it.
 *
 * Posting is never gated on a capability check, deliberately. An unpromoted
 * Live Update is still the Live Update, as an ordinary ongoing notification
 * in the shade. The capability is a diagnostic for the settings screen, never
 * a precondition for posting. The user grants POST_PROMOTED_NOTIFICATIONS
 * separately; the Live Activity settings screen surfaces that as its own
 * permission row.
 */
@Singleton
class LiveActivityNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val preferences: LiveActivityPreferences,
    private val appPreferences: AppPreferences,
    private val notificationChannels: NotificationChannelRegistrar,
) {
    // Tracks the scenario the user is currently looking at, so we can tell a
    // same-scenario chronometer tick (must stay silent) apart from an actual
    // transition into a new scenario (may alert, subject to per-scenario pref).
    private var lastScenario: LiveActivityScenario? = null

    // Whether a class was going on under what [lastScenario] last showed; see
    // LiveActivitySnapshot.duringClass.
    private var lastDuringClass = false

    /** The phone, fixed for the life of the process; with [canPromote], a test's to stand in. */
    internal var deviceSkin = DeviceSkin.current()
    internal var canPromote: () -> Boolean = { NotificationManagerCompat.from(context).canPostPromotedNotifications() }

    // Kept between posts, which come every minute or two through a class: a
    // configuration context is a new Resources. Keyed by the setting alone:
    // only its locale is read, and for "Follow system" it is the application
    // context itself, which follows the phone on its own.
    @Volatile
    private var localized: Pair<String, Context>? = null

    /**
     * Post [snapshot], or clear the Live Update when it is null.
     *
     * [quiet] covers a redraw in a process that has not posted yet. A Live
     * Update left by an earlier process may well be showing, and with nothing
     * to compare it against every post looks like a new scenario — cancelled,
     * re-posted and chimed. A quiet one takes it for the scenario already
     * showing instead. A real transition seen in this process still alerts.
     */
    fun apply(snapshot: LiveActivitySnapshot?, quiet: Boolean = false) {
        if (snapshot == null) {
            cancel()
            return
        }
        if (!hasPostPermission()) {
            // Nothing is posted and nothing throws, so "I am in class and no
            // notification appeared" looks like a resolver bug rather than a
            // missing permission. The red dot on the settings permission row
            // is the only other place this surfaces, and it is easy to miss
            // while testing. Reaching here means we genuinely had something
            // to show, so this cannot spam a working install.
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "dropping ${snapshot.scenario}: POST_NOTIFICATIONS is denied")
            }
            forgetShown()
            return
        }

        val scenarioChanged = lastScenario != snapshot.scenario
        // A deadline coming within its lead time during a class takes the
        // Live Update over quietly, and gives it back to the class just as
        // quietly once it passes or is ignored: the class goes on, and a
        // chime in it is the one alert nobody wants. Only while a class runs
        // under both: a deadline that shows as the class ends, or a class
        // that starts as a deadline passes, sounds as usual.
        val swappedInClass = lastDuringClass && snapshot.duringClass &&
            setOf(lastScenario, snapshot.scenario) ==
            setOf(LiveActivityScenario.IN_CLASS, LiveActivityScenario.ASSIGNMENT_URGENT)
        val alerting = scenarioChanged && !(quiet && lastScenario == null) && !swappedInClass

        if (preferences.isDismissed(snapshot.dismissalKey())) {
            // Swiped away, with nothing else to show: it stays away, and what showed before it goes.
            // The rest counts as shown, so nothing chimes for it.
            LiveUpdates.cancel(context, NOTIFICATION_ID)
            lastScenario = snapshot.scenario
            lastDuringClass = snapshot.duringClass
            return
        }

        notificationChannels.ensureRegistered()
        // The real clock's now: the countdown's end is handed over in real time too.
        LiveUpdates.post(context, liveUpdateFor(snapshot, alerting), System.currentTimeMillis(), deviceSkin)

        lastScenario = snapshot.scenario
        lastDuringClass = snapshot.duringClass
    }

    /**
     * [snapshot] as the Live Update live-updates-compat posts. [alerting] takes
     * the previous post down first, so the system re-arms alert-once; it sounds
     * only where the scenario's own sound switch is on. Same-scenario updates
     * stay silent regardless: the chronometer tick shouldn't chime.
     */
    internal fun liveUpdateFor(snapshot: LiveActivitySnapshot, alerting: Boolean): LiveUpdate {
        // The injected context is the application's, which below API 33 never
        // sees the in-app language, so the status line came out in the
        // phone's language under an otherwise translated UI.
        val localized = localizedContext()
        val target = snapshot.countdownTarget?.time
        val countingDown = target != null && target > AppClock.nowMillis()
        // ColorOS's Live Alerts card shows the countdown where the status line
        // would go; without one it shows the status line, which already ends
        // with the subtitle, so the details leave it out there.
        val colorOsCard = deviceSkin.cardHidesTextBehindClock && canPromote()
        val soundWanted = alerting && wantsSoundFor(snapshot.scenario)
        val visibility = if (preferences.showOnLockScreen) {
            NotificationCompat.VISIBILITY_PUBLIC
        } else {
            NotificationCompat.VISIBILITY_PRIVATE
        }
        return LiveUpdate(
            id = NOTIFICATION_ID,
            channelId = CHANNEL_ID,
            title = liveUpdateTitle(snapshot, localized),
            text = statusLine(snapshot, localized),
            details = LiveUpdateDetails.lines(snapshot, withSubtitle = countingDown || !colorOsCard),
            // The chronometer counts against the real clock, and Android 15+ drops a post whose
            // `when` is weeks old: the target's real time, which is the target itself unless the
            // developer menu's clock is set. A held clock never reaches it, so it is no real time.
            countdownTo = target?.let(AppClock::realTimeFor),
            realTime = !AppClock.isFrozen(),
            // The bar does not animate itself; it holds whatever fraction we last
            // posted. LiveActivityManager re-fires us periodically while a class
            // is running so it actually advances — see PROGRESS_TICK_MS there.
            progress = snapshot.progress?.toFloat(),
            // The accent's gradient, which only ColorOS's card draws (LiveUpdateSegments).
            progressColors = snapshot.accentGradient?.takeIf { it.isGradient }?.stops.orEmpty(),
            summary = superXLine(snapshot, localized),
            // The due-soon assignment opens its page and a class opens the class
            // table, through MainActivityHost; see LiveActivitySnapshot.link.
            tapIntent = snapshot.link?.pendingIntent(context) ?: openAppPendingIntent(context),
            icon = SMALL_ICON,
            // Brand tint, not snapshot.accentHex: every notification in the app
            // tints duck yellow, so the shade badge and the Android 16
            // promoted-ongoing chip stay consistent with the assignment / bulletin
            // notifications instead of shifting color per course. The per-course
            // accent still drives the watch, which reads it from prefs via
            // WearScheduleBridge, not from here.
            color = ContextCompat.getColor(context, R.color.duck_yellow),
            alert = alerting,
            locale = localized.resources.configuration.locales[0],
            customize = { builder ->
                builder.setVisibility(visibility)
                // The timeout live-updates-compat set, built to be read: the builder does not tell it.
                val timeoutMs = builder.build().timeoutAfter
                builder.setDeleteIntent(LiveUpdateDismissedReceiver.pendingIntent(context, snapshot, preferences.swipedUnder(), timeoutMs))
                if (!soundWanted) builder.setSilent(true)
            },
        )
    }

    /** Takes the Live Update down, whichever way it went up. */
    fun cancel() {
        LiveUpdates.cancel(context, NOTIFICATION_ID)
        forgetShown()
    }

    /** What showed is gone by the student's own hand: a quiet [apply] after it is as silent as in a new process. */
    internal fun forgetShown() {
        lastScenario = null
        lastDuringClass = false
    }

    private fun wantsSoundFor(scenario: LiveActivityScenario): Boolean = when (scenario) {
        LiveActivityScenario.IN_CLASS -> preferences.soundInClass
        // The one announcement of a class coming, as on iOS: there is no
        // class reminder beside it any more (tigerduck-app-android#854).
        LiveActivityScenario.CLASS_PREPARING -> preferences.soundClassPreparing
        LiveActivityScenario.ASSIGNMENT_URGENT -> preferences.soundAssignment
    }

    private fun hasPostPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    internal fun localizedContext(): Context {
        val language = appPreferences.appLanguage
        localized?.let { (cachedFor, cached) -> if (cachedFor == language) return cached }
        return AppLanguageManager.localizedContext(context, language)
            .also { localized = language to it }
    }

    private fun statusLine(snapshot: LiveActivitySnapshot, localized: Context): CharSequence {
        val prefix = liveUpdateStatus(snapshot, localized)
        if (snapshot.subtitle.isBlank()) return prefix
        return TextUtils.concat("$prefix · ", changeMarked(snapshot.subtitle, snapshot.timeChanged))
    }

    companion object {
        private const val TAG = "LiveActivity"
        /** Created with the others at launch; see [NotificationChannels.registerAll]. */
        const val CHANNEL_ID = NotificationChannels.LIVE_ACTIVITY
        /**
         * The brand icon and the variants of it the skins that draw a vector wrong take
         * (NotificationSmallIcon.kt), the same every other notification gets.
         */
        private val SMALL_ICON = LiveUpdateIcon(
            vector = R.drawable.ic_notification,
            white = R.drawable.ic_notification_white,
            nonVector = R.drawable.ic_notification_wrapped,
            bitmap = R.drawable.ic_notification_bitmap,
        )

        const val NOTIFICATION_ID = 42_001
    }
}
