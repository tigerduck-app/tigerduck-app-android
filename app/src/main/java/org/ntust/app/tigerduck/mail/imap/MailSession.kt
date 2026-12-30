package org.ntust.app.tigerduck.mail.imap

import org.ntust.app.tigerduck.mail.MailCredentials
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MarkFlag
import org.ntust.app.tigerduck.mail.compose.DraftRecipients
import org.ntust.app.tigerduck.mail.index.MailSearchText
import org.ntust.app.tigerduck.mail.model.FolderStatus
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.model.MailPage
import org.ntust.app.tigerduck.mail.model.MailSummary
import java.io.Closeable
import java.io.OutputStream

enum class AppendFlag { SEEN, DRAFT }

/**
 * One authenticated IMAP connection. Blocking and single-threaded: callers
 * run it on an IO dispatcher and never share it between coroutines at once.
 * Every method throws [org.ntust.app.tigerduck.mail.MailError].
 */
interface MailSession : Closeable {
    /**
     * How many times this session has sent the password: once as it opened, and again for each
     * further connection the IMAP library opened under it.
     */
    val logins: Int get() = 1

    /**
     * Whether what goes out now is the waiting marks alone. A further connection opened for them
     * then sends no password while the last login went unanswered ([MailLogins]).
     */
    var forMarksAlone: Boolean
        get() = false
        set(_) = Unit

    /** Whether a further connection's login went unanswered: this session then opens no other, and is of no more use. */
    val lostLogin: Boolean get() = false

    /** A cheap round trip that proves the connection is still alive without SELECTing (or deselecting) any folder. */
    fun noop()
    fun listFolders(): List<String>

    /**
     * `CREATE` a folder that holds messages. [name] is the decoded name, the
     * same form [listFolders] hands back: the IMAP layer does the modified
     * UTF-7 itself, so passing an already-encoded name creates a mailbox
     * literally called that.
     *
     * A server that refuses because the folder is already there counts as
     * success — another client, or a racing operation of ours, may have just
     * created it.
     */
    fun createFolder(name: String)
    fun status(folder: String): FolderStatus

    /** [folder]'s UIDVALIDITY. An implementation that holds the folder open answers from it without a round trip of its own. */
    fun uidValidity(folder: String): Long = status(folder).uidValidity
    fun fetchPage(folder: String, beforeSeq: Int?, pageSize: Int): MailPage
    fun fetchSince(folder: String, fromUid: Long): List<MailSummary>
    fun fetchByUids(folder: String, uids: List<Long>): List<MailSummary>
    fun refreshFlags(folder: String, uids: List<Long>): Map<Long, MailFlags>
    fun fetchBody(folder: String, uid: Long): MailBody

    /** Who draft [uid] is to, its Bcc included, as its headers say now. [uidValidity] as on [move]. */
    fun draftRecipients(folder: String, uid: Long, uidValidity: Long?): DraftRecipients
    fun writeRawSource(folder: String, uid: Long, out: OutputStream)

    /** [uidValidity] as on [move]: under another, nothing is written. */
    fun writeAttachment(folder: String, uid: Long, partId: String, out: OutputStream, uidValidity: Long? = null)
    /**
     * One `UID STORE` of [uids] in [folder], `+FLAGS (\Seen)` or `-FLAGS (\Seen)`: a UID gone
     * since is skipped by the server. [uidValidity] as on [move]: under another, nothing is sent.
     */
    fun setSeen(folder: String, uids: List<Long>, seen: Boolean, uidValidity: Long? = null)

    /** [setSeen] for `\Flagged` (#860): `+FLAGS (\Flagged)` or `-FLAGS (\Flagged)`. */
    fun setFlagged(folder: String, uids: List<Long>, flagged: Boolean, uidValidity: Long? = null)

    /** [setSeen] or [setFlagged], whichever [flag] names. */
    fun setFlag(flag: MarkFlag, folder: String, uids: List<Long>, on: Boolean, uidValidity: Long? = null) = when (flag) {
        MarkFlag.SEEN -> setSeen(folder, uids, on, uidValidity)
        MarkFlag.FLAGGED -> setFlagged(folder, uids, on, uidValidity)
    }

    /** Whether [folder] keeps `\Flagged`: its PERMANENTFLAGS name it, or `\*`, any flag (RFC 3501 §7.1). */
    fun storesFlagged(folder: String): Boolean
    fun setAnswered(folder: String, uid: Long)

    /**
     * COPY + `\Deleted`; EXPUNGE only if every `\Deleted` mail in [folder] is
     * ours. Returns whether it expunged. On throw, [uid] may already be
     * `\Deleted` on the server (the flag is set before the EXPUNGE check);
     * the caller must still record it as owned so a later call can expunge it.
     *
     * [uidValidity], when given, is the UIDVALIDITY [uid] was read under: the folder as selected
     * for the write must still have it, or [org.ntust.app.tigerduck.mail.MailError.FolderChanged]
     * is thrown before anything is sent, since under another the UID names another mail.
     */
    fun move(folder: String, uid: Long, target: String, ownedDeleted: Set<Long>, uidValidity: Long? = null): Boolean

    /**
     * Sets `\Deleted` and EXPUNGEs only if every `\Deleted` mail in [folder]
     * is ours. Returns whether it expunged. On throw, [uid] may already be
     * `\Deleted` on the server; the caller must still record it as owned so
     * a later call can expunge it. [uidValidity] as on [move].
     */
    fun deletePermanently(folder: String, uid: Long, ownedDeleted: Set<Long>, uidValidity: Long? = null): Boolean

    /** The UIDs of [folder]'s mail not flagged `\Deleted`, in no particular order. */
    fun undeletedUids(folder: String): List<Long>

    /**
     * Every UID of [folder], `\Deleted` mail included, in no particular order: the place of each,
     * in ascending order, is its sequence number, which [fetchPage] pages by.
     */
    fun allUids(folder: String): List<Long>

    /**
     * What a search reads of each of [uids]: its text, plain or taken out of its HTML
     * ([MailSearchText]), never its attachments or images. A mail gone since is left out.
     */
    fun fetchSearchTexts(folder: String, uids: List<Long>): Map<Long, String> =
        uids.associateWith { MailSearchText.of(fetchBody(folder, it)) }
    fun append(folder: String, rfc822: ByteArray, flags: Set<AppendFlag>)
    fun hasRecentMessageId(folder: String, messageId: String, window: Int): Boolean
    fun newestSenderName(folder: String, address: String, window: Int): String?
}

fun interface MailSessionFactory {
    /** What became of the logins its connections sent. A factory that keeps none, as a test's, has lost none. */
    val logins: MailLogins get() = MailLogins()

    /** Connects and logs in. Throws [org.ntust.app.tigerduck.mail.MailError]. */
    fun open(credentials: MailCredentials): MailSession

    /**
     * [open], asking [stillWanted] once the server is reached and before the password goes: a no
     * closes the connection and throws [org.ntust.app.tigerduck.mail.MailError.Abandoned].
     */
    fun open(credentials: MailCredentials, stillWanted: () -> Boolean): MailSession {
        if (!stillWanted()) throw MailError.Abandoned()
        return open(credentials)
    }
}
