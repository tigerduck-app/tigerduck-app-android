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
    state: MailStateStore,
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
     * the phone read it under, its row's cached page's or its body's. Not the index's, which a
     * download can have moved to a folder recreated since. With none known the index waits for the
     * send, which marks it in its hold ([sendOn]), and the STORE goes with no version to check.
     */
    suspend fun mark(signIn: SignIn, folder: String, uidValidity: Long?, uids: List<Long>, seen: Boolean) =
        withContext(Dispatchers.IO + NonCancellable) {
            // [signIn]'s own account, read with it off the caller's thread: never a later student's.
            val owner = account.snapshot()?.takeIf { it.signIn == signIn } ?: throw MailError.Abandoned()
            val validity = uidValidity ?: knownValidity(folder, uids)
            if (!queue.add(owner.owner, owner.clears, folder, validity ?: 0L, uids, seen)) throw MailError.Abandoned()
            host.updateCached(folder, validity, { signIn.isCurrent }) { s -> if (s.uid in uids) s.copy(flags = s.flags.copy(seen = seen)) else s }
            if (validity != null) markInIndex(signIn, folder, uids, seen, validity)
            uids.forEach { host.changed(MailChange.Seen(folder, it, seen, signIn)) }
            sending = scope.launch(Dispatchers.IO) { sendInBackground() }
        }

    private suspend fun knownValidity(folder: String, uids: List<Long>): Long? =
        host.cachedPage(folder)?.takeIf { page -> page.messages.any { it.uid in uids } }?.uidValidity
            ?: uids.firstNotNullOfOrNull { cache.bodyValidity(folder, it) }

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
            markInIndex(owner.signIn, first.folder, part.map { it.uid }, first.seen, first.uidValidity.takeIf { it != 0L })
        }

    /**
     * What [sendOn] dropped, told once its hold is over: a list of a folder recreated reads it
     * again, and the mail of a STORE refused, maybe once some of it was marked, is read back.
     */
    suspend fun settle(owner: MailAccount.Snapshot, drops: PendingSeenDrops) {
        drops.recreated.forEach { host.changed(MailChange.Changed(it, owner.signIn)) }
        drops.refused.forEach { part -> reconcile(owner, part.first().folder, part.first().uidValidity.takeIf { it != 0L }, part.map { it.uid }) }
    }

    /** Whose queue is shown: the signed-in account's. A read of the encrypted store, asked only when something is queued. */
    private fun shownOwner(): String? = account.ownAddress?.lowercase()

    /** [page] of [folder] with what is queued for its mail in place of the flag it was read with. Off the main thread. */
    fun overlay(folder: String, page: MailPage): MailPage =
        overlay(folder, page.uidValidity, page.messages).let { if (it === page.messages) page else page.copy(messages = it) }

    /** [summaries] of [folder] read under [uidValidity] (any when null), as [overlay]. */
    fun overlay(folder: String, uidValidity: Long?, summaries: List<MailSummary>): List<MailSummary> =
        queue.overlay(::shownOwner, folder, uidValidity, summaries)

    /** [flags] read by UID, as [overlay]. */
    fun overlayFlags(folder: String, uidValidity: Long?, flags: Map<Long, MailFlags>): Map<Long, MailFlags> =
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
                        if (uidValidity != null && session.uidValidity(folder) != uidValidity) throw MailError.FolderChanged()
                        overlayFlags(folder, uidValidity, session.refreshFlags(folder, uids)).also { read ->
                            inIndex(signIn, folder, uidValidity) { w, v -> searchIndex.updateFlags(w.address, folder, v, read) { host.stillIndexOwner(w) } }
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
