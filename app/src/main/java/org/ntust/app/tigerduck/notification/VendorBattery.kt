package org.ntust.app.tigerduck.notification

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.net.toUri
import org.ntust.app.tigerduck.R

// The battery row on the phones whose own battery managers Android's
// background restriction does not see, and the settings pages it opens.

/**
 * Whether the phone's own battery manager holds the app back in the background
 * until the user allows it, and shows that choice only through the
 * battery-optimization whitelist.
 *
 * `ActivityManager.isBackgroundRestricted` answered "not restricted" on a vivo
 * V60 Lite (OriginOS 6) and an OPPO Reno 11 (ColorOS 16.0.5) in every battery
 * mode, while in the default mode OriginOS deleted the app's alarms about ten
 * seconds after it left the foreground and ColorOS held them back by up to a
 * minute and a half (tigerduck-app-android#921). Choosing vivo's "Allow
 * background power usage" or ColorOS's "Allow background activity" puts the
 * app on the whitelist, and the default and restricted modes take it off, so
 * `isIgnoringBatteryOptimizations` reads that choice. OnePlus and realme run
 * the OPPO ROM. Older ROMs were not measured; there a wrong guess leaves the
 * row asking for a switch already on, where the platform's answer would hide
 * one that is off.
 */
internal val DeviceSkin.batteryManagerHoldsBackground: Boolean get() = isVivo || isOplus

/**
 * Whether the app may run in the background. The user-facing
 * "Restricted/Optimized/Unrestricted" toggle maps more closely to background
 * restriction than Doze allowlisting, except on the phones whose own battery
 * manager only the whitelist shows.
 */
internal fun backgroundAllowed(context: Context, skin: DeviceSkin): Boolean {
    val restricted = context.getSystemService(ActivityManager::class.java).isBackgroundRestricted
    val whitelisted = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    return !restricted && (whitelisted || !skin.batteryManagerHoldsBackground)
}

/** What to set where the battery row is off on a phone with its own battery manager, or null. */
@StringRes
internal fun vendorBatteryAdvice(p: AppPermission, granted: Boolean, skin: DeviceSkin): Int? = when {
    p != AppPermission.BATTERY_OPTIMIZATION || granted -> null
    skin.isVivo -> R.string.permission_battery_optimization_description_vivo
    skin.isOplus -> R.string.permission_battery_optimization_description_oplus
    else -> null
}

/** The pages the battery row opens, best first, for [skin]. */
internal fun batterySettingsIntents(context: Context, skin: DeviceSkin): List<Intent> {
    val pkgUri = "package:${context.packageName}".toUri()
    val candidates = mutableListOf<Intent>()
    // Neither lets another app open the page with the switch itself, so the
    // row opens App info, which pulses its battery row once as a search
    // result does (vivo V60 Lite, OPPO Reno 11). ColorOS's switch is on the
    // next page, vivo's under Background power control there.
    if (skin.batteryManagerHoldsBackground) {
        candidates += Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = pkgUri
            putExtra(EXTRA_FRAGMENT_ARG_KEY, APP_INFO_BATTERY_KEY)
        }
    }
    // Prefer the global battery-optimization app list first (user can find TigerDuck there).
    candidates += Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    candidates += Intent("android.settings.APP_BATTERY_SETTINGS").apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        data = pkgUri
    }
    candidates += Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply { data = pkgUri }
    return candidates
}

/** The battery row's key on AOSP's App info page, which vivo and ColorOS keep. */
private const val APP_INFO_BATTERY_KEY = "battery"
