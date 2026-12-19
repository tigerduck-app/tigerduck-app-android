package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import org.ntust.app.tigerduck.ui.AppState
import org.ntust.app.tigerduck.ui.haptics.HapticScenario
import org.ntust.app.tigerduck.ui.haptics.Haptics
import org.ntust.app.tigerduck.ui.screen.settings.tabeditor.TabBarEdit
import org.ntust.app.tigerduck.ui.screen.settings.tabeditor.TabBarEditor

/**
 * Settings › Appearance › Customize bottom bar: the editor ([TabBarEditor]) over the user's bar,
 * which stores each change as it is made, felt as the tab editor's reorder.
 */
@Composable
fun TabEditorScreen(
    appState: AppState,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var edit by remember { mutableStateOf(TabBarEdit(appState.configuredTabs)) }
    TabBarEditor(
        edit = edit,
        onEdit = { next ->
            edit = next
            appState.configuredTabs = next.tabs
        },
        onHaptic = { Haptics.perform(context, HapticScenario.TabReorder) },
        onBack = onBack,
    )
}
