package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.data.preferences.MarkNowPreference
import org.ntust.app.tigerduck.data.preferences.ShowWithdrawnPreference

/** "Show withdrawn courses" (二次退選), last of the class table's switches. */
@Composable
internal fun ShowWithdrawnSetting(show: ShowWithdrawnPreference) {
    val on by show.flow.collectAsStateWithLifecycle()
    SettingsToggleRow(SettingsRow.SHOW_WITHDRAWN_COURSES.label(), on) { show.value = it }
}

/** "Mark current time", above Show classrooms, as on iOS. */
@Composable
internal fun MarkNowSetting(mark: MarkNowPreference) {
    val on by mark.flow.collectAsStateWithLifecycle()
    SettingsToggleRow(SettingsRow.MARK_NOW.label(), on) { mark.value = it }
}
