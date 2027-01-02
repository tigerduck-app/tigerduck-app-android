package org.ntust.app.tigerduck.ui.component

import androidx.activity.compose.BackHandler
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.navigation.AskBeforeLeaving
import org.ntust.app.tigerduck.ui.navigation.HeldMove
import org.ntust.app.tigerduck.ui.navigation.LocalLeaveGuard

/**
 * What an editor's Cancel (or back arrow, or a tap outside its dialog) calls: [close] at once without
 * changes, and with them only after Discard changes, asked against Keep editing, as iOS's
 * EditorCancelButton. The system's Back asks the same, and only while there is something to lose, so
 * without changes the predictive back shows the page under this one as anywhere else. So does a
 * bottom-bar tap or a link, either of which would pop the page ([LocalLeaveGuard]); what it asked for
 * is done once the changes are discarded and the editor is closed.
 */
@Composable
internal fun rememberEditorClose(hasChanges: Boolean, close: () -> Unit): () -> Unit {
    // Not kept across a recreation: a dialog restored under an editor that is one itself could not be reached.
    var asks by remember { mutableStateOf(false) }
    // Discarded: as the page slides away, it asks nothing more.
    var left by remember { mutableStateOf(false) }
    val heldMove = remember { HeldMove() }
    val asksFirst = hasChanges && !left
    val leave = { if (asksFirst) asks = true else close() }
    BackHandler(enabled = asksFirst, onBack = leave)
    LocalLeaveGuard.current?.let { guard ->
        AskBeforeLeaving(guard) { move ->
            if (heldMove.ask(move, left = left, cannotLeave = false, nothingToLose = !hasChanges)) asks = true
        }
    }
    if (asks) {
        DiscardChangesDialog(
            onDiscard = {
                asks = false
                left = true
                heldMove.release(close)
            },
            onKeepEditing = {
                asks = false
                heldMove.drop()
            },
        )
    }
    return leave
}

@Composable
private fun DiscardChangesDialog(onDiscard: () -> Unit, onKeepEditing: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onKeepEditing,
        confirmText = stringResource(R.string.action_discard_changes),
        onConfirm = onDiscard,
        confirmColors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ),
        dismissText = stringResource(R.string.action_keep_editing),
    )
}
