package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R

/**
 * The question both TigerSync screens ask when a category comes back on and the account's copy
 * differs from this phone's ([SettingsViewModel.reenableConflict]): the server's copy or this
 * phone's. It waits for an answer, so a tap outside does not close it.
 */
@Composable
internal fun ReenableConflictDialog(viewModel: SettingsViewModel) {
    val conflict by viewModel.reenableConflict.collectAsState()
    val shown = conflict ?: return
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.sync_conflict_title)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.sync_conflict_reenable_message),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    shown.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { viewModel.resolveReenableConflict(keepLocal = false) }) {
                Text(stringResource(R.string.sync_conflict_use_server))
            }
        },
        dismissButton = {
            TextButton(onClick = { viewModel.resolveReenableConflict(keepLocal = true) }) {
                Text(stringResource(R.string.sync_conflict_use_local))
            }
        },
    )
}
