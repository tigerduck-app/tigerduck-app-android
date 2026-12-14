// Where to tap after App info opens, on the phones whose own battery manager holds the
// app back and that let no other app open the switch's page: vivo's needs a
// signature|privileged permission, ColorOS's is not exported. The row can only open App
// info with its battery row highlighted; the guide says the rest.
//
// The words come from the phone's own settings apps, read in the system language: the
// user reads them on pages in that language, whatever language TigerDuck is in. A table
// of translations would be wrong more often than not. The Chinese path on a vivo V60
// Lite is 「電量」→「背景耗電管理」→「允許背景耗電」, on an OPPO Reno 11
// 「耗電管理」→「完全允許背景行為」. live-updates-compat keeps the same table
// (LiveUpdates.backgroundSettingsSteps).

package org.ntust.app.tigerduck.notification

import android.annotation.SuppressLint
import android.app.LocaleManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import androidx.core.os.ConfigurationCompat
import androidx.core.os.LocaleListCompat

/** A string in another package's resources, by name: its numeric id changes between builds. */
internal data class SettingsLabel(val packageName: String, val name: String)

/**
 * The labels from App info's battery row to the switch, in the order they are tapped, or null
 * where the way is not known. Read from the resource tables of a vivo V60 Lite (Settings and
 * IqooPowerSaving) and an OPPO Reno 11 (Settings and Battery), matched to the pages by their
 * layouts. ColorOS's App info row is its own `power_management` (`app_info_settings_oplus`),
 * not AOSP's `battery_details_title`.
 */
internal val DeviceSkin.backgroundSwitchPath: List<SettingsLabel>?
    get() = when {
        isVivo -> listOf(
            SettingsLabel(SETTINGS, "vivo_power_usage_summary_title"),
            SettingsLabel(VIVO_POWER, "background_power_manage"),
            SettingsLabel(VIVO_POWER, "allow_background_power_consumption"),
        )
        isOplus -> listOf(
            SettingsLabel(SETTINGS, "power_management"),
            SettingsLabel(OPLUS_BATTERY, "power_control_allow_15"),
        )
        else -> null
    }

/** Every label on [path] as [read] finds it, or null if any is missing: a path with a hole misleads. */
internal fun settingsSteps(path: List<SettingsLabel>, read: (SettingsLabel) -> String?): List<String>? =
    path.map { read(it) ?: return null }

/** The labels to tap on this phone, in its system language, or null when any cannot be read. */
internal fun SystemPermissions.backgroundSettingsSteps(skin: DeviceSkin): List<String>? =
    skin.backgroundSwitchPath?.let { path -> settingsSteps(path) { context.readInSystemLanguage(it) } }

/**
 * [label] as its own package shows it in the system language, or null when the package, the
 * string or the visibility to read it (the manifest's queries) is missing.
 */
// By name on purpose: another package's ids are not ours to compile against.
@SuppressLint("DiscouragedApi")
private fun Context.readInSystemLanguage(label: SettingsLabel): String? = try {
    val other = createPackageContext(label.packageName, 0)
    val config = Configuration(other.resources.configuration)
    ConfigurationCompat.setLocales(config, systemLocales())
    val resources = other.createConfigurationContext(config).resources
    val id = resources.getIdentifier(label.name, "string", label.packageName)
    if (id == 0) null else resources.getString(id).takeIf { it.isNotBlank() }
} catch (_: PackageManager.NameNotFoundException) {
    null
} catch (_: Resources.NotFoundException) {
    null
} catch (_: SecurityException) {
    null
}

/**
 * The phone's own languages, not the app's. From Android 13 an app language set through the
 * platform's per-app setting reaches `Resources.getSystem()` too: on a vivo V60 Lite with the
 * system in English and the app in Traditional Chinese it read zh-TW, and the steps came out in
 * Chinese over English pages. Below 13 an app language is AppCompat's, applied per activity, and
 * `Resources.getSystem()` keeps the system's.
 */
private fun Context.systemLocales(): LocaleListCompat =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        LocaleListCompat.wrap(getSystemService(LocaleManager::class.java).systemLocales)
    } else {
        ConfigurationCompat.getLocales(Resources.getSystem().configuration)
    }

private const val SETTINGS = "com.android.settings"
private const val VIVO_POWER = "com.iqoo.powersaving"
private const val OPLUS_BATTERY = "com.oplus.battery"
