package org.ntust.app.tigerduck.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.ClassTableSwitch
import org.ntust.app.tigerduck.data.preferences.shown
import org.ntust.app.tigerduck.display.DisplayEdits
import org.ntust.app.tigerduck.shared.account.SignIn

/**
 * The class table's switches and the bottom bar's tabs as Settings and the bar read them: what
 * [prefs] holds, followed on [scope], as another device's edit, another student's sign-in and a
 * full reset change it too. An edit goes through [edits], under the sign-in of the moment.
 */
internal class DisplayChoiceStates(
    private val prefs: AppPreferences,
    private val edits: DisplayEdits,
    scope: CoroutineScope,
    private val signInNow: () -> SignIn,
) {
    private val switches = ClassTableSwitch.entries.associateWith { mutableStateOf(prefs.shown(it).value) }
    private var tabsState by mutableStateOf(prefs.configuredTabs)

    init {
        switches.forEach { (switch, state) -> scope.launch { prefs.shown(switch).collect { state.value = it } } }
        scope.launch { prefs.configuredTabsShown.collect { tabsState = it } }
    }

    operator fun get(switch: ClassTableSwitch): Boolean = switches.getValue(switch).value

    operator fun set(switch: ClassTableSwitch, on: Boolean) {
        edits.set(switch, on, signInNow())
        // What is stored: an edit under a sign-in that just ended is dropped.
        switches.getValue(switch).value = prefs.shown(switch).value
    }

    var tabs: List<AppFeature>
        get() = tabsState
        set(value) {
            edits.setTabs(value, signInNow())
            tabsState = prefs.configuredTabs
        }
}
