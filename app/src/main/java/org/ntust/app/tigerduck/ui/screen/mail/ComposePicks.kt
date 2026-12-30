package org.ntust.app.tigerduck.ui.screen.mail

import org.ntust.app.tigerduck.mail.compose.ComposeRules
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailComposeViewModel.ComposeError
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailComposeViewModel.UiState

/** Whether the mail as it stands is within the server's size limit. */
internal val UiState.fitsSizeLimit: Boolean
    get() {
        // A [ComposeAttachment.Source.Local] size is raw and still grows in base64; an Original's is
        // already the encoded octet count IMAP reported and is added as-is.
        val (raw, encoded) = attachments.partition { it.source is ComposeAttachment.Source.Local }
        return ComposeRules.fitsSizeLimit(body, raw.map { it.sizeBytes }, encoded.map { it.sizeBytes })
    }

/** Whether anything picked, a file or a contact, is still to join the mail: it is not sent or saved without it. */
internal val UiState.picking: Boolean get() = pendingPicks > 0 || contactsReading.isNotEmpty()

/** The contacts picked for [slot] start or end being read. Its row is open meanwhile, and stays so with one in it. */
internal fun UiState.contactReading(slot: SchoolMailComposeViewModel.RecipientSlot, reading: Boolean): UiState {
    val next = copy(contactsReading = if (reading) contactsReading + slot else contactsReading - slot)
    return next.copy(showCcBcc = next.showCcBcc || next.usesCcBcc).endedWait()
}

/** A pick begins to load. Only the first of several loading at once clears what an earlier pick was refused for. */
internal fun UiState.pickStarted(): UiState =
    if (pendingPicks > 0) copy(pendingPicks = pendingPicks + 1) else copy(pendingPicks = 1, pickRefused = false, error = null, errorAcknowledged = false)

/**
 * [picked] join the mail, each measured against the room left as it is added, so picks loading at
 * once never pass the limit together. One that does not fit, or could not be read at all (null), is
 * refused, never silently dropped; one already attached is left as it is.
 */
internal fun UiState.withPicked(picked: List<ComposeAttachment?>): UiState {
    var next = this
    for (file in picked) {
        if (file != null && next.attachments.any { it.id == file.id }) continue
        val added = file?.let { next.copy(attachments = next.attachments + it) }
        next = if (added != null && added.fitsSizeLimit) added else next.pickRefused()
    }
    return next
}

/** Without the popup over a mail being deleted or already closing. */
private fun UiState.pickRefused() = copy(pickRefused = true, error = ComposeError.TooLarge, errorAcknowledged = sending || done)

/**
 * A pick has loaded. With the last of them, a save that waited for them ends its wait: it goes on
 * unless a file was refused, which is then told again, or the draft would be kept without it.
 */
internal fun UiState.pickEnded(): UiState = copy(pendingPicks = pendingPicks - 1).endedWait()

private fun UiState.endedWait(): UiState {
    if (!savesOnceAttached || picking) return this
    val ended = copy(savesOnceAttached = false)
    return if (pickRefused) ended.pickRefused() else ended
}

/** An edit answers the last error, except a refused file's: that stays until the next pick, as the file is still missing. */
internal fun UiState.edited(): UiState =
    if (pickRefused && error == ComposeError.TooLarge) this else copy(error = null, errorAcknowledged = false)
