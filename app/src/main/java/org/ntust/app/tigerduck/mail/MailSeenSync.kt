package org.ntust.app.tigerduck.mail

import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.imap.SpecialFolder
import org.ntust.app.tigerduck.mail.index.MailIndexer
import org.ntust.app.tigerduck.mail.index.MailSearchIndex
import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.model.MailPage
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.store.MailStateStore
import org.ntust.app.tigerduck.mail.sync.PendingSeenScheduler
import org.ntust.app.tigerduck.shared.account.SignIn

/**
 * Read and unread for the real account (#840), as Thunderbird for Android marks them: on the phone
 * at once -- the queue ([PendingSeenQueue]), the cache, the search index and the lists, with no
 * network -- and on the server whenever a connection is there. Every hold of the repository's
 * connection sends the queue before its own command ([sendOn]), as Thunderbird runs its pending
 * commands before a sync reads the server's flags. A mark also sends it at once, in the background,
 * and asks for a run once the network is back ([PendingSeenScheduler]) when that fails. Until a
 * change has gone out, whatever is read from the server shows it ([overlay]).
 */
internal class MailSeenSync(
    private val account: MailAccount,
    private val state: MailStateStore,
    private val cache: MailCache,
    private val searchIndex: MailSearchIndex,
    private val scheduler: PendingSeenScheduler,
    private val scope: CoroutineScope,
    private val host: Host,
) {
    /** What this needs of the repository: its connection, its copy of the mail and its lists. */
    interface Host {
        /** A hold of the connection as [owner] while its sign-in is current, the queue sent first; see [sendOn]. */
        suspend fun <T> withSession(owner: MailAccount.Snapshot, block: (MailSession) -> T): T

        suspend fun cachedPage(folder: String): MailPage?

        /** Only a cached page of the version [uidValidity] names, when given; [stillWanted] as the write's own. */
        suspend fun updateCached(folder: String, uidValidity: Long?, stillWanted: () -> Boolean, transform: (MailSummary) -> MailSummary)

        suspend fun changed(change: MailChange)

        /** The index's owner while it is [signIn]'s; see [MailRepository]'s. */
        fun writerOfIndex(signIn: SignIn): MailIndexer.Owner?

        fun stillIndexOwner(owner: MailIndexer.Owner): Boolean
    }

    private val queue = PendingSeenQueue(state)

    /** Every mark's place among the marks of its mail, taken as it is made. */
    private val marks = IssuedMarks()

    /** How many mails [marks] holds, which a test reads to know it lets them go. */
    @VisibleForTesting
    internal val marksHeld: Int get() = marks.size

    /** The send the last mark started, which a test waits out. */
    @VisibleForTesting
    @Volatile
    internal var sending: Job? = null

    /** Whose queue a session's sends take from: the address it logs in for. */
    private val MailAccount.Snapshot.owner: String get() = credentials.address.lowercase()

    /**
     * Marks [uids] of [folder] read or unread for [signIn]'s student, on the phone, at once: queued
     * first, so a page read from the server from then on shows it, then into the cache, the index
     * and the lists, then sent in the background. Throws [MailError.Abandoned], with nothing
     * changed, once [signIn] is no longer the one signed in: the folder and UIDs would name mail of
     * whoever came next. Run to its end whatever becomes of the caller, so its parts agree.
     *
     * [uidValidity] is the version the caller read the mail under; where it did not say, the one
     * the phone knows it by ([versionOf]). One older than the folder's newest known is the mail of
     * a folder recreated since: nothing changes, the folder's list is told to read it again, and
     * [MailError.FolderChanged] is thrown. A mark the queue cannot hold -- no version known, or the
     * queue not stored -- goes to the server at once instead ([storeNow]).
     *
     * Each mark takes its revision as it is made, before anything waits ([IssuedMarks]): marks of
     * one mail land in the order they were made, whichever gets through first.
     */
    suspend fun mark(signIn: SignIn, folder: String, uidValidity: Long?, uids: List<Long>, seen: Boolean) {
        var made: String? = null
        try {
            val direct = withContext(Dispatchers.IO + NonCancellable) {
                // [signIn]'s own account, read with it off the caller's thread: never a later student's.
                val owner = account.snapshot()?.takeIf { it.signIn == signIn } ?: throw MailError.Abandoned()
                val page = host.cachedPage(folder)
                // Found once, and taken on whichever way the mark goes: the queue, or the server at once.
                val validity = uidValidity ?: versionOf(owner, folder, uids, page)
                val revision = queue.nextRevision()
                marks.issue(owner.owner, folder, validity, uids, seen, revision)
                made = owner.owner
                if (validity == null) return@withContext Direct(null, revision)
                val outranked = { uid: Long -> marks.newerThan(owner.owner, folder, validity, uid, revision) != null }
                when (queue.add(owner.owner, owner.clears, folder, validity, uids, seen, page?.uidValidity, revision, outranked)) {
                    PendingSeenQueue.Added.QUEUED -> onThePhone(owner.owner, signIn, folder, validity, uids, seen)
                    PendingSeenQueue.Added.STALE -> {
                        host.changed(MailChange.Changed(folder, signIn))
                        throw MailError.FolderChanged()
                    }
                    PendingSeenQueue.Added.LEFT -> throw MailError.Abandoned()
                    PendingSeenQueue.Added.NOT_STORED -> return@withContext Direct(validity, revision)
                }
                sending = scope.launch(Dispatchers.IO) { sendInBackground() }
                null
            }
            direct?.let { storeNow(signIn, folder, it.uidValidity, uids, seen, it.revision) }
        } finally {
            made?.let { owner -> withContext(Dispatchers.IO + NonCancellable) { marks.done(owner, folder, uids, queue.mailsQueued()) } }
        }
    }

    /** A mark that goes to the server at once ([storeNow]), under [uidValidity], made at [revision]. */
    private class Direct(val uidValidity: Long?, val revision: Long)

    /**
     * A queued mark into the cache, the index and the lists, each mail as the newest mark of it made
     * it: two marks of one mail made together land in any order, and the one to land last shows the
     * newer, not its own.
     */
    private suspend fun onThePhone(owner: String, signIn: SignIn, folder: String, uidValidity: Long, uids: List<Long>, seen: Boolean) {
        val shown = uids.associateWith { marks.newerThan(owner, folder, uidValidity, it, 0L) ?: seen }
        host.updateCached(folder, uidValidity, { signIn.isCurrent }) { s -> shown[s.uid]?.let { now -> s.copy(flags = s.flags.copy(seen = now)) } ?: s }
        shown.entries.groupBy({ it.value }, { it.key }).forEach { (now, part) -> markInIndex(signIn, folder, part, now, uidValidity) }
        uids.forEach { host.changed(MailChange.Seen(folder, it, shown.getValue(it), signIn)) }
    }

    /**
     * The version of [folder] that [uids] were read under, for a caller who did not say: their
     * row's cached page's or their body's, each kept with the version it was read in; else what the
     * phone knows of the folder now -- its cached page's, its downloaded mail's, or for the inbox
     * the last STATUS the account read. Null when it knows none.
     */
    private fun versionOf(owner: MailAccount.Snapshot, folder: String, uids: List<Long>, page: MailPage?): Long? =
        page?.takeIf { p -> p.messages.any { it.uid in uids } }?.uidValidity
            ?: uids.firstNotNullOfOrNull { cache.bodyValidity(folder, it) }
            ?: page?.uidValidity
            ?: searchIndex.uidValidity(owner.owner, folder)
            ?: state.inboxUidValidity.takeIf { it > 0 && folder.equals(SpecialFolder.INBOX.imapName, ignoreCase = true) }

    /**
     * A mark as it was made before #840, for one the queue cannot hold: one `UID STORE` per part,
     * sent at once, and the phone and the lists told of each part only once it has landed, so a
     * failure, thrown, leaves the phone as it was. A mail a newer mark was made of since it was
     * made at [revision] is left out of the STORE ([PendingSeenQueue.storeDirect]): that one stands,
     * on the phone already, and is told again for a screen that waits on this one. A STORE refused
     * or cut off once out, or whose caller was cancelled, has its mail's flags read back
     * ([reconcile]) under the same [uidValidity]; a folder recreated is read again.
     */
    private suspend fun storeNow(signIn: SignIn, folder: String, uidValidity: Long?, uids: List<Long>, seen: Boolean, revision: Long) {
        val owner = withContext(Dispatchers.IO) { account.snapshot() }?.takeIf { it.signIn == signIn } ?: throw MailError.Abandoned()
        val newer = { uid: Long -> marks.newerThan(owner.owner, folder, uidValidity, uid, revision) }
        for (part in uids.chunked(MailRepository.SEEN_STORE_UIDS)) {
            var asked = false
            var sent = emptyList<Long>()
            try {
                host.withSession(owner) { session ->
                    asked = true
                    sent = queue.storeDirect(session, owner.owner, owner.clears, folder, uidValidity, part, seen, revision) { newer(it) != null }
                    markInIndex(signIn, folder, sent, seen, uidValidity)
                }
            } catch (e: Exception) {
                if (e is MailError.FolderChanged) host.changed(MailChange.Changed(folder, signIn))
                else if (asked) reconcile(owner, folder, uidValidity, part)
                throw e
            }
            host.updateCached(folder, uidValidity, { signIn.isCurrent }) { s -> if (s.uid in sent) s.copy(flags = s.flags.copy(seen = seen)) else s }
            part.forEach { uid -> host.changed(MailChange.Seen(folder, uid, if (uid in sent) seen else newer(uid) ?: seen, signIn)) }
        }
    }

    /** [send], and a run once the network is back when it is left for a later try. Never throws. */
    private suspend fun sendInBackground() {
        try {
            if (send()) scheduler.request()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Best effort: what stays queued goes with the next hold of the connection.
        }
    }

    /**
     * Sends what is queued for whoever is signed in now, in a hold of its own; says whether some is
     * left for a later try: the network or the server out of reach, or the sign-in moved meanwhile.
     * A rejected password or certificate, or the demo, leaves it queued with no try asked for, as
     * Thunderbird keeps its commands through an authentication failure: the next sign-in sends it.
     */
    suspend fun send(): Boolean {
        val owner = withContext(Dispatchers.IO) { account.snapshot()?.takeIf { queue.of(it.owner).isNotEmpty() } } ?: return false
        return try {
            host.withSession(owner) { }
            false
        } catch (e: CancellationException) {
            throw e
        } catch (e: MailError) {
            e is MailError.Network || e is MailError.ServerBusy || e is MailError.Abandoned
        }
    }

    /**
     * Runs [request], a hold of the connection as [owner], to send the queue first in it with the
     * function it is handed ([sendOn]); what the server could not take is settled once the hold is
     * over ([settle]), whatever became of the request.
     */
    suspend fun <T> sendingFirst(owner: MailAccount.Snapshot, request: suspend (sendQueue: (MailSession) -> Unit) -> T): T {
        val drops = PendingSeenDrops()
        try {
            return request { session -> sendOn(session, owner, drops) }
        } finally {
            if (!drops.isEmpty) withContext(NonCancellable) { settle(owner, drops) }
        }
    }

    /**
     * Sends [owner]'s queue on [session], in a hold of the connection before its own command; what
     * the server could not take goes to [drops], for [settle] once the hold is over. Each part that
     * lands goes into the index in the same hold, as a download's batch is filed in the hold that
     * read it: a download that opens a folder recreated since comes wholly before or after, so a
     * part never reaches the new folder's mail by an old UID, nor does an answer read before it
     * undo it there.
     */
    fun sendOn(session: MailSession, owner: MailAccount.Snapshot, drops: PendingSeenDrops) =
        queue.sendOn(session, owner.owner, owner.clears, drops) { part ->
            val first = part.first()
            markInIndex(owner.signIn, first.folder, part.map { it.uid }, first.seen, first.uidValidity)
        }

    /**
     * What a send dropped, told once its hold is over: a list of a folder recreated reads it again,
     * and the mail of a STORE refused, maybe once some of it was marked, is read back. The one place
     * for every sender's, the background check's on its own connection included.
     */
    suspend fun settle(owner: MailAccount.Snapshot, drops: PendingSeenDrops) {
        drops.recreated.forEach { host.changed(MailChange.Changed(it, owner.signIn)) }
        drops.refused.forEach { part -> reconcile(owner, part.first().folder, part.first().uidValidity, part.map { it.uid }) }
    }

    /** Whose queue is shown: the signed-in account's. A read of the encrypted store, asked only when something is queued. */
    private fun shownOwner(): String? = account.ownAddress?.lowercase()

    /** [page] of [folder] with what is queued for its mail in place of the flag it was read with. Off the main thread. */
    fun overlay(folder: String, page: MailPage): MailPage =
        overlay(folder, page.uidValidity, page.messages).let { if (it === page.messages) page else page.copy(messages = it) }

    /** [summaries] of [folder] read under [uidValidity], as [overlay]: asked only when something of the folder is queued. */
    fun overlay(folder: String, uidValidity: () -> Long, summaries: List<MailSummary>): List<MailSummary> =
        queue.overlay(::shownOwner, folder, uidValidity, summaries)

    fun overlay(folder: String, uidValidity: Long, summaries: List<MailSummary>): List<MailSummary> = overlay(folder, { uidValidity }, summaries)

    /** [flags] read by UID, as [overlay]. */
    fun overlayFlags(folder: String, uidValidity: () -> Long, flags: Map<Long, MailFlags>): Map<Long, MailFlags> =
        queue.overlayFlags(::shownOwner, folder, uidValidity, flags)

    /** [write] to [signIn]'s index of [folder], at its version, while that is the one [uidValidity] names. */
    private fun inIndex(signIn: SignIn, folder: String, uidValidity: Long?, write: (MailIndexer.Owner, Long) -> Unit) {
        val owner = host.writerOfIndex(signIn) ?: return
        searchIndex.uidValidity(owner.address, folder)?.takeIf { uidValidity == null || it == uidValidity }?.let { write(owner, it) }
    }

    /**
     * Never throws: the index is a copy of the server's mail. One it could not write still shows the
     * change through [overlay], and takes it from the next send or download.
     */
    private fun markInIndex(signIn: SignIn, folder: String, uids: List<Long>, seen: Boolean, uidValidity: Long?) {
        try {
            inIndex(signIn, folder, uidValidity) { owner, validity ->
                val flags = searchIndex.summaries(owner.address, folder, validity, uids).mapValues { (_, s) -> s.flags.copy(seen = seen) }
                if (flags.isNotEmpty()) searchIndex.updateFlags(owner.address, folder, validity, flags) { host.stillIndexOwner(owner) }
            }
        } catch (e: Exception) {
            // See above.
        }
    }

    /**
     * [uids]' flags as the server holds them, after a STORE refused once it may have marked some:
     * read back as [owner]'s account under [uidValidity], into the index, cache and lists, any
     * change queued for one since kept as it was made; if that fails, out of the index, so pages ask
     * the server. Run to its end whatever becomes of the caller; a read-back past [SEEN_READ_BACK_MS] failed.
     */
    private suspend fun reconcile(owner: MailAccount.Snapshot, folder: String, uidValidity: Long?, uids: List<Long>) =
        withContext(Dispatchers.IO + NonCancellable) {
            val signIn = owner.signIn
            val flags = try {
                withTimeoutOrNull(SEEN_READ_BACK_MS) {
                    host.withSession(owner) { session ->
                        val current = session.uidValidity(folder)
                        if (uidValidity != null && current != uidValidity) throw MailError.FolderChanged()
                        overlayFlags(folder, { current }, session.refreshFlags(folder, uids)).also { read ->
                            inIndex(signIn, folder, current) { w, v -> searchIndex.updateFlags(w.address, folder, v, read) { host.stillIndexOwner(w) } }
                        }
                    }
                }
            } catch (_: MailError) { null }
            if (flags == null) {
                inIndex(signIn, folder, uidValidity) { w, v -> searchIndex.remove(w.address, folder, v, uids) { host.stillIndexOwner(w) } }
                return@withContext host.changed(MailChange.Changed(folder, signIn))
            }
            host.updateCached(folder, uidValidity, { signIn.isCurrent }) { s -> flags[s.uid]?.let { s.copy(flags = it) } ?: s }
            flags.forEach { (uid, now) -> host.changed(MailChange.Seen(folder, uid, now.seen, signIn)) }
        }

    private companion object {
        /** The longest a STORE's read-back waits for and holds the connection: twice a read's socket timeout ([MailProperties.imap]). */
        const val SEEN_READ_BACK_MS = 60_000L
    }
}
