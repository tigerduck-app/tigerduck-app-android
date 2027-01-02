package org.ntust.app.tigerduck.ui.screen.mail

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.mail.ComposeMode
import org.ntust.app.tigerduck.mail.MarkFlag
import org.ntust.app.tigerduck.mail.imap.SpecialFolder
import org.ntust.app.tigerduck.mail.model.MailRow
import org.ntust.app.tigerduck.ui.component.arriving

/** Where a mail is: a UID alone names two different mails in All mail. */
internal data class MailPlace(val folder: String, val uid: Long) {
    /** Above the newest of its folder that the list [held]: not an older page's, nor one of a folder read for the first time. */
    fun arrivedAfter(held: Set<MailPlace>): Boolean = held.filter { it.folder == folder }.maxOfOrNull { it.uid }?.let { uid > it } == true
}

/** The mails [state] shows, a card each; those of [arrived] fade in. */
internal fun LazyListScope.mailRows(
    state: SchoolMailListViewModel.UiState,
    arrived: Set<MailPlace>,
    viewModel: SchoolMailListViewModel,
    onComposeFrom: (mode: ComposeMode, folder: String, uid: Long) -> Unit,
    onOpenMessage: (folder: String, uid: Long) -> Unit,
    preview: @Composable (row: MailRow, onOpen: () -> Unit) -> Unit,
) = items(state.displayed, key = { it.key }) { row ->
    val isDraft = state.kindOf(row.folder) == SpecialFolder.DRAFTS
    SwipeableMailCard(
        row = row,
        mailDomain = viewModel.mailDomain,
        writing = row.key in state.writing,
        // The row's own folder decides everything, never the selected chip: opened from All mail, a
        // Sent mail has to behave exactly as it would had the user opened Sent itself.
        onClick = { if (isDraft) onComposeFrom(ComposeMode.DRAFT, row.folder, row.uid) else onOpenMessage(row.folder, row.uid) },
        onToggleRead = { viewModel.toggleRead(row) },
        onToggleFlag = { viewModel.toggle(row, MarkFlag.FLAGGED) }.takeIf { row.folder in state.flagFolders },
        onAnswer = { mode: ComposeMode -> onComposeFrom(mode, row.folder, row.uid) }.takeUnless { isDraft },
        onMove = { viewModel.requestMove(row) },
        onDelete = { viewModel.delete(row) },
        preview = { onOpen -> preview(row, onOpen) },
        modifier = arriving(isNew = MailPlace(row.folder, row.uid) in arrived, anyNew = arrived.isNotEmpty()).padding(start = 16.dp, end = 16.dp, top = 8.dp),
    )
}
