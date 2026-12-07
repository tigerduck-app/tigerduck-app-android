package org.ntust.app.tigerduck.liveactivity

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.notification.ClassPreparingNotificationReceiver
import org.ntust.app.tigerduck.notification.DeviceSkin
import org.ntust.app.tigerduck.notification.NotificationChannelRegistrar
import org.ntust.app.tigerduck.notification.NotificationChannels
import org.ntust.app.tigerduck.notification.NotificationGroup
import org.ntust.app.tigerduck.notification.brandedNotification
import org.ntust.app.tigerduck.openAppPendingIntent
import org.ntust.app.tigerduck.pendingIntent
import org.ntust.app.tigerduck.shared.clock.AppClock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * Renders / updates / ends the single "Live Update" ongoing notification used
 * as the Android analogue of the iOS Dynamic Island live activity.
 *
 * On Android 16 QPR1 and newer the system may additionally promote it to a
 * chip in the status bar. Promotion is not a switch we flip: the platform
 * runs `Notification.hasPromotableCharacteristics()`, and every one of its
 * conditions has to hold at once — `setRequestPromotedOngoing(true)`,
 * `setOngoing(true)`, a non-empty content title, a style it is willing to
 * promote (none, BigTextStyle, CallStyle, MetricStyle or ProgressStyle),
 * no group summary, no custom RemoteViews, and **not colorized**.
 *
 * That last one is worth naming because it cost us the feature: this class
 * used to call `setColorized(true)`, which disqualified the notification
 * silently. It was never doing anything visible either — the platform honours
 * colorized only for a foreground-service, media, or already-promoted
 * notification, and this is none of those — so it bought nothing and took
 * the chip away.
 *
 * The user must also grant POST_PROMOTED_NOTIFICATIONS separately; the Live
 * Activity settings screen surfaces that as its own permission row. Below
 * Android 16 QPR1 the platform gates the whole feature behind its internal
 * `ui_rich_ongoing` flag, so no chip appears whatever we send, and this
 * stays an ordinary ongoing notification with a countdown and a progress bar.
 *
 * None of that is gated on a capability check here, deliberately. Posting
 * when `canPostPromotedNotifications()` would have said no costs nothing,
 * because an unpromoted Live Update is still the Live Update, as an ordinary
 * ongoing notification in the shade; gating on it would take that away too,
 * and with it the chip on any OEM whose answer is wrong. The capability is a
 * diagnostic for the settings screen, never a precondition for posting.
 *
 * Some vendors do need code: see [samsungNowBarExtras], the static countdown
 * below, and [showsColorOsCard].
 */
@Singleton
class LiveActivityNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val preferences: LiveActivityPreferences,
    private val appPreferences: AppPreferences,
    private val notificationChannels: NotificationChannelRegistrar,
) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    // Tracks the scenario the user is currently looking at, so we can tell a
    // same-scenario chronometer tick (must stay silent) apart from an actual
    // transition into a new scenario (may alert, subject to per-scenario pref).
    private var lastScenario: LiveActivityScenario? = null

    // Whether a class was going on under what [lastScenario] last showed; see
    // LiveActivitySnapshot.duringClass.
    private var lastDuringClass = false

    /** The phone, fixed for the life of the process (see [samsungNowBarExtras]); with [canPromote], a test's to stand in. */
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
     * showing instead. A real transition seen in this process still alerts,
     * except in a [late] redraw, which comes well after the change it shows.
     *
     * Returns whether a Live Update that spells its countdown out is now
     * showing — see [showsStaticCountdown] — so the caller knows to post again
     * when the displayed minute changes. False whenever nothing was posted, or
     * was posted to a channel the user has turned off: no minute of that
     * needs a post of its own.
     */
    fun apply(snapshot: LiveActivitySnapshot?, quiet: Boolean = false, late: Boolean = false): Boolean {
        if (snapshot == null) {
            manager.cancel(NOTIFICATION_ID)
            lastScenario = null
            lastDuringClass = false
            return false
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
            lastScenario = null
            lastDuringClass = false
            return false
        }

        // The due-soon assignment opens its page and a class opens the class
        // table, through MainActivityHost; see LiveActivitySnapshot.link.
        val contentIntent = snapshot.link?.pendingIntent(context) ?: openAppPendingIntent(context)

        val visibility = if (preferences.showOnLockScreen) {
            NotificationCompat.VISIBILITY_PUBLIC
        } else {
            NotificationCompat.VISIBILITY_PRIVATE
        }

        val scenarioChanged = lastScenario != snapshot.scenario
        // A deadline coming within its lead time during a class takes the
        // Live Update over quietly, and gives it back to the class just as
        // quietly once it passes or is marked done: the class goes on, and a
        // chime in it is the one alert nobody wants. Only while a class runs
        // under both: a deadline that shows as the class ends, or a class
        // that starts as a deadline passes, sounds as usual.
        val swappedInClass = lastDuringClass && snapshot.duringClass &&
            setOf(lastScenario, snapshot.scenario) ==
            setOf(LiveActivityScenario.IN_CLASS, LiveActivityScenario.ASSIGNMENT_URGENT)
        val alerting = scenarioChanged && !late && !(quiet && lastScenario == null) && !swappedInClass
        val soundWanted = alerting && wantsSoundFor(snapshot.scenario)

        // For sound to play on a scenario transition we need to (a) drop the
        // prior notification so the system re-arms alert-once, and (b) not
        // call setSilent(true). Same-scenario updates skip the cancel and stay
        // silent regardless of pref — the chronometer tick shouldn't chime.
        if (alerting) manager.cancel(NOTIFICATION_ID)

        // The injected context is the application's, which below API 33 never
        // sees the in-app language, so the status line came out in the
        // phone's language under an otherwise translated UI.
        val localized = localizedContext()

        val promoted = promotion()

        // Brand tint, not snapshot.accentHex: every notification in the app
        // tints duck yellow, so the shade badge and the Android 16
        // promoted-ongoing chip stay consistent with the assignment / bulletin
        // notifications instead of shifting colour per course. The per-course
        // accent still drives the watch, which reads it from prefs via
        // WearScheduleBridge, not from here.
        val builder = context.brandedNotification(CHANNEL_ID, skin = deviceSkin)
            .setContentTitle(liveUpdateTitle(snapshot, localized))
            .setContentText(statusLine(snapshot, localized))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setRequestPromotedOngoing(true)
            .setVisibility(visibility)
            .apply { if (!soundWanted) setSilent(true) }

        // No setShortCriticalText, except on the islands that need it: the
        // chip picks its content in priority order — short critical text,
        // then a metric, then `when` — and only the last of those ticks.
        // Leaving it unset is what makes the chip a live counting-down clock
        // instead of a string frozen at whatever the remaining time was when
        // we last posted. The HyperOS, ColorOS and OriginOS islands never
        // read `when` and show the title or the app name in its place, so
        // there a frozen string is the best on offer, and LiveActivityManager
        // re-posts it each time the minute changes — see showsStaticCountdown.
        val target = snapshot.countdownTarget?.time ?: 0L
        val now = AppClock.nowMillis()
        val countingDown = target > now
        val spelledOut = countingDown && showsStaticCountdown(promoted)
        if (countingDown) {
            builder.setUsesChronometer(true)
            builder.setChronometerCountDown(true)
            // The chronometer counts against the real clock, and Android 15+
            // drops a post whose `when` is weeks old: the target's real time,
            // which is the target itself unless the developer menu's clock is set.
            builder.setWhen(AppClock.realTimeFor(target))
            liveUpdateTimeoutMs(target, now, AppClock.isFrozen())?.let(builder::setTimeoutAfter)
            if (spelledOut) {
                builder.setShortCriticalText(
                    StaticCountdown.format(
                        StaticCountdown.minutesLeft(target, now),
                        localized.resources.configuration.locales[0],
                    )
                )
            }
        } else {
            builder.setShowWhen(false)
        }

        // The bar does not animate itself; it holds whatever fraction we last
        // posted. LiveActivityManager re-fires us periodically while a class
        // is running so it actually advances — see PROGRESS_TICK_MS there.
        val filled = snapshot.progress?.let { (it * PROGRESS_MAX).roundToInt().coerceIn(0, PROGRESS_MAX) }
        filled?.let { builder.setProgress(PROGRESS_MAX, it, false) }

        if (showsColorOsCard(promoted)) {
            // ProgressStyle is promotable like BigTextStyle, and the island
            // reads neither, so it looks the same. No big text: the card
            // never shows it, and a row that did would repeat the sub text.
            filled?.let {
                builder.setStyle(
                    NotificationCompat.ProgressStyle()
                        .setProgressSegments(LiveUpdateSegments.of(snapshot, PROGRESS_MAX))
                        .setProgress(it)
                )
            }
            // Without a running countdown the card shows the content text,
            // which already ends with the subtitle.
            val cardLines = LiveUpdateDetails.lines(snapshot, withSubtitle = countingDown)
            if (cardLines.isNotEmpty()) builder.setSubText(cardLines.joinToString(" · "))
        } else {
            val expandedLines = LiveUpdateDetails.lines(snapshot)
            if (expandedLines.isNotEmpty()) {
                builder.setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText(expandedLines.joinToString("\n"))
                )
            }
        }

        samsungNowBarExtras()?.let { builder.addExtras(it) }

        notificationChannels.ensureRegistered()
        manager.notify(NOTIFICATION_ID, builder.build())

        // Once the class is actually ongoing, the alarm-driven "即將上課" banner
        // is redundant; see clearStartedClassBanners, which LiveActivityManager
        // also runs on every refresh. Here, on the switch to "in class", it
        // clears a banner from an older build that carries no start too.
        if (scenarioChanged && snapshot.scenario == LiveActivityScenario.IN_CLASS) {
            clearStartedClassBanners(AppClock.nowMillis(), includeUndated = true)
        }

        lastScenario = snapshot.scenario
        lastDuringClass = snapshot.duringClass

        return spelledOut &&
            manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /**
     * Whether a post carries the countdown as text, and so needs a post of its
     * own each time the displayed minute changes.
     *
     * Only on an island that never reads the chronometer — see
     * [DeviceSkin.chipShowsStaticText] — and only while the platform will
     * promote the post at all. ColorOS ships its per-app switch off, and with
     * it off there is no island: the per-minute posts would be spent on text
     * nobody sees. HyperOS picks what reaches its island by this
     * same check, and the ColorOS 16.0.5 island followed it exactly, so here
     * it can be believed. It still never decides whether to post.
     *
     * [apply] answers this for the post it makes, from the same reading of
     * the platform; this asks afresh, for tests.
     */
    fun showsStaticCountdown(): Boolean = showsStaticCountdown(promotion())

    private fun showsStaticCountdown(promoted: Lazy<Boolean>): Boolean =
        deviceSkin.chipShowsStaticText && promoted.value

    /**
     * Whether the post is drawn as ColorOS's Live Alerts card, which shows the
     * countdown where the content text would go and reads only sub text and
     * ProgressStyle besides — see [DeviceSkin.cardHidesTextBehindClock]. So
     * the room, instructor and time go in the sub text there, and the bar in
     * a ProgressStyle.
     *
     * Only while the platform will promote the post: with ColorOS's per-app
     * switch off it is an ordinary row, which shows the big text.
     */
    internal fun showsColorOsCard(): Boolean = showsColorOsCard(promotion())

    private fun showsColorOsCard(promoted: Lazy<Boolean>): Boolean =
        deviceSkin.cardHidesTextBehindClock && promoted.value

    /**
     * `canPostPromotedNotifications()` ([canPromote]), asked at most once however
     * many of the checks above need it, and not at all when none do: it is a call
     * into the system server, made on every post.
     */
    private fun promotion(): Lazy<Boolean> = lazy(LazyThreadSafetyMode.NONE, canPromote)

    /**
     * The vendor code for One UI; the static countdown above is the rest.
     *
     * Samsung's Now Bar (即時通知) runs a pipeline that predates AOSP Live
     * Updates and ignores a plain promoted notification, so on One UI the chip
     * stays absent however correct the AOSP side of the builder is. A single
     * extra opens it. From decompiled One UI 8.5 SystemUI:
     *
     * ```
     * NotificationEntry.isPromotedState() =
     *     (isDevelopRonTestAllowed() || isAutomation()
     *      || !AllowedOngoingActivityListManager.isAllowListUsing) && mIsRon
     * NotificationEntry.isAutomation() =
     *     extras.getBoolean("android.ongoingActivityNoti.automation")
     * mIsRon = notification.hasPromotableCharacteristics()
     * ```
     *
     * So `automation` short-circuits Samsung's allowlist, provided the
     * notification already passes AOSP's promotable checks — which this one
     * does. Verified on One UI 8.5 (A26, S26 Ultra) and 9.0 (A07). It is inert
     * on 8.0 and below, where the platform promotes nothing at all, and inert
     * on a package in Samsung's `blockedRONAppList`, which is checked before
     * any of this.
     *
     * Deliberately just the one key. `android.ongoingActivityNoti.style` >= 1
     * sends `isOngoingActivity()` down Samsung's private-card lane, which sets
     * `mIsRon = false` and so cancels this bypass: the two most widely
     * documented extras undo each other, and the decorative ones (chipIcon,
     * chipBgColor, primaryInfo …) are useless without the style that breaks it.
     *
     * Scoped to Samsung because no other OEM reads these keys, and a
     * notification carrying vendor extras it does not need is one more thing
     * for the next OEM's parser to disagree with.
     *
     * Worth knowing when testing by hand: the entry sits in the controller's
     * Pending list while TigerDuck itself is in the foreground, and only moves
     * to Showing once the app is backgrounded with the screen on and unlocked.
     * That is the normal state for a class countdown, but it makes the chip
     * look broken if you watch for it without leaving the app.
     */
    private fun samsungNowBarExtras(): Bundle? {
        if (!deviceSkin.isSamsung) return null
        return Bundle(2).apply {
            putBoolean(SAMSUNG_AUTOMATION, true)
            putString(SAMSUNG_AUTOMATION_PACKAGE, context.packageName)
        }
    }

    /**
     * Clears the "class starting soon" banners whose class has begun by
     * [nowMs]; a banner for a class still to come stays. Each banner carries
     * its class's start ([ClassPreparingNotificationReceiver.EXTRA_CLASS_START_MS]).
     * One posted by a build before that extra counts as begun only when
     * [includeUndated], which the switch to "in class" passes, as it used to
     * clear every banner.
     *
     * The banner's own setTimeoutAfter is a best-effort hint that can lag past
     * class start; LiveActivityManager calls this on every refresh, the one at
     * class start included, whatever scenario is showing.
     */
    fun clearStartedClassBanners(nowMs: Long, includeUndated: Boolean = false) {
        val active = runCatching { manager.activeNotifications }.getOrNull() ?: return
        for (sbn in active) {
            val banner = sbn.notification
            if (banner.channelId != ClassPreparingNotificationReceiver.CHANNEL_ID) continue
            if (banner.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            val startMs = banner.extras.getLong(ClassPreparingNotificationReceiver.EXTRA_CLASS_START_MS, 0L)
            val begun = if (startMs > 0L) startMs <= nowMs else includeUndated
            // Through the stack, so its summary goes with the last banner.
            if (begun) NotificationGroup.CLASS.cancel(context, sbn.id, sbn.tag)
        }
    }

    fun cancel() {
        manager.cancel(NOTIFICATION_ID)
        lastScenario = null
        lastDuringClass = false
    }

    private fun wantsSoundFor(scenario: LiveActivityScenario): Boolean = when (scenario) {
        LiveActivityScenario.IN_CLASS -> preferences.soundInClass
        // The class reminder already sounds for the coming class, so with
        // class reminders on, the Live Update turning to the same class stays
        // quiet rather than alerting a second time. Its own sound is for
        // those who have class reminders off.
        LiveActivityScenario.CLASS_PREPARING ->
            preferences.soundClassPreparing && !appPreferences.classReminderEnabled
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

    private fun statusLine(snapshot: LiveActivitySnapshot, localized: Context): String {
        val prefix = when (snapshot.scenario) {
            LiveActivityScenario.IN_CLASS ->
                localized.getString(R.string.live_activity_status_in_class)
            LiveActivityScenario.CLASS_PREPARING ->
                localized.getString(R.string.live_activity_status_class_preparing)

            LiveActivityScenario.ASSIGNMENT_URGENT ->
                localized.getString(R.string.live_activity_status_assignment_urgent)
        }
        return if (snapshot.subtitle.isNotBlank()) "$prefix · ${snapshot.subtitle}" else prefix
    }

    companion object {
        private const val TAG = "LiveActivity"
        /** Created with the others at launch; see [NotificationChannels.registerAll]. */
        const val CHANNEL_ID = NotificationChannels.LIVE_ACTIVITY
        /** Denominator for [NotificationCompat.Builder.setProgress]; percent reads well enough. */
        private const val PROGRESS_MAX = 100

        /** Samsung's undocumented Now Bar allowlist bypass; see [samsungNowBarExtras]. */
        private const val SAMSUNG_AUTOMATION = "android.ongoingActivityNoti.automation"
        private const val SAMSUNG_AUTOMATION_PACKAGE =
            "android.ongoingActivityNoti.automationPackage"
        const val NOTIFICATION_ID = 42_001
    }
}
