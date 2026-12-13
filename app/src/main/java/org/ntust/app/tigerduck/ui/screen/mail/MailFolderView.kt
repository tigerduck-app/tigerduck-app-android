package org.ntust.app.tigerduck.ui.screen.mail

import org.ntust.app.tigerduck.mail.imap.FolderSelection
import org.ntust.app.tigerduck.mail.imap.ResolvedFolders
import org.ntust.app.tigerduck.mail.imap.SpecialFolder
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailListViewModel.FolderChip
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailListViewModel.UiState

/**
 * The list over [folders]: their chips, the folders All mail merges, and the selection kept where
 * [folders] still has it, else the inbox. Rows and cursors of a folder no longer on screen go with
 * it. The phone's folders paint the list first on a cold start, and the server's LIST replaces them
 * ([SchoolMailListViewModel.load]), so a selection made on the one is kept on the other.
 */
internal fun UiState.withFolders(folders: ResolvedFolders): UiState {
    val merged = FolderSelection.AllMail.foldersIn(folders)
    val real = SpecialFolder.entries.mapNotNull { kind -> folders.nameOf(kind)?.let { FolderChip(FolderSelection.Real(it), kind) } }
    // All mail only earns a chip when there are at least two folders to merge; otherwise it would
    // just be a second name for the one that resolved. It leads the row -- it is the default view,
    // not an extra one tacked on at the end.
    val chips = if (merged.size > 1) listOf(FolderChip(FolderSelection.AllMail, null)) + real else real
    // Fallback once All mail isn't available (or the previous selection no longer resolves): the
    // real Inbox folder, same as the default before All mail existed.
    val inbox = FolderSelection.Real(folders.nameOf(SpecialFolder.INBOX) ?: "INBOX")
    val keep = when {
        chips.any { it.selection == selected } -> selected
        selected is FolderSelection.Real && selected.name in folders.others -> selected
        else -> inbox
    }
    val shown = copy(chips = chips, others = folders.others, selected = keep, mergedFolders = merged)
    val targets = shown.targets.toSet()
    return shown.copy(messages = messages.filter { it.folder in targets }, cursors = cursors.filterKeys { it in targets })
}

/** Every folder of [folders] a mail can be moved to, the special ones by their own kind. */
internal fun moveTargetsIn(folders: ResolvedFolders): List<SchoolMailListViewModel.MoveTarget> =
    SpecialFolder.entries.mapNotNull { kind -> folders.nameOf(kind)?.let { SchoolMailListViewModel.MoveTarget(it, kind) } } +
        folders.others.map { SchoolMailListViewModel.MoveTarget(it, null) }
