package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import org.ntust.app.tigerduck.data.model.AppFeature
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
    TabEditorContent(
        tabs = appState.configuredTabs,
        onTabs = { appState.configuredTabs = it },
        onHaptic = { Haptics.perform(context, HapticScenario.TabReorder) },
        onBack = onBack,
    )
}

/**
 * The editor over [tabs] as they are stored, which another device may change while it is open; only
 * what is selected is the editor's own. A selection is no change of theirs to store ([onTabs]).
 */
@Composable
internal fun TabEditorContent(
    tabs: List<AppFeature>,
    onTabs: (List<AppFeature>) -> Unit,
    onHaptic: () -> Unit,
    onBack: () -> Unit,
    showExample: Boolean = true,
) {
    var selected by remember { mutableStateOf<AppFeature?>(null) }
    TabBarEditor(
        edit = TabBarEdit(tabs, selected),
        onEdit = { next ->
            selected = next.selected
            if (next.tabs != tabs) onTabs(next.tabs)
        },
        onHaptic = onHaptic,
        onBack = onBack,
        showExample = showExample,
    )
}
