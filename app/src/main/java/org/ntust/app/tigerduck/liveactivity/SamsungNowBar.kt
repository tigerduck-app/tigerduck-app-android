package org.ntust.app.tigerduck.liveactivity

import android.content.Context
import android.os.Bundle
import org.ntust.app.tigerduck.notification.DeviceSkin

/**
 * The vendor code for One UI; [VivoSuperX] and the static countdown are the rest
 * (see [LiveActivityNotifier]).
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
 * does. Verified on One UI 8.5 (A26, S26 Ultra) and 9.0 (A07, A26). It is inert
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
internal fun samsungNowBarExtras(context: Context, skin: DeviceSkin): Bundle? {
    if (!skin.isSamsung) return null
    return Bundle(2).apply {
        putBoolean(SAMSUNG_AUTOMATION, true)
        putString(SAMSUNG_AUTOMATION_PACKAGE, context.packageName)
    }
}

/** Samsung's undocumented Now Bar allowlist bypass; see [samsungNowBarExtras]. */
private const val SAMSUNG_AUTOMATION = "android.ongoingActivityNoti.automation"
private const val SAMSUNG_AUTOMATION_PACKAGE = "android.ongoingActivityNoti.automationPackage"
