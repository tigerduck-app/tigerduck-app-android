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

    // Held by every change of the launcher made for the pick and the order ([pick], [showCurrent])
    // and every change of the order ([follow], [reload], a full reset's [forgetting]), each reading
    // both once it has it.
    private val switching = Any()

    // The full resets this process has run ([forgetting]); guarded by [switching].
    private var resets = 0

    /** The pick: [AppIcon.DEFAULT], or an icon picked by name. */
    val flow: StateFlow<AppIcon> = state.asStateFlow()

    /** The portal's icon order last applied ([follow]), first choice first; null before the first. */
    val appliedOrder: StateFlow<List<String>?> = order.asStateFlow()

    /** What Default shows: the first icon of [appliedOrder] this build ships, else the build's own. */
    val defaultIcon: AppIcon get() = AppIcon.defaultFor(order.value)

    /**
     * The icon the launcher shows: the pick, or for Default what the applied order makes it. A
     * change here only says the launcher may need one: [showCurrent] reads what it shows again, as
     * a pick may have come since this was worked out.
     */
    val launcherIcon: Flow<AppIcon> =
        combine(state, order) { pick, applied -> shown(pick, applied) }.distinctUntilChanged()

    var value: AppIcon
        get() = state.value
        set(icon) {
            val stored = icon.stored
            if (stored == null) prefs.edit().remove(APP_ICON_KEY).apply() else prefs.edit().putString(APP_ICON_KEY, stored).apply()
            state.value = icon
        }

    /**
     * Takes the portal's icon [order] from a fresh `app-home` answer. An order other than the one
     * applied is kept as applied, and Default follows it on the launcher ([launcherIcon]); the same
     * order again changes nothing, so it is applied once per change. A pick is never changed: the
     * order is kept for the next time Default is chosen, as on the iPhone. Returns whether the
     * order applied changed.
     */
    fun follow(order: List<String>): Boolean = follow(order, since = null) { true }

    /**
     * [follow], for an order fetched while [since] full resets had run ([resetCount]) and only
     * while [stillDue], read under the lock a full reset clears the file under ([forgetting]). An
     * order fetched before a reset is not applied after it, the wizard finished again or not, and
     * none lands between the reset's clearing and its reading the file again.
     */
    fun follow(order: List<String>, since: Int?, stillDue: () -> Boolean): Boolean = synchronized(switching) {
        if (since != null && since != resets) return false
        if (!stillDue()) return false
        if (order == this.order.value) return false
        prefs.edit().putString(APP_ICON_ORDER_KEY, JSONArray(order).toString()).apply()
        this.order.value = order
        true
    }

    /**
     * Settings' pick of [icon]: [show] switches the launcher to it, Default as the order makes it
     * now, and only then is it kept, one step under the lock [showCurrent] takes, so a change of
     * the order's worked out before it never lands after it. Returns what [show] returns; throws
     * what it throws, keeping nothing. Only the switch belongs in [show]: what may take long, as
     * the shortcut's publication, goes after, outside the lock, which Settings' thread waits on.
     */
    fun <T> pick(icon: AppIcon, show: (AppIcon) -> T): T = synchronized(switching) {
        show(shown(icon, order.value)).also { value = icon }
    }

    /**
     * Switches the launcher with [show] to what it shows now ([launcherIcon]), the pick and the
     * order read under the lock [pick] takes: never an icon worked out before a pick that came
     * since. Returns what [show] returns; only the switch belongs in it, as in [pick].
     */
    fun <T> showCurrent(show: (AppIcon) -> T): T = synchronized(switching) { show(shown(state.value, order.value)) }

    /** The full resets run so far, for a refresh to hand back to [follow] with what it fetched. */
    val resetCount: Int get() = synchronized(switching) { resets }

    /**
     * A full reset's [wipe] of the preferences ([AppPreferences.clearAllPrefs], which forgets the
     * pick and the order and sends the student back to the wizard), counted and run under the lock
     * every [follow] and every switch of the launcher take: an order fetched before it is not
     * applied after it ([AppHomeRefresh][org.ntust.app.tigerduck.apphome.AppHomeRefresh]).
     */
    fun <T> forgetting(wipe: () -> T): T = synchronized(switching) {
        resets++
        wipe()
    }

    /** Reads the file again, once [AppPreferences.clearAllPrefs] has emptied it. */
    internal fun reload() = synchronized(switching) {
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
