package org.ntust.app.tigerduck.data.preferences

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Show guessed departments": a course's members list and a member's page name everyone's department
 * as their student ID has it, not the account's own alone as the school names it. Off by default,
 * as on the iPhone (tigerduck-app#1318): a transfer leaves the student ID behind. Device-local and
 * kept at a sign-out, in [AppPreferences]' file, whose full reset turns it off ([reload]).
 */
class GuessDepartmentsPreference internal constructor(private val prefs: SharedPreferences) {
    private val state = MutableStateFlow(read())

    /** For the members pages; the list's switch in its ⋮ and the one in Settings sit apart from them. */
    val flow: StateFlow<Boolean> = state.asStateFlow()

    var value: Boolean
        get() = state.value
        set(on) {
            prefs.edit().putBoolean(GUESS_DEPARTMENTS_KEY, on).apply()
            state.value = on
        }

    /** Reads the file again, once [AppPreferences.clearAllPrefs] has emptied it. */
    internal fun reload() {
        state.value = read()
    }

    private fun read() = prefs.getBoolean(GUESS_DEPARTMENTS_KEY, false)

    private companion object {
        const val GUESS_DEPARTMENTS_KEY = "guessDepartmentsInCourseMembers"
    }
}
