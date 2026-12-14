package org.ntust.app.tigerduck.notification

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.net.toUri
import org.ntust.app.tigerduck.R

// The battery row on the phones whose own battery managers the platform's
// answer does not see, and the settings pages it opens.

/**
 * What to set, on a phone whose own battery manager the platform's answer
 * does not see, or null where the answer can be believed.
 *
 * [SystemPermissions.isGranted] reads `ActivityManager.isBackgroundRestricted`, the AOSP
 * switch. A vivo V60 Lite (OriginOS 6) and an OPPO Reno 11 (ColorOS
 * 16.0.5) both answered "not restricted" in their default battery modes,
 * while OriginOS deleted the app's alarms about ten seconds after it left
 * the foreground and ColorOS held them back by up to a minute and a half
 * (tigerduck-app-android#921). Their own settings cannot be read, so the
 * row gives the advice instead of "allowed". A restriction the platform
 * does report stays a plain "not allowed". OnePlus and realme run the
 * OPPO ROM and get its advice.
 */
@StringRes
internal fun vendorBatteryAdvice(p: AppPermission, granted: Boolean, skin: DeviceSkin): Int? = when {
    p != AppPermission.BATTERY_OPTIMIZATION || !granted -> null
    skin.isVivo -> R.string.permission_battery_optimization_description_vivo
    skin.isOplus -> R.string.permission_battery_optimization_description_oplus
    else -> null
}

/** The pages the battery row opens, best first, for [skin]. */
internal fun batterySettingsIntents(context: Context, skin: DeviceSkin): List<Intent> {
    val pkgUri = "package:${context.packageName}".toUri()
    val candidates = mutableListOf<Intent>()
    // ColorOS sends the battery-optimization list to AOSP's, not to its own
    // "Allow background activity", which is under Battery usage on the app's
    // own page; on a Reno 11 (ColorOS 16.0.5) that page is the way there.
    if (skin.isOplus) {
        candidates += Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply { data = pkgUri }
    }
    // Prefer the global battery-optimization app list first (user can find TigerDuck there).
    // On vivo it opens vivo's own background power list (com.iqoo.powersaving).
    candidates += Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    candidates += Intent("android.settings.APP_BATTERY_SETTINGS").apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        data = pkgUri
    }
    candidates += Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply { data = pkgUri }
    return candidates
}
