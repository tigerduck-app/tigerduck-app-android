package org.ntust.app.tigerduck.appicon

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.data.preferences.AppIconPreference
import org.ntust.app.tigerduck.library.LibraryQrShortcut
import org.ntust.app.tigerduck.util.logSummary

/**
 * The app's entries on the launcher: an `activity-alias` of MainActivityHost per [AppIcon], each
 * with the launcher's intent filter. The manifest enables [AppIcon.DEFAULT]'s alone, and [show]
 * enables another's in its place, so the launcher has exactly one entry for the app at a time.
 *
 * MainActivityHost has no launcher entry of its own and is never disabled, so every intent that
 * names it (links, notifications, widgets, the library QR shortcut) opens it whichever icon is
 * shown. The app's own intents name it, never an alias, which another pick may turn off.
 * Each change keeps the app running (DONT_KILL_APP); the system tells the launcher of it within
 * seconds, and the launcher swaps the icon, a home screen copy too where it can.
 *
 * The system closes the window the launcher opened through an alias set disabled, though not one
 * set back to the manifest's state. So an alias is turned off by setting it back, which leaves it
 * disabled as the manifest declares it, and only Default's, the one the manifest enables, is ever
 * set disabled: the window closes only at a pick away from the default made in a window the
 * launcher opened through Default's alias. The app keeps running, and opens again where it starts.
 *
 * Default's alias has the name the app's page had before the icons, so what an earlier build left
 * naming it opens nothing while another icon is shown. The launcher moves its home screen icon
 * itself, and this build gives the shortcut and the widgets MainActivityHost again before a pick
 * can be made (the shortcut at each start of the app, the widgets at the update's redraw); the
 * notifications left in the shade [beforeDefaultOff] takes down ([EarlierNotifications]) as a pick
 * turns Default's alias off.
 */
class LauncherIcons(
    private val packageManager: PackageManager,
    private val packageName: String,
    private val beforeDefaultOff: () -> Unit = {},
) {

    constructor(context: Context) : this(context.packageManager, context.packageName, { EarlierNotifications.cancel(context) })

    /** The icon on the launcher, by the alias enabled: [AppIcon.DEFAULT] for the build's own. */
    fun shown(): AppIcon =
        AppIcon.entries.firstOrNull { it != AppIcon.DEFAULT && state(it) == COMPONENT_ENABLED_STATE_ENABLED } ?: AppIcon.DEFAULT

    /**
     * Shows [icon] on the launcher. The build's own icon is [AppIcon.DEFAULT]'s alias, as the iPhone
     * shows its primary icon for a pick of it: every alias goes back to the manifest's state. Any
     * other icon has its alias enabled, Default's disabled and the rest back to the manifest's
     * state. Only an alias whose state differs is written, the one that turns on first, so the app
     * never leaves the launcher. One show at a time, so Settings' and [showKeptIcon]'s never mix
     * their changes. A show that turns Default's alias off runs [beforeDefaultOff] first. Returns
     * whether anything changed.
     */
    fun show(icon: AppIcon): Boolean = synchronized(SHOWING) {
        val changes = AppIcon.entries
            .map { alias -> alias to wanted(alias, icon) }
            .filter { (alias, state) -> state(alias) != state }
            .sortedByDescending { (alias, state) -> isOnLauncher(alias, state) }
        if (changes.isEmpty()) return false
        if ((AppIcon.DEFAULT to COMPONENT_ENABLED_STATE_DISABLED) in changes) beforeDefaultOff()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setAll(changes)
        } else {
            changes.forEach { (alias, state) ->
                packageManager.setComponentEnabledSetting(component(alias), state, PackageManager.DONT_KILL_APP)
            }
        }
        true
    }

    /** [changes] as one change, which the launcher hears of once. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun setAll(changes: List<Pair<AppIcon, Int>>) {
        packageManager.setComponentEnabledSettings(
            changes.map { (alias, state) ->
                PackageManager.ComponentEnabledSetting(component(alias), state, PackageManager.DONT_KILL_APP)
            },
        )
    }

    private fun state(alias: AppIcon) = packageManager.getComponentEnabledSetting(component(alias))

    private fun component(alias: AppIcon) = ComponentName(packageName, alias.alias)

    companion object {
        private val SHOWING = Any()

        /** The icon the build ships as its own, which [AppIcon.DEFAULT]'s alias draws. */
        val PRIMARY = AppIcon.NAIHU

        /** The state [alias] takes while [icon] is shown. */
        private fun wanted(alias: AppIcon, icon: AppIcon): Int = when {
            icon == AppIcon.DEFAULT || icon == PRIMARY -> COMPONENT_ENABLED_STATE_DEFAULT
            alias == icon -> COMPONENT_ENABLED_STATE_ENABLED
            alias == AppIcon.DEFAULT -> COMPONENT_ENABLED_STATE_DISABLED
            else -> COMPONENT_ENABLED_STATE_DEFAULT
        }

        /** Whether [alias] is on the launcher in [state]; the manifest enables Default's alone. */
        private fun isOnLauncher(alias: AppIcon, state: Int) =
            state == COMPONENT_ENABLED_STATE_ENABLED || (state == COMPONENT_ENABLED_STATE_DEFAULT && alias == AppIcon.DEFAULT)
    }
}

private const val TAG = "LauncherIcons"

/**
 * Settings' pick: [show] puts [icon] on the launcher first ([LauncherIcons.show], which answers
 * whether the entry changed), Default as the portal's order makes it, and only then is it kept
 * ([AppIconPreference.pick]), so Settings never marks an icon the launcher does not have, as on the
 * iPhone. When the entry changed, [shortcut] is asked to publish the library QR shortcut again once
 * the pick's lock is let go ([ShortcutRepublisher]), so it rides on the new entry. Returns whether
 * the pick was kept.
 */
fun AppIconPreference.choose(icon: AppIcon, shortcut: ShortcutRepublisher? = null, show: (AppIcon) -> Boolean): Boolean {
    val changed = try {
        pick(icon, show)
    } catch (e: RuntimeException) {
        Log.w(TAG, "Could not show the app icon: ${e.logSummary()}")
        return false
    }
    if (changed) shortcut?.request()
    return true
}

/**
 * Keeps the launcher on the [kept] icon with [show] ([AppIconPreference.launcherIcon]): at the app's
 * start, which mends a change a process death cut short, at a pick, at a new order Default follows,
 * and when a full reset forgets the pick, which puts the build's own icon back. One that fails waits
 * for the next change, or the next start.
 */
fun CoroutineScope.showKeptIcon(kept: Flow<AppIcon>, show: (AppIcon) -> Unit): Job = launch {
    kept.collect { icon ->
        try {
            show(icon)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not show the app icon: ${e.logSummary()}")
        }
    }
}

/**
 * [showKeptIcon] for [kept]: at each change of its launcher icon, what it shows then
 * ([AppIconPreference.showCurrent]), read again under the lock Settings' pick takes, so a Default
 * change worked out before a pick never lands over it; [show] answers whether the entry changed,
 * and when it did [shortcut] is asked to publish again, once the lock is let go, as in [choose].
 * [beforeApply] runs between the change and the switch, for a test to hold the follower there.
 */
fun CoroutineScope.showKeptIcon(
    kept: AppIconPreference,
    beforeApply: suspend (AppIcon) -> Unit = {},
    shortcut: ShortcutRepublisher? = null,
    show: (AppIcon) -> Boolean,
): Job = showKeptIcon(kept.launcherIcon.onEach(beforeApply)) { if (kept.showCurrent(show)) shortcut?.request() }

/**
 * At the app's start, whatever starts it: the launcher kept on [kept] ([showKeptIcon]), and the
 * shortcut published once, whether or not the entry changes. A process that died after the
 * launcher took a change but before the publication it owed ran leaves the entry as it should be,
 * which no later switch changes; this publication is the one it owed. Idempotent, and serialized
 * with every other by [shortcut].
 */
fun CoroutineScope.startLauncherIcon(
    kept: AppIconPreference,
    shortcut: ShortcutRepublisher,
    show: (AppIcon) -> Boolean,
): Job {
    shortcut.request()
    return showKeptIcon(kept, shortcut = shortcut, show = show)
}
