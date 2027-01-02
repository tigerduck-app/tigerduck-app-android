package org.ntust.app.tigerduck.data.preferences

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Mark current time": the line across the class table at the current time, on the user's own table
 * and on a pen pal's, and on the course name size page's. On by default. Device-local and kept at a sign-out, in [AppPreferences]' file,
 * whose full reset turns it back on ([reload]).
 */
class MarkNowPreference internal constructor(private val prefs: SharedPreferences) {
    private val state = MutableStateFlow(read())

    /** For the class table, whose switch in Settings sits apart from it. */
    val flow: StateFlow<Boolean> = state.asStateFlow()

    var value: Boolean
        get() = state.value
        set(on) {
            prefs.edit().putBoolean(MARK_NOW_KEY, on).apply()
            state.value = on
        }

    /** Reads the file again, once [AppPreferences.clearAllPrefs] has emptied it. */
    internal fun reload() {
        state.value = read()
    }

    private fun read() = prefs.getBoolean(MARK_NOW_KEY, true)

    private companion object {
        const val MARK_NOW_KEY = "marksNowOnClassTable"
    }
}
