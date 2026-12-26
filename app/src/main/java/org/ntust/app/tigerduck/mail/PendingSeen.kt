package org.ntust.app.tigerduck.mail

import android.util.Log
import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.mail.store.MailStateStore
import org.ntust.app.tigerduck.mail.store.PendingSeenWrite
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

/**
 * A flag change made on the phone that the server has not taken yet, as Thunderbird's pending
 * set-flag command (#840): [owner]'s mail [uid] of [folder] is to have [flag] [on] -- read or
 * unread, and since #860 flagged or not. [uidValidity] is the version of the folder its UID was read
 * under, always known: a change with none is never queued, as it could reach another mail under a
 * reused UID.
 */
data class PendingSeen(
    val owner: String,
    val folder: String,
    val uidValidity: Long,
    val uid: Long,
    val on: Boolean,
    val flag: MarkFlag = MarkFlag.SEEN,
)

/**
 * How a queued [PendingSeen] is stored: one string each in [MailStateStore.pendingSeen]. A read
 * change is stored as it was before #860, its value `1` or `0`, so the queue an earlier build left
 * reads as it was; a flag change's value is `F1` or `F0`, which an earlier build cannot read and drops.
 */
object PendingSeenCodec {
    private const val SEP = '\u001f'
    private const val FLAGGED = "F"

    fun encode(entry: PendingSeenQueue.Queued): String = with(entry.change) {
        val value = (if (flag == MarkFlag.FLAGGED) FLAGGED else "") + (if (on) 1 else 0)
        listOf(owner, folder, uidValidity, uid, value, entry.revision).joinToString(SEP.toString())
    }

    /**
     * Null for anything this build did not write, and for a change with no folder version, which an
     * earlier build of this one could queue. A folder's name may hold [SEP]; an address may not.
     */
    fun decode(entry: String): PendingSeenQueue.Queued? {
        val parts = entry.split(SEP)
        if (parts.size < 6) return null
        val revision = parts.last().toLongOrNull() ?: return null
        val value = parts[parts.size - 2]
        val flag = if (value.startsWith(FLAGGED)) MarkFlag.FLAGGED else MarkFlag.SEEN
        val on = when (value.removePrefix(FLAGGED)) {
            "1" -> true
            "0" -> false
            else -> return null
        }
        val uid = parts[parts.size - 3].toLongOrNull() ?: return null
        val validity = parts[parts.size - 4].toLongOrNull()?.takeIf { it > 0 } ?: return null
        val folder = parts.subList(1, parts.size - 4).joinToString(SEP.toString())
        return PendingSeenQueue.Queued(PendingSeen(parts.first(), folder, validity, uid, on, flag), revision)
    }
}

/**
 * What a [PendingSeenQueue.sendOn] dropped because the server could not take it, for the
 * repository to act on once it has let go of the connection.
 */
class PendingSeenDrops {
    /** Folders found recreated, their changes dropped: a list of each has to read it again. */
    val recreated: MutableSet<String> = linkedSetOf()

    /** STOREs the server refused, maybe once it had marked some of their mail, whose flags are then anyone's guess. */
    val refused: MutableList<List<PendingSeen>> = mutableListOf()

    val isEmpty: Boolean get() = recreated.isEmpty() && refused.isEmpty()
}

/**
 * The flag changes made on the phone, kept until the server has them: Thunderbird's pending
 * set-flag commands, for read and unread and for `\Flagged` (#860). One per mail, flag and folder
 * version, the latest winning, so marking a mail read and then unread again sends one STORE, and
 * a flag never replaces a read change of the same mail. They are [MailStateStore]'s, so a
 * sign-out or another student's sign-in empties them and the same student signing in again keeps
 * them; every write asks first that the state is still the one the caller read for
 * ([MailStateStore.clears]).
 *
 * Every read is of the state's file and every write commits it: off the main thread.
 */
class PendingSeenQueue(private val state: MailStateStore) {
    /**
     * A change as it waits, with the [revision] it was queued at: each queuing takes one higher
     * than any before it, so a send takes off the queue only what it sent, never a change made
     * since that happens to say the same.
     */
    data class Queued(val change: PendingSeen, val revision: Long)

    /** What [add] did. */
    enum class Added {
        /** Queued: stored, or where the state's file refused it, kept in memory, the queue this process sends. */
        QUEUED,

        /** Nothing: the folder has a newer version than the one named, under which its UIDs name other mail. */
        STALE,

        /** Nothing: the state is another student's since the caller read it. */
        LEFT,

    }

    private fun entries(owner: String): List<Queued> =
        state.pendingSeen().mapNotNull(PendingSeenCodec::decode).filter { it.change.owner == owner }

    /** [owner]'s queued changes. */
    fun of(owner: String): List<PendingSeen> = entries(owner).map { it.change }

    /**
     * Queues [uids] of [folder] under [uidValidity] with [flag] [on] for [owner], whose state stood
     * at [clears] when read, each in place of what was queued of that flag for that mail under that
     * version.
     *
     * A newer version than any queued for the folder drops what was queued under the older ones,
     * whose UIDs name other mail now. One older than the newest known -- of those queued, or
     * [newestKnown], the caller's -- is [Added.STALE], and replaces nothing.
     *
     * Where the state's file refuses the write, the change is queued all the same, in memory: the
     * queue this process sends, which the next write of the file stores. Lost only should the
     * process end, the file refusing still, before it goes out.
     */
    fun add(
        owner: String, clears: Int, folder: String, uidValidity: Long, uids: Collection<Long>, on: Boolean,
        newestKnown: Long? = null, flag: MarkFlag = MarkFlag.SEEN,
    ): Added {
        require(uidValidity > 0) { "a change is queued under the folder version it was read in" }
        val marked = uids.toSet()
        var stale = false
        val write = state.updatePendingSeenIf(clears) { stored ->
            val decoded = stored.mapNotNull(PendingSeenCodec::decode)
            val newest = decoded.filter { it.change.owner == owner && it.change.folder == folder }.maxOfOrNull { it.change.uidValidity }
            if (uidValidity < maxOf(newest ?: 0L, newestKnown ?: 0L)) {
                stale = true
                return@updatePendingSeenIf stored
            }
            val revision = nextRevision(decoded)
            // What no build of this one could read goes too: it would never leave.
            decoded.filterNot { (c, _) -> c.owner == owner && c.folder == folder && (c.uidValidity < uidValidity || (c.uid in marked && c.flag == flag)) }
                .plus(marked.map { Queued(PendingSeen(owner, folder, uidValidity, it, on, flag), revision) })
                .mapTo(HashSet(), PendingSeenCodec::encode)
        }
        if (write == PendingSeenWrite.NOT_STORED) Log.w(TAG, "flag changes kept in memory: the state file refused them")
        return when {
            write == PendingSeenWrite.CLEARED -> Added.LEFT
            stale -> Added.STALE
            else -> Added.QUEUED
        }
    }

    /**
     * Takes [sent] off the queue, each only while it is still the one queued, at its revision: one
     * made since stays. Gone for this process even where the state's file refuses it: it went out.
     * [landed]: the server took them, and has them from here on.
     */
    private fun remove(clears: Int, sent: Collection<Queued>, landed: Boolean) {
        val gone = sent.associateBy(PendingSeenCodec::encode)
        state.updatePendingSeenIf(clears) { stored ->
            // Off the queue's overlay and into the ledger's in one step, for the reads under way: one
            // that read the server before the STORE still shows the mark once it is queued no more.
            if (landed) {
                stored.mapNotNull { gone[it]?.change }.groupBy { it.copy(uid = 0) }
                    .forEach { (c, marks) -> MarkLedger.record(c.owner, c.folder, c.uidValidity, marks.map { it.uid }, c.on, c.flag) }
            }
            stored - gone.keys
        }
    }

    /** Drops [owner]'s changes to [folder] under [uidValidity], whose UIDs name other mail since it was recreated. */
    private fun dropFolder(owner: String, clears: Int, folder: String, uidValidity: Long) {
        state.updatePendingSeenIf(clears) { stored ->
            stored.filterNotTo(HashSet()) { entry ->
                PendingSeenCodec.decode(entry)?.change?.let { it.owner == owner && it.folder == folder && it.uidValidity == uidValidity } == true
            }
        }
    }

    /**
     * Sends [owner]'s queued changes on [session], [owner]'s own, whose state stood at [clears]: as
     * Thunderbird runs its pending commands before a sync reads the server's flags, so nothing read
     * after them undoes them. One `UID STORE` per folder, version, flag and value, of at most
     * [MailRepository.SEEN_STORE_UIDS] mail. A change made while its STORE was out stays queued: one
     * leaves the queue only at the revision that was sent.
     *
     * A change the server cannot take is dropped, as Thunderbird drops a command that failed for
     * good, and told to [drops]: under a UIDVALIDITY the folder no longer has, where nothing was
     * sent, or refused, maybe once some of its mail was marked. A mail gone since is skipped by the
     * server, and its change leaves with the rest. A busy server is asked no further, and what is not
     * sent stays for the next try, with nothing thrown: the connection stands for the request behind.
     * Any other failure -- the network -- is thrown, and every change not sent yet stays too.
     *
     * Blocking. Unless it [waits], nothing is sent while another connection sends the queue: the
     * background check goes on, and what it reads shows the marks all the same ([overlay], [MarkLedger]).
     */
    fun sendOn(session: MailSession, owner: String, clears: Int, drops: PendingSeenDrops, waits: Boolean = true) {
        // Read and sent under the one lock every sender takes: a sender that read the queue before
        // a newer change was made must not send its older one after the newer one went out.
        if (waits) FLUSH.lock() else if (!FLUSH.tryLock()) return
        try {
            for ((at, changes) in entries(owner).groupBy { it.change.folder to it.change.uidValidity }) {
                val (folder, validity) = at
                try {
                    for (marked in changes.groupBy { it.change.flag to it.change.on }.values) {
                        marked.sortedBy { it.change.uid }.chunked(MailRepository.SEEN_STORE_UIDS).forEach { storeOne(session, clears, it, drops) }
                    }
                } catch (e: MailError.FolderChanged) {
                    dropFolder(owner, clears, folder, validity)
                    drops.recreated += folder
                }
            }
        } catch (e: MailError.ServerBusy) {
            // See above.
        } finally {
            FLUSH.unlock()
        }
    }

    /** One STORE of [part], off the queue once it has landed. Throws [MailError.FolderChanged] for the caller. */
    private fun storeOne(session: MailSession, clears: Int, part: List<Queued>, drops: PendingSeenDrops) {
        val first = part.first().change
        val changes = part.map { it.change }
        try {
            session.setFlag(first.flag, first.folder, changes.map { it.uid }, first.on, first.uidValidity)
        } catch (e: Exception) {
            val error = MailErrors.classify(e)
            if (error !is MailError.Protocol) throw error
            // The server's refusal only while it still answers: a connection that dropped as the
            // folder opened fails in words of its own, and its mark must not be lost for that.
            if (runCatching { session.noop() }.isFailure) throw MailError.Network(e)
            remove(clears, part, landed = false)
            drops.refused += changes
            return
        }
        remove(clears, part, landed = true)
    }

    /**
     * [summaries] of [folder] read under [uidValidity], each with what is queued for it in place of
     * the flags it was read with: until a change has gone out, the server's answer is older than the
     * phone's. [owner] is asked only when something is queued at all, and [uidValidity] only when
     * something is queued for the folder.
     */
    fun overlay(owner: () -> String?, folder: String, uidValidity: () -> Long, summaries: List<MailSummary>): List<MailSummary> {
        val queued = queuedIn(owner, folder, uidValidity)
        if (queued.isEmpty()) return summaries
        val shown = summaries.map { s -> queued[s.uid]?.applyTo(s) ?: s }
        return if (shown.indices.all { shown[it] === summaries[it] }) summaries else shown
    }

    fun overlay(owner: () -> String?, folder: String, uidValidity: Long, summaries: List<MailSummary>): List<MailSummary> =
        overlay(owner, folder, { uidValidity }, summaries)

    /** [overlay] for flags read by UID. */
    fun overlayFlags(owner: () -> String?, folder: String, uidValidity: () -> Long, flags: Map<Long, MailFlags>): Map<Long, MailFlags> {
        val queued = queuedIn(owner, folder, uidValidity)
        if (queued.isEmpty()) return flags
        return flags.mapValues { (uid, now) -> queued[uid]?.applyTo(now) ?: now }
    }

    fun overlayFlags(owner: () -> String?, folder: String, uidValidity: Long, flags: Map<Long, MailFlags>): Map<Long, MailFlags> =
        overlayFlags(owner, folder, { uidValidity }, flags)

    /** What is queued for [folder] by UID, of [owner]'s under [uidValidity]. */
    private fun queuedIn(owner: () -> String?, folder: String, uidValidity: () -> Long): Map<Long, FlagMarks> {
        if (state.pendingSeen().isEmpty()) return emptyMap()
        val who = owner() ?: return emptyMap()
        val inFolder = of(who).filter { it.folder == folder }.ifEmpty { return emptyMap() }
        val version = uidValidity()
        return inFolder.filter { it.uidValidity == version }.groupBy { it.uid }
            .mapValues { (_, changes) -> changes.fold(FlagMarks()) { marks, c -> marks.with(c.flag, c.on) } }
    }

    private companion object {
        /**
         * The one lock every sender of the queue takes, whichever connection it sends on: the mail
         * screens', the background check's, the run once the network is back (#840). Blocking, as
         * the sends are: each runs on its connection's thread.
         */
        val FLUSH = ReentrantLock()

        const val TAG = "PendingSeenQueue"

        /** The newest revision handed out in this process, which a new one goes past along with every stored one. */
        val revisions = AtomicLong()

        fun nextRevision(stored: List<Queued>): Long =
            revisions.updateAndGet { maxOf(it, stored.maxOfOrNull { e -> e.revision } ?: 0L) + 1 }
    }
}
