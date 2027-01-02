package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.mail.model.MailRow
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailMessageViewModel.Content

/**
 * The UIDVALIDITY the open mail was read under, with which [uid] names this mail and no other: its
 * body's, or, with no body to say it -- still loading, or one that could not be read -- what its
 * header, or the failed read, was under. Main thread, but for [known].
 */
internal class OpenMailVersion(
    private val repository: SchoolMailRepository,
    private val folder: String,
    private val uid: Long,
    private val state: StateFlow<SchoolMailMessageViewModel.UiState>,
) {
    @Volatile private var withoutBody: Long? = null

    /** Ahead of the header's own read: a page replaced between the two leaves the older version here, which a write is refused under. */
    suspend fun fromPhone() {
        withoutBody = repository.cachedPage(folder)?.takeIf { page -> page.messages.any { it.uid == uid } }?.uidValidity ?: withoutBody
    }

    /** The mail's header, as it was read. */
    fun header(row: MailRow): MailSummary {
        withoutBody = row.uidValidity ?: withoutBody
        return row.summary
    }

    fun unreadable(failure: MailError.Protocol) {
        withoutBody = failure.uidValidity ?: withoutBody
    }

    /** For a file, move or delete of the mail: thrown while unknown, as [uid] could by now name another mail. */
    fun known(): Long = (state.value.content as? Content.Ready)?.body?.uidValidity ?: withoutBody ?: throw MailError.FolderChanged()
}
