package org.ntust.app.tigerduck.mail.compose

import org.ntust.app.tigerduck.mail.mime.AddressParser
import org.ntust.app.tigerduck.mail.mime.EncodedWords
import org.ntust.app.tigerduck.mail.mime.TextCleaning
import org.ntust.app.tigerduck.mail.model.MailAddress

/**
 * Who a stored draft is to, each recipient its own entry for the compose fields. None is dropped:
 * one no address can be read from, as another mail app may have left it, stays in its field, after
 * those that can be read, for the student to correct.
 */
data class DraftRecipients(
    val to: List<String> = emptyList(),
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
    /** The UIDVALIDITY the draft was read under: its UID names it under no other, and nothing of it is replaced or deleted without one. */
    val uidValidity: Long? = null,
) {
    companion object {
        /** From the draft's own headers, as they stand in it, or null for one it lacks. */
        fun ofHeaders(to: String?, cc: String?, bcc: String?, uidValidity: Long? = null) =
            DraftRecipients(entries(to), entries(cc), entries(bcc), uidValidity)

        fun of(to: List<MailAddress>, cc: List<MailAddress>, bcc: List<MailAddress>, uidValidity: Long? = null) =
            DraftRecipients(to.map(::entry), cc.map(::entry), bcc.map(::entry), uidValidity)

        private fun entries(header: String?): List<String> {
            val (readable, unreadable) = AddressParser.listTokens(header.orEmpty())
                .map { it to ComposeRules.sendableAddress(it) }
                .partition { (_, address) -> address != null }
            return readable.mapNotNull { (_, address) -> address?.let(::entry) } +
                unreadable.map { (token, _) -> TextCleaning.clean(EncodedWords.decode(token)).ifBlank { token } }
        }

        private fun entry(address: MailAddress) = ComposeRules.formatRecipients(listOf(address))
    }
}
