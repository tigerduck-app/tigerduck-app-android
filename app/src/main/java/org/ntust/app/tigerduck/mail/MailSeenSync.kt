package org.ntust.app.tigerduck.mail

import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
 * Read and unread for the real account (#840), and since #860 `\Flagged` ([MarkFlag]), as
 * Thunderbird for Android marks them: on the phone at once -- the queue ([PendingSeenQueue]), the
 * cache, the search index and the lists, with no network -- and on the server whenever a connection
 * is there. Every hold of the repository's connection sends the queue before its own command
 * ([sendOn]), as Thunderbird runs its pending commands before a sync reads the server's flags. A
 * mark also sends it at once, in the background, and asks for a run once the network is back
 * ([PendingSeenScheduler]) when that fails. Until a change has gone out, whatever is read from the
 * server shows it ([overlay]).
 *
 * Thunderbird for Android, as checked: `setFlag` / `setFlagSynchronous`, `queueSetFlag`,
 * `processPendingCommand` and `syncFolder` in legacy/core/.../controller/MessagingController.kt,
 * and `NegativeImapResponseException` (a permanent failure). Stricter here: the queue is keyed by
 * UIDVALIDITY, and a server read that began before a mark, or while it is still queued, cannot
 * undo it ([MarkLedger], [overlay]); Thunderbird's sync can. A read begun after the mark went
 * out shows the server's flag, which another mail client may since have changed.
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

    /**
     * Held by every write of a read change to the phone: a mark ([mark]) and a read-back of the
     * server's flags ([reconcile]). Short, and never over the network: a mark's writes land in the
     * order the marks were made, and a read-back writes only mail with no change queued, so a mark
     * made meanwhile stands.
     *
     * Lock order (#840): a hold of the connection ([SessionHolder]), then the flush lock
     * ([PendingSeenQueue.sendOn]), then the queue's own ([MailStateStore.updatePendingSeenIf]). This
     * one apart: then only the queue's own, the cache's and the index's. Nothing waits for a hold or
     * the flush lock while holding this one, and nothing holding either waits for this one: a
     * read-back writes only once its hold is over.
     */
    private val markLock = Mutex()

    /** Runs as a page read from the server is about to be settled and saved: a test acts between the two. Null in the app. */
    @VisibleForTesting
    @Volatile
    internal var onSettling: (() -> Unit)? = null

    /** The send the last mark started, which a test waits out. */
    @VisibleForTesting
    @Volatile
    internal var sending: Job? = null

    /** Whose queue a session's sends take from: the address it logs in for. */
    private val MailAccount.Snapshot.owner: String get() = credentials.address.lowercase()

    /**
     * Marks [uids] of [folder] for [signIn]'s student, [flag] [on], on the phone, at once: queued,
     * so a page read from the server from then on shows it, then into the cache, the index and the
     * lists, all under [markLock], then sent in the background. Throws [MailError.Abandoned], with
     * nothing changed, once [signIn] is no longer the one signed in: the folder and UIDs would name
     * mail of whoever came next. Run to its end whatever becomes of the caller, so its parts agree.
     *
     * [uidValidity] is the version the caller read the mail under; where it did not say, the one
     * the phone knows it by ([versionOf]). One older than the folder's newest known is the mail of
     * a folder recreated since: nothing changes, the folder's list is told to read it again, and
     * [MailError.FolderChanged] is thrown. With no version known at all, nothing can be queued, and
     * the mark goes to the server at once, as before #840 ([storeNow]).
     */
    suspend fun mark(signIn: SignIn, folder: String, uidValidity: Long?, uids: List<Long>, on: Boolean, flag: MarkFlag = MarkFlag.SEEN) {
        val queued = withContext(Dispatchers.IO + NonCancellable) {
            // [signIn]'s own account, read with it off the caller's thread: never a later student's.
            val owner = account.snapshot()?.takeIf { it.signIn == signIn } ?: throw MailError.Abandoned()
            markLock.withLock {
                val page = host.cachedPage(folder)
                val validity = uidValidity ?: versionOf(owner, folder, uids, page) ?: return@withContext false
                // Queued first: a page read from the server from here on shows it.
                when (queue.add(owner.owner, owner.clears, folder, validity, uids, on, page?.uidValidity, flag)) {
                    PendingSeenQueue.Added.QUEUED -> Unit
                    PendingSeenQueue.Added.STALE -> {
                        host.changed(MailChange.Changed(folder, signIn))
                        throw MailError.FolderChanged()
                    }
                    PendingSeenQueue.Added.LEFT -> throw MailError.Abandoned()
                }
                // Kept for a read begun before it ([MarkLedger]), before its own writes.
                MarkLedger.record(owner.owner, folder, validity, uids, on, flag)
                markInIndex(signIn, folder, uids, flag, on, validity)
                host.updateCached(folder, validity, { signIn.isCurrent }) { s -> if (s.uid in uids) flag.set(s, on) else s }
                uids.forEach { host.changed(flag.change(folder, it, on, signIn)) }
            }
            // The run once the network is back, asked for before any send: a process gone while one
            // waits leaves the queue with a run to send it.
            requestRun()
            sending = scope.launch(Dispatchers.IO) { sendInBackground() }
            true
        }
        if (!queued) storeNow(signIn, folder, uids, on, flag)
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
     * A mark of a folder the phone knows no version of, as every mark was made before #840: one
     * `UID STORE` per part, sent at once with no version to check, and the phone and the lists told
     * of each part only once it has landed, so a failure, thrown, leaves the phone as it was. A
     * STORE refused or cut off once out, or whose caller was cancelled, has its mail's flags read
     * back ([reconcile]); a folder recreated is read again.
     */
    private suspend fun storeNow(signIn: SignIn, folder: String, uids: List<Long>, on: Boolean, flag: MarkFlag) {
        val owner = withContext(Dispatchers.IO) { account.snapshot() }?.takeIf { it.signIn == signIn } ?: throw MailError.Abandoned()
        for (part in uids.chunked(MailRepository.SEEN_STORE_UIDS)) {
            var asked = false
            try {
                host.withSession(owner) { session ->
                    asked = true
                    session.setFlag(flag, folder, part, on, uidValidity = null)
                    // Kept for a read begun before it ([MarkLedger]), under the version the STORE
                    // went to, which the session holds open now.
                    val version = session.uidValidity(folder)
                    MarkLedger.record(owner.owner, folder, version, part, on, flag)
                    markInIndex(signIn, folder, part, flag, on, version)
                }
            } catch (e: Exception) {
                if (e is MailError.FolderChanged) host.changed(MailChange.Changed(folder, signIn))
                else if (asked) reconcile(owner, folder, null, part, flag)
                throw e
            }
            host.updateCached(folder, null, { signIn.isCurrent }) { s -> if (s.uid in part) flag.set(s, on) else s }
            part.forEach { host.changed(flag.change(folder, it, on, signIn)) }
        }
    }

    /** [send], and a run once the network is back when it is left for a later try. Never throws. */
    private suspend fun sendInBackground() {
        try {
            if (send()) requestRun()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Best effort: what stays queued goes with the next hold of the connection.
        }
    }

    /** [PendingSeenScheduler.request], which never fails a mark: the next mark or send asks again. */
    private fun requestRun() {
        try {
            scheduler.request()
        } catch (e: Exception) {
            // See above.
        }
    }

    /**
     * Sends what is queued for whoever is signed in now, in a hold of its own; says whether some is
     * left for a later try: the network or the server out of reach, the sign-in moved meanwhile, or
     * a mark made as it went. A rejected password or certificate, or the demo, leaves it queued with
     * no try asked for, as Thunderbird keeps its commands through an authentication failure: the
     * next sign-in sends it. So does a login whose answer was lost, this send's own or another
     * connection's ([MailError.LoginUnanswered]): a later try would be one more login the school may
     * count as failed, so the marks go with the next request that connects.
     */
    suspend fun send(): Boolean {
        val owner = withContext(Dispatchers.IO) { account.snapshot()?.takeIf { queue.of(it.owner).isNotEmpty() } } ?: return false
        return try {
            withContext(WaitingMarks.ONLY) { host.withSession(owner) { } }
            withContext(Dispatchers.IO) { queue.of(owner.owner).isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: MailError) {
            e is MailError.Network || e is MailError.ServerBusy || e is MailError.Abandoned
        }
    }

    /** Runs [request], a hold of the connection as [owner], with the queue sent first in it: see [sendingMarksFirst]. */
    suspend fun <T> sendingFirst(owner: MailAccount.Snapshot, request: suspend (sendQueue: (MailSession) -> Unit) -> T): T =
        sendingMarksFirst({ session, drops -> sendOn(session, owner, drops) }, { settle(owner, it) }, request)

    /**
     * Sends [owner]'s queue on [session], in a hold of the connection before its own command; what
     * the server could not take goes to [drops], for [settle] once the hold is over. The phone has
     * each change already, from its mark.
     */
    fun sendOn(session: MailSession, owner: MailAccount.Snapshot, drops: PendingSeenDrops) =
        queue.sendOn(session, owner.owner, owner.clears, drops)

    /**
     * What a send dropped, told once its hold is over: a list of a folder recreated reads it again,
     * and the mail of a STORE refused, maybe once some of it was marked, is read back, then told as
     * refused ([MailChange.Refused]) but for mail marked again since. The one place for every
     * sender's, the background check's on its own connection included.
     */
    suspend fun settle(owner: MailAccount.Snapshot, drops: PendingSeenDrops) {
        drops.recreated.forEach { host.changed(MailChange.Changed(it, owner.signIn)) }
        drops.refused.groupBy { it.first().folder }.forEach { (folder, parts) ->
            val refused = parts.flatMapTo(HashSet()) { part -> part.first().let { reconcile(owner, folder, it.uidValidity, part.map { c -> c.uid }, it.flag) } }
            if (refused.isNotEmpty()) host.changed(MailChange.Refused(folder, refused, owner.signIn))
        }
    }

    /**
     * [page] of [folder], fetched by a read begun at [since] ([MarkLedger.reading]), as the phone has
     * its mail: what is queued, and what was marked since the read began, over what the server said.
     * Taken, and [save]d, under [markLock], so no mark lands between; then a mark that goes out
     * after does not leave the cache with the server's older answer.
     */
    suspend fun settledPage(folder: String, since: Long, page: MailPage, save: suspend (MailPage) -> Unit): MailPage =
        withContext(Dispatchers.IO + NonCancellable) {
            onSettling?.invoke()
            markLock.withLock {
                val queued = overlay(folder, page)
                val owner = shownOwner()
                val settled = if (owner == null) queued else queued.copy(messages = MarkLedger.overlay(since, owner, folder, page.uidValidity, queued.messages))
                save(settled)
                settled
            }
        }

    private val flagStorage = FolderFlagStorage { signIn, folder ->
        val owner = withContext(Dispatchers.IO) { account.snapshot() }?.takeIf { it.signIn == signIn } ?: throw MailError.Abandoned()
        host.withSession(owner) { it.storesFlagged(folder) }
    }

    /** [SchoolMailRepository.storesFlagged] for [signIn]'s student: asked once per folder and sign-in ([FolderFlagStorage]). */
    suspend fun storesFlagged(signIn: SignIn, folder: String): Boolean = flagStorage.of(signIn, folder)

    /** Whose queue is shown: the signed-in account's. A read of the encrypted store, asked only when something is queued. */
    private fun shownOwner(): String? = account.ownAddress?.lowercase()

    /** [page] of [folder] with what is queued for its mail in place of the flag it was read with. Off the main thread. */
    fun overlay(folder: String, page: MailPage): MailPage =
        overlay(folder, page.uidValidity, page.messages).let { if (it === page.messages) page else page.copy(messages = it) }

    /** [summaries] of [folder] read under [uidValidity], as [overlay]. */
    fun overlay(folder: String, uidValidity: Long, summaries: List<MailSummary>): List<MailSummary> =
        queue.overlay(::shownOwner, folder, uidValidity, summaries)

    /**
     * [summaries] of [folder] that a read begun at [since] ([MarkLedger.reading]) got from the
     * server under [uidValidity], as the phone has them, for the screen it goes back to: what is
     * queued, and what was marked since the read began, over what the server said. [uidValidity],
     * a round trip where the session does not hold the folder open, is asked only when something
     * of the folder is queued or marked.
     */
    fun asOnThePhone(folder: String, since: Long, uidValidity: () -> Long, summaries: List<MailSummary>): List<MailSummary> {
        val version = lazy(LazyThreadSafetyMode.NONE, uidValidity)
        return MarkLedger.overlay(since, ::shownOwner, folder, { version.value }, queue.overlay(::shownOwner, folder, { version.value }, summaries))
    }

    /**
     * [MailRepository.refreshFlags]: [uids]' flags as the server holds them, read now in a hold of
     * the signed-in account's, and as the phone has them -- what is queued, and what was marked
     * since the read began, over them -- into the cache under [markLock]. With nobody signed in, as
     * any request, [MailError.Protocol].
     */
    suspend fun refreshFlags(folder: String, uids: List<Long>): Map<Long, MailFlags> = MarkLedger.reading { since ->
        val owner = withContext(Dispatchers.IO) { account.snapshot() } ?: throw MailError.Protocol("not signed in")
        val (version, read) = host.withSession(owner) { s -> s.refreshFlags(folder, uids).let { s.uidValidity(folder) to it } }
        withContext(Dispatchers.IO + NonCancellable) {
            markLock.withLock {
                val flags = MarkLedger.overlayFlags(since, owner.owner, folder, version, queue.overlayFlags({ owner.owner }, folder, version, read))
                host.updateCached(folder, version, { owner.signIn.isCurrent }) { s -> flags[s.uid]?.let { s.copy(flags = it) } ?: s }
                flags
            }
        }
    }

    /**
     * [write] to [signIn]'s index of [folder], at its version, while that is the one [uidValidity] names. Never throws:
     * the index is a copy of the server's mail. One it could not write still shows the change through [overlay], and takes
     * it from the next send or download; a read-back's ([readBack]) follows any request, whose callers expect only a [MailError].
     */
    private fun inIndex(signIn: SignIn, folder: String, uidValidity: Long?, write: (MailIndexer.Owner, Long) -> Unit) {
        try {
            val owner = host.writerOfIndex(signIn) ?: return
            searchIndex.uidValidity(owner.address, folder)?.takeIf { uidValidity == null || it == uidValidity }?.let { write(owner, it) }
        } catch (e: Exception) {
            // See above.
        }
    }

    /** [flag] [on] for [uids] of [folder] in the index, as [inIndex]: never throws. */
    private fun markInIndex(signIn: SignIn, folder: String, uids: List<Long>, flag: MarkFlag, on: Boolean, uidValidity: Long?) =
        inIndex(signIn, folder, uidValidity) { owner, validity ->
            val flags = searchIndex.summaries(owner.address, folder, validity, uids).mapValues { (_, s) -> flag.set(s.flags, on) }
            if (flags.isNotEmpty()) searchIndex.updateFlags(owner.address, folder, validity, flags) { host.stillIndexOwner(owner) }
        }

    /**
     * [uids]' flags as the server holds them, after a STORE refused once it may have marked some:
     * read back as [owner]'s account in a hold of its own, under [uidValidity] where known; then,
     * under [markLock], into the index, cache and lists for every one of them with no change queued
     * by then and none marked since the read began ([MarkLedger]), and into the ledger, so a read
     * begun before the refused mark takes the server's flag, not the mark. One marked since stands
     * as it was marked, gone out already or not. If the read-back fails, they leave the
     * index, but for those, so pages ask the server, and the folder is read again. Run to its end
     * whatever becomes of the caller; a read-back past [SEEN_READ_BACK_MS] failed. Gives those of [uids] not marked since.
     */
    private suspend fun reconcile(owner: MailAccount.Snapshot, folder: String, uidValidity: Long?, uids: List<Long>, flag: MarkFlag) =
        withContext(Dispatchers.IO + NonCancellable) { MarkLedger.reading { since -> readBack(owner, folder, uidValidity, uids, flag, since) } }

    /**
     * [reconcile]'s read-back of [flag], begun at [since]: what was marked of it since stands over
     * it, as what is queued of it does, and any other flag queued or marked stands over the server's.
     */
    private suspend fun readBack(owner: MailAccount.Snapshot, folder: String, uidValidity: Long?, uids: List<Long>, flag: MarkFlag, since: Long): List<Long> {
        val signIn = owner.signIn
        val read = try {
            withTimeoutOrNull(SEEN_READ_BACK_MS) {
                host.withSession(owner) { session ->
                    val current = session.uidValidity(folder)
                    if (uidValidity != null && current != uidValidity) throw MailError.FolderChanged()
                    current to session.refreshFlags(folder, uids)
                }
            }
        } catch (_: MailError) { null }
        return markLock.withLock {
            val version = read?.first ?: uidValidity
            val queued = queue.of(owner.owner).filter { it.folder == folder }
            val ledger = version?.let { MarkLedger.markedSince(since, owner.owner, folder, it) }.orEmpty()
            val marked = queued.filter { it.flag == flag }.mapTo(HashSet()) { it.uid } + ledger.filterValues { it.has(flag) }.keys
            if (read == null) {
                inIndex(signIn, folder, uidValidity) { w, v -> searchIndex.remove(w.address, folder, v, uids - marked) { host.stillIndexOwner(w) } }
                host.changed(MailChange.Changed(folder, signIn))
                return@withLock uids - marked
            }
            val (current, flags) = read
            // A mail's other flag queued or marked stands over the server's too: it has not gone out, or went out since.
            val others = queued.filter { it.uidValidity == current }.groupBy { it.uid }.mapValues { (_, cs) -> cs.fold(FlagMarks()) { m, c -> m.with(c.flag, c.on) } }
            val settled = flags.filterKeys { it !in marked }.mapValues { (uid, now) -> (others[uid]?.applyTo(now) ?: now).let { ledger[uid]?.applyTo(it) ?: it } }
            // Kept for a read begun before the refused mark too, in its place: the mark is the newest
            // made of each of these (none since this began), and must not come back over the server's.
            settled.entries.groupBy({ flag.of(it.value) }, { it.key }).forEach { (on, part) -> MarkLedger.record(owner.owner, folder, current, part, on, flag) }
            inIndex(signIn, folder, current) { w, v -> searchIndex.updateFlags(w.address, folder, v, settled) { host.stillIndexOwner(w) } }
            host.updateCached(folder, current, { signIn.isCurrent }) { s -> settled[s.uid]?.let { s.copy(flags = it) } ?: s }
            settled.forEach { (uid, now) -> host.changed(flag.change(folder, uid, flag.of(now), signIn)) }
            uids - marked
        }
    }

    private companion object {
        /** The longest a STORE's read-back waits for and holds the connection: twice a read's socket timeout ([MailProperties.imap]). */
        const val SEEN_READ_BACK_MS = 60_000L
    }
}
