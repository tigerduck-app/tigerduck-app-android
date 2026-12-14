package org.ntust.app.tigerduck.notification

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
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

/** What to set where the battery row is off on vivo or ColorOS: [text] formatted with the phone's [brand]. */
data class VendorAdvice(@StringRes val text: Int, val brand: String)

/** What to set where the battery row is off on a phone with its own battery manager, or null. */
internal fun vendorBatteryAdvice(p: AppPermission, granted: Boolean, skin: DeviceSkin): VendorAdvice? = when {
    p != AppPermission.BATTERY_OPTIMIZATION || granted -> null
    skin.isVivo -> VendorAdvice(R.string.permission_battery_optimization_description_vivo, skin.displayBrand)
    skin.isOplus -> VendorAdvice(R.string.permission_battery_optimization_description_oplus, skin.displayBrand)
    else -> null
}

/**
 * The phone's brand as its maker writes it. OPPO, OnePlus and realme share a ROM, and
 * iQOO phones report vivo as their manufacturer, but each owner knows the phone by the
 * name on it.
 */
internal val DeviceSkin.displayBrand: String
    get() = BRAND_NAMES[brand.lowercase()] ?: BRAND_NAMES[manufacturer.lowercase()] ?: brand.ifBlank { manufacturer }

private val BRAND_NAMES = mapOf(
    "oppo" to "OPPO",
    "oneplus" to "OnePlus",
    "realme" to "realme",
    "vivo" to "vivo",
    "iqoo" to "iQOO",
)

/**
 * Whether Live Updates were measured to stall here unless the app may run in the
 * background: overseas vivo and OPPO on Android 16 (vivo V60 Lite, OriginOS 6; OPPO
 * Reno 11, ColorOS 16.0.5, tigerduck-app-android#921). OnePlus, realme, China vivo and
 * older ROMs were not measured, and are only advised, so a phone whose switch does not
 * reach the whitelist never has its Live Updates locked away.
 */
internal val DeviceSkin.liveUpdatesNeedBackgroundSwitch: Boolean
    get() = sdkInt >= Build.VERSION_CODES.BAKLAVA &&
        ((isVivo && vivoOverseas) || manufacturer.equals("oppo", ignoreCase = true) || brand.equals("oppo", ignoreCase = true))

/** Whether the Live Update is off because this phone holds the app back in the background. */
internal fun SystemPermissions.liveUpdatesBlockedByBackground(): Boolean =
    deviceSkin().liveUpdatesNeedBackgroundSwitch && !isGranted(AppPermission.BATTERY_OPTIMIZATION)

/**
 * What the battery guide shows: the phone's [brand], the [steps] to tap, or null when the phone's
 * settings apps do not have them, and the [advice] it falls back on then.
 */
data class BatteryGuide(val brand: String, val steps: List<String>?, val advice: VendorAdvice?)

/**
 * Whether [p]'s settings open through the battery guide: the battery row on vivo or ColorOS,
 * while the app is not allowed to run in the background. Once it is, the row opens App info
 * straight away, where the user may take that back, and a guide to allowing it would mislead.
 */
internal fun SystemPermissions.needsBatteryGuide(p: AppPermission): Boolean =
    p == AppPermission.BATTERY_OPTIMIZATION && deviceSkin().batteryManagerHoldsBackground && !isGranted(p)

/**
 * The guide to show before opening [p]'s settings, or null to open them straight away. It reads
 * the phone's settings apps for the steps, so it belongs off the main thread.
 */
internal fun SystemPermissions.batteryGuide(p: AppPermission): BatteryGuide? {
    if (!needsBatteryGuide(p)) return null
    val skin = deviceSkin()
    return BatteryGuide(skin.displayBrand, backgroundSettingsSteps(skin), vendorBatteryAdvice(p, granted = false, skin))
}

/** [vendorBatteryAdvice] for [p] on this phone. */
internal fun SystemPermissions.vendorAdvice(p: AppPermission, granted: Boolean): VendorAdvice? =
    vendorBatteryAdvice(p, granted, deviceSkin())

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
