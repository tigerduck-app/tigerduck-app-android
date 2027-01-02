package org.ntust.app.tigerduck.data.preferences

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Show withdrawn courses": a course withdrawn from in the second round (二次退選) stays on the class
 * table, grey and marked. Off by default, and then it leaves the class table and each roster tells
 * TigerSync of none. It follows the student's devices
 * ([ClassTableSwitch]), and is kept at a sign-out for their return, in [AppPreferences]' file, whose full reset
 * turns it back off ([reload]).
 */
class ShowWithdrawnPreference internal constructor(private val prefs: SharedPreferences) {
    private val state = MutableStateFlow(read())

    /** For the class table, whose switch in Settings sits apart from it. */
    val flow: StateFlow<Boolean> = state.asStateFlow()

    /** How many follow [flow], for a test. */
    internal val watchers: Int get() = state.subscriptionCount.value

    var value: Boolean
        get() = state.value
        set(on) {
            prefs.edit().putBoolean(SHOW_WITHDRAWN_KEY, on).apply()
            state.value = on
        }

    /** Reads the file again, once [AppPreferences.clearAllPrefs] has emptied it. */
    internal fun reload() {
        state.value = read()
    }

    private fun read() = prefs.getBoolean(SHOW_WITHDRAWN_KEY, false)

    private companion object {
        const val SHOW_WITHDRAWN_KEY = "showWithdrawnCourses"
    }
}
