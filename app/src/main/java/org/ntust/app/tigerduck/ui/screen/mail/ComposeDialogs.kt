package org.ntust.app.tigerduck.ui.screen.mail

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.ComposeMode
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog

/**
 * What leaving a mail being written asks. Save and Delete are offered for any; a mail opened from
 * the drafts can also be left as it was stored. One whose stored draft never loaded has nothing
 * of it to delete, so it offers only that.
 */
@Composable
internal fun LeaveComposeDialog(
    mode: ComposeMode,
    opensStoredDraft: Boolean,
    onSave: () -> Unit,
    onDiscardChanges: () -> Unit,
    onDelete: () -> Unit,
    onKeepEditing: () -> Unit,
) {
    TigerDuckDialog(
        onDismissRequest = onKeepEditing,
        title = stringResource(R.string.school_mail_leave_title),
        confirmText = stringResource(R.string.school_mail_save_draft),
        onConfirm = onSave,
        dismissText = stringResource(R.string.school_mail_keep_editing),
        onDismiss = onKeepEditing,
    ) {
        if (mode == ComposeMode.DRAFT) {
            TextButton(onClick = onDiscardChanges, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.school_mail_discard_changes))
            }
        }
        if (mode != ComposeMode.DRAFT || opensStoredDraft) {
            TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.school_mail_delete_draft), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** Asked before every send; a mail without a subject is asked about in those words. */
@Composable
internal fun SendConfirmDialog(hasSubject: Boolean, onSend: () -> Unit, onKeepEditing: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onKeepEditing,
        title = stringResource(if (hasSubject) R.string.school_mail_send_confirm_title else R.string.school_mail_empty_subject_title),
        confirmText = stringResource(R.string.school_mail_send),
        onConfirm = onSend,
        dismissText = stringResource(R.string.school_mail_keep_editing),
        onDismiss = onKeepEditing,
    )
}
