package org.ntust.app.tigerduck.data.preferences

import android.content.SharedPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.json.JSONArray
import org.ntust.app.tigerduck.appicon.AppIcon

/**
 * The app icon picked in Settings, by the iPhone's name for it (tigerduck-app#1026): nothing for
 * [AppIcon.DEFAULT], so a device that never picked one follows the build's own icon, or the
 * portal's icon order once one is applied ([follow], MOCK-SPEC 3.5). Per device, never synced, and
 * kept at a sign-out, in [AppPreferences]' file, whose full reset forgets the pick and the order
 * ([reload]). [org.ntust.app.tigerduck.appicon.LauncherIcons] shows [launcherIcon].
 *
 * Both keys are strings: an install from before the order has none of it, which is no order, and
 * Default shows the build's own as it did.
 */
class AppIconPreference internal constructor(private val prefs: SharedPreferences) {
    private val state = MutableStateFlow(read())
    private val order = MutableStateFlow(readOrder())

    /** The pick: [AppIcon.DEFAULT], or an icon picked by name. */
    val flow: StateFlow<AppIcon> = state.asStateFlow()

    /** The portal's icon order last applied ([follow]), first choice first; null before the first. */
    val appliedOrder: StateFlow<List<String>?> = order.asStateFlow()

    /** What Default shows: the first icon of [appliedOrder] this build ships, else the build's own. */
    val defaultIcon: AppIcon get() = AppIcon.defaultFor(order.value)

    /** The icon the launcher shows: the pick, or for Default what the applied order makes it. */
    val launcherIcon: Flow<AppIcon> =
        combine(state, order) { pick, applied -> shown(pick, applied) }.distinctUntilChanged()

    var value: AppIcon
        get() = state.value
        set(icon) {
            val stored = icon.stored
            if (stored == null) prefs.edit().remove(APP_ICON_KEY).apply() else prefs.edit().putString(APP_ICON_KEY, stored).apply()
            state.value = icon
        }

    /** What the launcher shows for [pick]: [defaultIcon] for Default, else the pick itself. */
    fun shown(pick: AppIcon): AppIcon = shown(pick, order.value)

    /**
     * Takes the portal's icon [order] from a fresh `app-home` answer. An order other than the one
     * applied is kept as applied, and Default follows it on the launcher ([launcherIcon]); the same
     * order again changes nothing, so it is applied once per change. A pick is never changed: the
     * order is kept for the next time Default is chosen, as on the iPhone. Returns whether the
     * order applied changed.
     */
    fun follow(order: List<String>): Boolean = synchronized(this) {
        if (order == this.order.value) return false
        prefs.edit().putString(APP_ICON_ORDER_KEY, JSONArray(order).toString()).apply()
        this.order.value = order
        true
    }

    /** Reads the file again, once [AppPreferences.clearAllPrefs] has emptied it. */
    internal fun reload() {
        state.value = read()
        order.value = readOrder()
    }

    private fun read() = AppIcon.of(prefs.getString(APP_ICON_KEY, null))

    // An order this build cannot read is none: the next fresh answer's is applied in its place.
    private fun readOrder(): List<String>? {
        val raw = prefs.getString(APP_ICON_ORDER_KEY, null) ?: return null
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { array.opt(it) as? String }
        }.getOrNull()
    }

    private companion object {
        const val APP_ICON_KEY = "appIcon"
        const val APP_ICON_ORDER_KEY = "appIconOrder"

        fun shown(pick: AppIcon, order: List<String>?): AppIcon =
            if (pick == AppIcon.DEFAULT) AppIcon.defaultFor(order) else pick
    }
}
