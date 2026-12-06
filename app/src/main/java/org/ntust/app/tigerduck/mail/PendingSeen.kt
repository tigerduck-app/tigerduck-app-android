package org.ntust.app.tigerduck.mail

import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.mail.store.MailStateStore
import org.ntust.app.tigerduck.mail.store.PendingSeenWrite
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * A read or unread change made on the phone that the server has not taken yet, as Thunderbird's
 * pending set-flag command (#840): [owner]'s mail [uid] of [folder] is to be [seen]. [uidValidity]
 * is the version of the folder its UID was read under, always known: a change with none is never
 * queued, as it could reach another mail under a reused UID.
 */
data class PendingSeen(val owner: String, val folder: String, val uidValidity: Long, val uid: Long, val seen: Boolean)

/** How a queued [PendingSeen] is stored: one string each in [MailStateStore.pendingSeen]. */
object PendingSeenCodec {
    private const val SEP = '\u001f'

    fun encode(entry: PendingSeenQueue.Queued): String = with(entry.change) {
        listOf(owner, folder, uidValidity, uid, if (seen) 1 else 0, entry.revision).joinToString(SEP.toString())
    }

    /**
     * Null for anything this build did not write, and for a change with no folder version, which an
     * earlier build of this one could queue. A folder's name may hold [SEP]; an address may not.
     */
    fun decode(entry: String): PendingSeenQueue.Queued? {
        val parts = entry.split(SEP)
        if (parts.size < 6) return null
        val revision = parts.last().toLongOrNull() ?: return null
        val seen = when (parts[parts.size - 2]) {
            "1" -> true
            "0" -> false
            else -> return null
        }
        val uid = parts[parts.size - 3].toLongOrNull() ?: return null
        val validity = parts[parts.size - 4].toLongOrNull()?.takeIf { it > 0 } ?: return null
        val folder = parts.subList(1, parts.size - 4).joinToString(SEP.toString())
        return PendingSeenQueue.Queued(PendingSeen(parts.first(), folder, validity, uid, seen), revision)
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
 * The read and unread changes made on the phone, kept until the server has them: Thunderbird's
 * pending commands for the seen flag. One per mail and folder version, the latest winning, so
 * marking a mail read and then unread again sends one STORE. They are [MailStateStore]'s, so a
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
        QUEUED,

        /** Nothing: the folder has a newer version than the one named, under which its UIDs name other mail. */
        STALE,

        /** Nothing: the state is another student's since the caller read it. */
        LEFT,

        /** Nothing: the queue could not be stored, and is as it was. */
        NOT_STORED,
    }

    private fun entries(owner: String): List<Queued> =
        state.pendingSeen().mapNotNull(PendingSeenCodec::decode).filter { it.change.owner == owner }

    /** [owner]'s queued changes. */
    fun of(owner: String): List<PendingSeen> = entries(owner).map { it.change }

    /** A revision for a mark made now: past every one handed out in this process and every one stored. */
    fun nextRevision(): Long {
        val stored = state.pendingSeen().mapNotNull(PendingSeenCodec::decode).maxOfOrNull { it.revision } ?: 0L
        return revisions.updateAndGet { maxOf(it, stored) + 1 }
    }

    /** Every mail with a change queued, by address, folder and UID. */
    fun mailsQueued(): Set<Triple<String, String, Long>> =
        state.pendingSeen().mapNotNull(PendingSeenCodec::decode).mapTo(HashSet()) { Triple(it.change.owner, it.change.folder, it.change.uid) }

    /**
     * Queues [uids] of [folder] under [uidValidity] as [seen] for [owner], whose state stood at
     * [clears] when read, made at [revision], each in place of what was queued for that mail under
     * that version. Not in place of a change made after it, queued or [outranked] -- made since and
     * sent at once, say -- which stands.
     *
     * A newer version than any queued for the folder drops what was queued under the older ones,
     * whose UIDs name other mail now. One older than the newest known -- of those queued, or
     * [newestKnown], the caller's -- is [Added.STALE], and replaces nothing.
     */
    fun add(
        owner: String, clears: Int, folder: String, uidValidity: Long, uids: Collection<Long>, seen: Boolean,
        newestKnown: Long? = null, revision: Long = nextRevision(), outranked: (Long) -> Boolean = { false },
    ): Added {
        require(uidValidity > 0) { "a change is queued under the folder version it was read in" }
        val marked = uids.toSet()
        var stale = false
        val write = state.updatePendingSeenIf(clears) { stored ->
            val decoded = stored.mapNotNull(PendingSeenCodec::decode)
            val ofFolder = decoded.filter { it.change.owner == owner && it.change.folder == folder }
            if (uidValidity < maxOf(ofFolder.maxOfOrNull { it.change.uidValidity } ?: 0L, newestKnown ?: 0L)) {
                stale = true
                return@updatePendingSeenIf stored
            }
            val newer = ofFolder.filter { (c, r) -> c.uidValidity == uidValidity && r > revision }.mapTo(HashSet()) { it.change.uid }
            val mine = marked.filterTo(HashSet()) { it !in newer && !outranked(it) }
            // What no build of this one could read goes too: it would never leave.
            decoded.filterNot { (c, _) -> c.owner == owner && c.folder == folder && (c.uidValidity < uidValidity || c.uid in mine) }
                .plus(mine.map { Queued(PendingSeen(owner, folder, uidValidity, it, seen), revision) })
                .mapTo(HashSet(), PendingSeenCodec::encode)
        }
        return when {
            write == PendingSeenWrite.CLEARED -> Added.LEFT
            write == PendingSeenWrite.NOT_STORED -> Added.NOT_STORED
            stale -> Added.STALE
            else -> Added.QUEUED
        }
    }

    /**
     * Takes [sent] off the queue, each only while it is still the one queued, at its revision: one
     * made since stays. Gone for this process even where the disk does not take it: it went out.
     */
    private fun remove(clears: Int, sent: Collection<Queued>) {
        val gone = sent.mapTo(HashSet(), PendingSeenCodec::encode)
        state.updatePendingSeenIf(clears, keepIfNotStored = true) { it - gone }
    }

    /** Drops [owner]'s changes to [folder] under [uidValidity], whose UIDs name other mail since it was recreated. */
    private fun dropFolder(owner: String, clears: Int, folder: String, uidValidity: Long) {
        state.updatePendingSeenIf(clears, keepIfNotStored = true) { stored ->
            stored.filterNotTo(HashSet()) { entry ->
                PendingSeenCodec.decode(entry)?.change?.let { it.owner == owner && it.folder == folder && it.uidValidity == uidValidity } == true
            }
        }
    }

    /**
     * Sends [owner]'s queued changes on [session], [owner]'s own, whose state stood at [clears]: as
     * Thunderbird runs its pending commands before a sync reads the server's flags, so nothing read
     * after them undoes them. One `UID STORE` per folder, version and flag, of at most
     * [MailRepository.SEEN_STORE_UIDS] mail; [sent] is told each once it has landed, and must not throw.
     *
     * A change the server cannot take is dropped, as Thunderbird drops a command that failed for
     * good, and told to [drops]: under a UIDVALIDITY the folder no longer has, where nothing was
     * sent, or refused, maybe once some of its mail was marked. A mail gone since is skipped by the
     * server, and its change leaves with the rest. Any other failure -- the network, the server busy
     * -- is thrown, and every change not sent yet stays for the next try. Blocking.
     */
    fun sendOn(session: MailSession, owner: String, clears: Int, drops: PendingSeenDrops, sent: (List<PendingSeen>) -> Unit = {}) =
        // Read and sent under the one lock every sender takes: a sender that read the queue before
        // a newer change was made must not send its older one after the newer one went out.
        FLUSH.withLock {
            for ((at, changes) in entries(owner).groupBy { it.change.folder to it.change.uidValidity }) {
                val (folder, validity) = at
                try {
                    for (marked in changes.groupBy { it.change.seen }.values) {
                        marked.sortedBy { it.change.uid }.chunked(MailRepository.SEEN_STORE_UIDS).forEach { storeOne(session, clears, it, drops, sent) }
                    }
                } catch (e: MailError.FolderChanged) {
                    dropFolder(owner, clears, folder, validity)
                    drops.recreated += folder
                }
            }
        }

    /**
     * A mark sent at once rather than queued -- the queue could not store it, or no folder version
     * was known -- made at [revision]: one `UID STORE` on [session], under the lock every send of
     * the queue takes, of those of [uids] no newer mark was made of since, queued still or
     * [outranked]: gone out already, say, in this very hold. Those stand, and this one would only
     * undo them. Then every change queued for [uids] before [revision] goes, under [uidValidity] or
     * under any where none was known: older than this one, it must neither show over it nor go out
     * after it. Gone for this process even where the disk does not take it, as [remove]'s. Says
     * which mail the STORE named.
     */
    fun storeDirect(
        session: MailSession, owner: String, clears: Int, folder: String, uidValidity: Long?, uids: List<Long>, seen: Boolean, revision: Long,
        outranked: (Long) -> Boolean = { false },
    ): List<Long> = FLUSH.withLock {
        fun sameMail(c: PendingSeen) = c.owner == owner && c.folder == folder && (uidValidity == null || c.uidValidity == uidValidity)
        val newerQueued = entries(owner).filter { (c, r) -> sameMail(c) && r > revision }.mapTo(HashSet()) { it.change.uid }
        val current = uids.filter { it !in newerQueued && !outranked(it) }
        if (current.isNotEmpty()) session.setSeen(folder, current, seen, uidValidity)
        val marked = uids.toSet()
        state.updatePendingSeenIf(clears, keepIfNotStored = true) { stored ->
            stored.filterNotTo(HashSet()) { entry ->
                PendingSeenCodec.decode(entry)?.let { (c, r) -> sameMail(c) && c.uid in marked && r < revision } == true
            }
        }
        current
    }

    /**
     * One STORE of [part], [sent] told once it has landed and before it leaves the queue, so the
     * change is never in neither. Throws [MailError.FolderChanged] for the caller.
     */
    private fun storeOne(session: MailSession, clears: Int, part: List<Queued>, drops: PendingSeenDrops, sent: (List<PendingSeen>) -> Unit) {
        val first = part.first().change
        val changes = part.map { it.change }
        try {
            session.setSeen(first.folder, changes.map { it.uid }, first.seen, first.uidValidity)
        } catch (e: Exception) {
            val error = MailErrors.classify(e)
            if (error !is MailError.Protocol) throw error
            remove(clears, part)
            drops.refused += changes
            return
        }
        sent(changes)
        remove(clears, part)
    }

    /**
     * [summaries] of [folder] read under [uidValidity], each with what is queued for it in place of
     * the flag it was read with: until a change has gone out, the server's answer is older than the
     * phone's. [owner] is asked only when something is queued at all, and [uidValidity] only when
     * something is queued for the folder.
     */
    fun overlay(owner: () -> String?, folder: String, uidValidity: () -> Long, summaries: List<MailSummary>): List<MailSummary> {
        val queued = queuedIn(owner, folder, uidValidity)
        if (queued.isEmpty() || summaries.none { (queued[it.uid] ?: it.flags.seen) != it.flags.seen }) return summaries
        return summaries.map { s -> queued[s.uid]?.takeIf { it != s.flags.seen }?.let { s.copy(flags = s.flags.copy(seen = it)) } ?: s }
    }

    fun overlay(owner: () -> String?, folder: String, uidValidity: Long, summaries: List<MailSummary>): List<MailSummary> =
        overlay(owner, folder, { uidValidity }, summaries)

    /** [overlay] for flags read by UID. */
    fun overlayFlags(owner: () -> String?, folder: String, uidValidity: () -> Long, flags: Map<Long, MailFlags>): Map<Long, MailFlags> {
        val queued = queuedIn(owner, folder, uidValidity)
        if (queued.isEmpty()) return flags
        return flags.mapValues { (uid, now) -> queued[uid]?.let { now.copy(seen = it) } ?: now }
    }

    fun overlayFlags(owner: () -> String?, folder: String, uidValidity: Long, flags: Map<Long, MailFlags>): Map<Long, MailFlags> =
        overlayFlags(owner, folder, { uidValidity }, flags)

    /** What is queued for [folder] by UID, of [owner]'s under [uidValidity]. */
    private fun queuedIn(owner: () -> String?, folder: String, uidValidity: () -> Long): Map<Long, Boolean> {
        if (state.pendingSeen().isEmpty()) return emptyMap()
        val who = owner() ?: return emptyMap()
        val inFolder = of(who).filter { it.folder == folder }.ifEmpty { return emptyMap() }
        val version = uidValidity()
        return inFolder.filter { it.uidValidity == version }.associate { it.uid to it.seen }
    }

    private companion object {
        /**
         * The one lock every sender of the queue takes, whichever connection it sends on: the mail
         * screens', the background check's, the run once the network is back (#840). Blocking, as
         * the sends are: each runs on its connection's thread.
         */
        val FLUSH = ReentrantLock()

        /** The newest revision handed out in this process, which a new one goes past along with every stored one. */
        val revisions = AtomicLong()
    }
}
