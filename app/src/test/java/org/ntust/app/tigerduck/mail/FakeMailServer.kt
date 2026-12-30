package org.ntust.app.tigerduck.mail

import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import org.ntust.app.tigerduck.mail.compose.DraftRecipients
import org.ntust.app.tigerduck.mail.imap.AppendFlag
import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.imap.MailSessionFactory
import org.ntust.app.tigerduck.mail.mime.AddressParser
import org.ntust.app.tigerduck.mail.model.FolderStatus
import org.ntust.app.tigerduck.mail.model.MailAddress
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.model.MailPage
import org.ntust.app.tigerduck.mail.model.MailSummary
import java.io.ByteArrayInputStream
import java.io.OutputStream
import java.time.Instant
import java.util.Properties

/** An in-memory mailbox behind the MailSession interface, for logic tests. */
class FakeMailServer {
    class Stored(var summary: MailSummary, val body: MailBody)

    var uidValidity = 1L
    var nextUid = 1L
    val folders = linkedMapOf<String, MutableList<Stored>>(
        "INBOX" to mutableListOf(), "寄件備份匣" to mutableListOf(), "草稿匣" to mutableListOf(),
        "廣告信匣" to mutableListOf(), "回收筒" to mutableListOf(),
    )
    var openError: MailError? = null
    private val callErrors = ArrayDeque<MailError?>()

    /** Thrown once by the next session call, then cleared. */
    var nextCallError: MailError?
        get() = callErrors.firstOrNull()
        set(value) {
            callErrors.clear()
            if (value != null) callErrors.addLast(value)
        }

    /** Queues one outcome per successive session call (any method); `null` lets that call through untouched. Lets a test skip a liveness probe before failing the call it actually cares about. */
    fun queueCallErrors(vararg errors: MailError?) {
        callErrors.clear()
        callErrors.addAll(errors)
    }
    /** Every page a session fetched, by folder and cursor: a page answered on the phone adds nothing. */
    val pageFetches = mutableListOf<Pair<String, Int?>>()

    /** Fires inside a page fetch, before it reads the folder: a test acts while a page is out. */
    var onFetchPage: (() -> Unit)? = null

    /** How many times a session listed a folder's UIDs, which the search index does before it fetches. */
    var undeletedUidsCalls = 0

    /** Fires inside a UID listing, before it answers: a test reads what is on screen while a download plans. */
    var onUndeletedUids: (() -> Unit)? = null
    var expungeOnMove = true

    /** Every name a session was asked to CREATE, in order — what a test asserts on to prove nothing is created speculatively. */
    val createAttempts = mutableListOf<String>()

    /** Names the server refuses to CREATE, standing in for no permission, a quota or hierarchy rules. */
    val refuseCreate = mutableSetOf<String>()

    /** When true, `move`/`deletePermanently` flag \Deleted (and, for `move`, COPY) before throwing a network error -- simulating the flag having landed server-side even though the call itself failed. */
    var failAfterFlag = false
    var opens = 0
        private set

    /** How many LISTs sessions were asked for; a folder list the repository serves from its own resolution adds nothing here. */
    var listCalls = 0

    /** Fires inside a LIST, before it answers: a test acts while a folder list is out. */
    var onListFolders: (() -> Unit)? = null

    /** Fires inside a STORE of the seen flag, before it takes: a test acts while a mark-read is on the server. */
    var onSetSeen: (() -> Unit)? = null

    /** Set, a STORE of the seen flag marks this many of the mail it names, then is refused, as a NO after some FETCHes. */
    var refuseSeenAfter: Int? = null

    /** One `UID STORE` of the seen flag as it landed: whose login sent it, and which mail it named. */
    data class SeenStore(val login: String, val folder: String, val uids: List<Long>, val seen: Boolean)

    /** Every STORE of the seen flag that landed, in order; one refused under a moved UIDVALIDITY adds nothing. */
    val seenStores = java.util.Collections.synchronizedList(mutableListOf<SeenStore>())

    /** Fires inside a STORE of `\Flagged`, before it takes: a test acts while a flag is on the server. */
    var onSetFlagged: (() -> Unit)? = null

    /** Set, a STORE of `\Flagged` flags this many of the mail it names, then is refused, as [refuseSeenAfter] does for read. */
    var refuseFlaggedAfter: Int? = null

    /** Every STORE of `\Flagged` that landed, in order, its value as [SeenStore.seen]. */
    val flagStores = java.util.Collections.synchronizedList(mutableListOf<SeenStore>())

    /** Folders whose PERMANENTFLAGS leave `\Flagged` out; every other folder keeps it. */
    val foldersWithoutFlagged = mutableSetOf<String>()

    /** How many times a session was asked whether a folder keeps `\Flagged`: a cached answer adds nothing. */
    var storesFlaggedChecks = 0

    /** How many times a session was actually asked for a mail's raw source -- a cache hit adds nothing here. */
    var rawSourceFetches = 0
        private set
    var openSessions = 0
        private set

    /** How many times a session was actually asked for a mail's body. */
    var bodyFetches = 0

    /** Fires inside a body fetch, before it answers: a test reads what is on screen while one is out. */
    var onFetchBody: (() -> Unit)? = null

    /** When true, `fetchBody` throws a network error instead of returning the mail's body. */
    var failBodyFetch = false
    val passwords = mutableMapOf("B10000001" to "pw")

    fun deliver(
        subject: String,
        folder: String = "INBOX",
        from: MailAddress = MailAddress(null, "x@example.com"),
        seen: Boolean = false,
        messageId: String? = null,
        body: MailBody = MailBody(null, "body of $subject", emptyList(), emptyMap()),
        sizeBytes: Long = 100,
        receivedAt: Instant? = null,
    ): Long {
        val uid = nextUid++
        folders.getOrPut(folder) { mutableListOf() } += Stored(
            MailSummary(uid, from, emptyList(), emptyList(), emptyList(), subject, null, receivedAt,
                MailFlags.NONE.copy(seen = seen), sizeBytes, false, messageId, null, null),
            body,
        )
        return uid
    }

    fun subjects(folder: String) = folders.getValue(folder).map { it.summary.subject }

    fun factory() = MailSessionFactory { credentials ->
        openError?.let { throw it }
        if (passwords[credentials.loginName] != credentials.password) throw MailError.AuthFailed()
        opens++
        openSessions++
        FakeSession(credentials.loginName)
    }

    /** The To, Cc and Bcc headers of a draft as another mail app wrote them, by UID; others have only what their summary names. */
    val draftHeaders = mutableMapOf<Long, Triple<String?, String?, String?>>()

    /** [login]: whose session this is, as its LOGIN named them. */
    inner class FakeSession(private val login: String = "") : MailSession {
        private var closed = false

        private fun <T> call(block: () -> T): T {
            check(!closed) { "session used after close" }
            if (callErrors.isNotEmpty()) callErrors.removeFirst()?.let { throw it }
            return block()
        }

        private fun list(folder: String) = folders[folder] ?: throw MailError.Protocol("no folder $folder")

        override fun noop() = call { Unit }

        override fun listFolders() = call {
            listCalls++
            onListFolders?.invoke()
            folders.keys.toList()
        }

        override fun createFolder(name: String) = call {
            createAttempts += name
            if (name in refuseCreate) throw MailError.Protocol("cannot create $name")
            val _ = folders.getOrPut(name) { mutableListOf() }
            Unit
        }

        override fun status(folder: String) = call {
            val l = list(folder)
            FolderStatus(uidValidity, nextUid, l.size, l.count { !it.summary.flags.seen })
        }

        override fun fetchPage(folder: String, beforeSeq: Int?, pageSize: Int) = call {
            pageFetches += folder to beforeSeq
            onFetchPage?.invoke()
            val l = list(folder).sortedBy { it.summary.uid }
            val end = (beforeSeq ?: (l.size + 1)) - 1
            if (end < 1) MailPage(uidValidity, l.size, emptyList(), null) else {
                val start = maxOf(1, end - pageSize + 1)
                MailPage(uidValidity, l.size, l.subList(start - 1, end).reversed().map { it.summary }
                    .filterNot { it.flags.deleted }, if (start > 1) start else null)
            }
        }

        override fun fetchSince(folder: String, fromUid: Long) =
            call { list(folder).map { it.summary }.filter { it.uid >= fromUid } }

        override fun fetchByUids(folder: String, uids: List<Long>) =
            call { list(folder).map { it.summary }.filter { it.uid in uids }.sortedByDescending { it.uid } }

        override fun refreshFlags(folder: String, uids: List<Long>) =
            call { list(folder).filter { it.summary.uid in uids }.associate { it.summary.uid to it.summary.flags } }

        override fun fetchBody(folder: String, uid: Long) = call {
            bodyFetches++
            onFetchBody?.invoke()
            if (failBodyFetch) throw MailError.Network()
            find(folder, uid).body
        }

        override fun draftRecipients(folder: String, uid: Long, uidValidity: Long?) = call {
            if (uidValidity != null && uidValidity != this@FakeMailServer.uidValidity) throw MailError.FolderChanged()
            draftHeaders[uid]?.let { (to, cc, bcc) -> DraftRecipients.ofHeaders(to, cc, bcc, this@FakeMailServer.uidValidity) }
                ?: find(folder, uid).summary.let { DraftRecipients.of(it.to, it.cc, emptyList(), this@FakeMailServer.uidValidity) }
        }

        override fun writeRawSource(folder: String, uid: Long, out: OutputStream) = call {
            rawSourceFetches++
            out.write("Subject: ${find(folder, uid).summary.subject}\r\n\r\nraw".toByteArray())
        }

        override fun writeAttachment(folder: String, uid: Long, partId: String, out: OutputStream, uidValidity: Long?) =
            call { refuseUnder(uidValidity); out.write("attachment $partId".toByteArray()) }

        override fun setSeen(folder: String, uids: List<Long>, seen: Boolean, uidValidity: Long?) = call {
            refuseUnder(uidValidity)
            onSetSeen?.invoke()
            val landed = refuseSeenAfter?.let { uids.take(it) } ?: uids
            list(folder).filter { it.summary.uid in landed }.forEach { it.summary = it.summary.copy(flags = it.summary.flags.copy(seen = seen)) }
            if (landed.size < uids.size) throw MailError.Protocol("NO STORE refused partway")
            seenStores += SeenStore(login, folder, uids, seen)
        }

        override fun setFlagged(folder: String, uids: List<Long>, flagged: Boolean, uidValidity: Long?) = call {
            refuseUnder(uidValidity)
            onSetFlagged?.invoke()
            val landed = refuseFlaggedAfter?.let { uids.take(it) } ?: uids
            list(folder).filter { it.summary.uid in landed }.forEach { it.summary = it.summary.copy(flags = it.summary.flags.copy(flagged = flagged)) }
            if (landed.size < uids.size) throw MailError.Protocol("NO STORE refused partway")
            flagStores += SeenStore(login, folder, uids, flagged)
        }

        override fun storesFlagged(folder: String): Boolean = call {
            storesFlaggedChecks++
            folder !in foldersWithoutFlagged
        }

        override fun setAnswered(folder: String, uid: Long) = call {
            val s = find(folder, uid)
            s.summary = s.summary.copy(flags = s.summary.flags.copy(answered = true))
        }

        override fun move(folder: String, uid: Long, target: String, ownedDeleted: Set<Long>, uidValidity: Long?) = call {
            refuseUnder(uidValidity)
            val s = find(folder, uid)
            val copyUid = nextUid++
            list(target) += Stored(s.summary.copy(uid = copyUid), s.body)
            if (failAfterFlag) {
                s.summary = s.summary.copy(flags = s.summary.flags.copy(deleted = true))
                throw MailError.Network()
            }
            if (expungeOnMove) list(folder).remove(s) else s.summary = s.summary.copy(flags = s.summary.flags.copy(deleted = true))
            expungeOnMove
        }

        override fun deletePermanently(folder: String, uid: Long, ownedDeleted: Set<Long>, uidValidity: Long?) = call {
            refuseUnder(uidValidity)
            if (failAfterFlag) {
                val s = find(folder, uid)
                s.summary = s.summary.copy(flags = s.summary.flags.copy(deleted = true))
                throw MailError.Network()
            }
            list(folder).remove(find(folder, uid))
        }

        override fun undeletedUids(folder: String) = call {
            undeletedUidsCalls++
            onUndeletedUids?.invoke()
            list(folder).filterNot { it.summary.flags.deleted }.map { it.summary.uid }
        }

        override fun allUids(folder: String) = call { list(folder).map { it.summary.uid } }

        override fun append(folder: String, rfc822: ByteArray, flags: Set<AppendFlag>) = call {
            val msg = MimeMessage(Session.getInstance(Properties()), ByteArrayInputStream(rfc822))
            val from = AddressParser.parseList(msg.getHeader("From")?.firstOrNull()).firstOrNull()
            deliver(msg.subject.orEmpty(), folder, from ?: MailAddress(null, "unknown@x"),
                seen = AppendFlag.SEEN in flags, messageId = msg.messageID)
            fun header(name: String) = msg.getHeader(name)?.joinToString(", ")
            draftHeaders[list(folder).last().summary.uid] = Triple(header("To"), header("Cc"), header("Bcc"))
        }

        override fun hasRecentMessageId(folder: String, messageId: String, window: Int) =
            call { list(folder).takeLast(window).any { it.summary.messageId == messageId } }

        override fun newestSenderName(folder: String, address: String, window: Int) = call {
            list(folder).takeLast(window).reversed().map { it.summary.from }
                .firstOrNull { it != null && it.address.equals(address, true) && !it.name.isNullOrBlank() }?.name
        }

        override fun close() {
            if (!closed) openSessions--
            closed = true
        }

        /** As a write's SELECT answers: a UID read under another UIDVALIDITY names another mail, and nothing is sent. */
        private fun refuseUnder(uidValidity: Long?) {
            if (uidValidity != null && uidValidity != this@FakeMailServer.uidValidity) throw MailError.FolderChanged()
        }

        private fun find(folder: String, uid: Long) =
            list(folder).firstOrNull { it.summary.uid == uid } ?: throw MailError.Protocol("gone")
    }
}
