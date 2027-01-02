package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.runtime.Composable
import org.ntust.app.tigerduck.ui.AppState

/** "Show withdrawn courses" (二次退選), last of the class table's switches. */
@Composable
internal fun ShowWithdrawnSetting(appState: AppState) {
    SettingsToggleRow(SettingsRow.SHOW_WITHDRAWN_COURSES.label(), appState.showWithdrawnCourses) { appState.showWithdrawnCourses = it }
}
