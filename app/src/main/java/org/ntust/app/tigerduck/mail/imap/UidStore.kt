package org.ntust.app.tigerduck.mail.imap

import jakarta.mail.Flags
import org.eclipse.angus.mail.imap.IMAPFolder
import org.eclipse.angus.mail.imap.protocol.IMAPProtocol
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.model.MailFlags

/**
 * [uids] as an IMAP sequence set, in ascending order, each run of consecutive UIDs as a range:
 * `3,5:7,10`. A range takes only the UIDs inside it, all of which are in [uids], so the set names
 * those and no other.
 */
internal fun uidSet(uids: Collection<Long>): String {
    val sorted = uids.toSortedSet().toList()
    val runs = mutableListOf<String>()
    var i = 0
    while (i < sorted.size) {
        var j = i
        while (j + 1 < sorted.size && sorted[j + 1] == sorted[j] + 1) j++
        runs += if (j == i) "${sorted[i]}" else "${sorted[i]}:${sorted[j]}"
        i = j + 1
    }
    return runs.joinToString(",")
}

/** The command that marks [uids] read, or unread: `UID STORE 3,5:7 +FLAGS (\Seen)`. */
internal fun seenStore(uids: Collection<Long>, seen: Boolean): String = flagStore(uids, "\\Seen", seen)

/** The command that flags [uids], or unflags them: `UID STORE 3,5:7 +FLAGS (\Flagged)`. */
internal fun flaggedStore(uids: Collection<Long>, flagged: Boolean): String = flagStore(uids, "\\Flagged", flagged)

private fun flagStore(uids: Collection<Long>, flag: String, on: Boolean): String =
    "UID STORE ${uidSet(uids)} ${if (on) "+" else "-"}FLAGS ($flag)"

/**
 * Whether a folder with these PERMANENTFLAGS keeps `\Flagged`: named, or `\*`, any flag (RFC 3501
 * §7.1), which Angus reads as [Flags.Flag.USER]. Null, or empty, keeps nothing: an EXAMINE lists none.
 */
internal fun keepsFlagged(permanent: Flags?): Boolean =
    permanent != null && (permanent.contains(Flags.Flag.FLAGGED) || permanent.contains(Flags.Flag.USER))

internal fun Flags.toMailFlags() = MailFlags(
    seen = contains(Flags.Flag.SEEN),
    answered = contains(Flags.Flag.ANSWERED),
    flagged = contains(Flags.Flag.FLAGGED),
    deleted = contains(Flags.Flag.DELETED),
    draft = contains(Flags.Flag.DRAFT),
)

/** The folder as selected numbers its mail under [uidValidity], or nothing is sent: under another a UID names another mail. */
internal fun IMAPFolder.requireUidValidity(uidValidity: Long?) {
    if (uidValidity != null && this.uidValidity != uidValidity) throw MailError.FolderChanged()
}

/**
 * Sends [command] on the folder's connection. The server's FETCH answers reach the folder, so the
 * flags it keeps of its mail follow, and a NO or BAD throws.
 */
internal fun IMAPFolder.send(command: String) {
    doCommand(IMAPFolder.ProtocolCommand { p: IMAPProtocol ->
        val responses = p.command(command, null)
        p.notifyResponseHandlers(responses)
        p.handleResult(responses[responses.size - 1])
        null
    })
}
