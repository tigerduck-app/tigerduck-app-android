package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.flashOnRequest

internal const val RESET_TAG = "tab_editor_reset"

/**
 * The bottom bar editor: the features to add as tiles above, the bar itself below. A tile or a tab
 * dragged lifts at once and follows the finger onto a tab, which it swaps with, or onto the empty
 * slot; a tab dragged up into the grid leaves the bar. A tile tapped, then a tab, does the same
 * without a drag. Each change goes to [onEdit] at once; [onHaptic] is felt on a lift and on each
 * new target. As it opens, and on Show me, it plays an example of a drag onto the bar and back,
 * unless [showExample] is off or the system wants none ([rememberExamplesOn]); a touch ends it.
 * Reset and Back end a drag first, so nothing a finger still holds lands after them.
 */
@Composable
internal fun TabBarEditor(
    edit: TabBarEdit,
    onEdit: (TabBarEdit) -> Unit,
    onHaptic: () -> Unit,
    onBack: () -> Unit,
    showExample: Boolean = true,
) {
    val drag = remember { TabDrag() }
    val latestEdit by rememberUpdatedState(edit)
    val latestOnEdit by rememberUpdatedState(onEdit)
    val latestOnHaptic by rememberUpdatedState(onHaptic)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val reach = with(density) { 24.dp.toPx() }
    val slack = with(density) { 16.dp.toPx() }
    val gestures = remember(drag, scope, reach, slack) {
        TabEditorGestures(drag, { latestEdit }, { latestOnEdit(it) }, { latestOnHaptic() }, scope, reach, slack)
    }
    val origin = remember { arrayOf(Offset.Zero) }
    val example = remember { TabEditorExample() }
    val examplesOn = showExample && rememberExamplesOn()
    // The stored tabs changed (Reset, a tap, TalkBack, another device): a drag matched against the
    // old bar ends, and so does the example showing its swap on it.
    val before = remember { arrayOf(edit.tabs) }
    LaunchedEffect(edit.tabs) {
        if (edit.tabs == before[0]) return@LaunchedEffect
        before[0] = edit.tabs
        gestures.letGo()
        example.stop()
    }
    // The system's Back too ends a drag before the page goes; once the finger is off, it is the page's.
    BackHandler(enabled = drag.held != null) {
        gestures.letGo()
        onBack()
    }
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { origin[0] = it.positionInRoot() }
            .endsExampleOnTouch(example),
    ) {
        val reset = stringResource(R.string.tab_editor_reset_default)
        PageScaffold(
            title = stringResource(R.string.tab_editor_title),
            onBack = {
                gestures.letGo()
                onBack()
            },
            actions = {
                TextButton(
                    onClick = {
                        gestures.letGo()
                        onEdit(TabBarEdit(AppFeature.defaultTabs))
                    },
                    modifier = Modifier.flashOnRequest(reset, shape = ButtonDefaults.textShape).testTag(RESET_TAG),
                ) { Text(reset) }
            },
            bottomBar = { TabEditorBar(drag.preview ?: edit, gestures) },
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        ) { padding ->
            TabEditorGrid(
                edit = drag.preview ?: edit,
                committed = edit,
                gestures = gestures,
                onShowExample = if (examplesOn) example::replay else null,
                modifier = Modifier.padding(padding),
            )
        }
        drag.lifted?.let { LiftedFeature(it, drag, origin[0]) }
        if (examplesOn) TabEditorExampleOverlay(example, edit, drag, origin[0])
    }
}
