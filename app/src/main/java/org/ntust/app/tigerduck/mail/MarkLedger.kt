package org.ntust.app.tigerduck.mail

import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.model.MailSummary

/**
 * Read-your-writes for the server's flags (#840). The queue's overlay ([PendingSeenQueue.overlay])
 * keeps a mark over the server's answer until the mark has gone out; this keeps it over an answer
 * the server gave before the mark went out, which a read that began before the mark writes or acts
 * on after. A page, the search index's flag refresh, a read-back of a refused STORE and the
 * background check each say when they began ([reading]), before they ask the server anything, and
 * take every mark made since over what the server said ([overlay], [withMarked]). A mark is
 * recorded ([record]) before its own writes, and a read's write takes what is recorded in the same
 * hold, or under the repository's mark lock: the read's write comes after the mark's, or takes it.
 *
 * Process-wide, and in memory only. A mark is kept only while a read that began before it is under
 * way: once every such read has ended no read can need it, so it goes ([end]). With no read under
 * way a mark is not kept at all. A sign-out forgets every one ([clear]).
 */
internal object MarkLedger {
    private data class Key(val owner: String, val folder: String, val uidValidity: Long, val uid: Long)

    private class Mark(val epoch: Long, val seen: Boolean)

    /** A read under way, begun at [since]: what it takes over the server's answer is every mark made after. */
    class Read internal constructor(val since: Long)

    private var epoch = 0L
    private val marks = HashMap<Key, Mark>()
    private val reads = HashMap<Read, Long>()

    @Synchronized
    fun begin(): Read = Read(epoch).also { reads[it] = it.since }

    /** [read] has written or acted on what it read; every mark no read under way began before goes. */
    @Synchronized
    fun end(read: Read) {
        reads.remove(read)
        val oldest = reads.values.minOrNull() ?: return marks.clear()
        marks.values.removeAll { it.epoch <= oldest }
    }

    /** [block], a read of the server's flags begun now, with when it began, ended whatever becomes of it. */
    inline fun <T> reading(block: (since: Long) -> T): T {
        val read = begin()
        try {
            return block(read.since)
        } finally {
            end(read)
        }
    }

    /**
     * A mark of [uids] made now, [seen], kept for the reads under way. Before the mark's own writes:
     * a read's write that comes after takes it ([withMarked]), and one that came before is written
     * over by the mark's.
     */
    @Synchronized
    fun record(owner: String, folder: String, uidValidity: Long, uids: Collection<Long>, seen: Boolean) {
        epoch++
        if (reads.isNotEmpty()) uids.forEach { marks[Key(owner, folder, uidValidity, it)] = Mark(epoch, seen) }
    }

    /** What each of [folder]'s mail marked since [since] was marked, by UID. */
    @Synchronized
    fun markedSince(since: Long, owner: String, folder: String, uidValidity: Long): Map<Long, Boolean> =
        marks.entries.filter { (k, m) -> m.epoch > since && k.owner == owner && k.folder == folder && k.uidValidity == uidValidity }
            .associate { (k, m) -> k.uid to m.seen }

    /**
     * As [overlay], asking [owner] and [uidValidity] -- the account's address, a round trip -- only
     * when a mark of [folder] was made since [since] at all.
     */
    fun overlay(since: Long, owner: () -> String?, folder: String, uidValidity: () -> Long, summaries: List<MailSummary>): List<MailSummary> {
        if (!markedAnySince(since, folder)) return summaries
        val who = owner() ?: return summaries
        return overlay(since, who, folder, uidValidity(), summaries)
    }

    /** As [overlay], for flags read by UID. */
    fun overlayFlags(since: Long, owner: String, folder: String, uidValidity: Long, flags: Map<Long, MailFlags>): Map<Long, MailFlags> {
        val marked = markedSince(since, owner, folder, uidValidity).ifEmpty { return flags }
        return flags.mapValues { (uid, now) -> marked[uid]?.let { now.copy(seen = it) } ?: now }
    }

    @Synchronized
    private fun markedAnySince(since: Long, folder: String): Boolean = marks.any { (k, m) -> m.epoch > since && k.folder == folder }

    /** [summaries] read under [uidValidity] by a read begun at [since], each marked since as it was marked. */
    fun overlay(since: Long, owner: String, folder: String, uidValidity: Long, summaries: List<MailSummary>): List<MailSummary> {
        val marked = markedSince(since, owner, folder, uidValidity).ifEmpty { return summaries }
        return summaries.map { s -> marked[s.uid]?.takeIf { it != s.flags.seen }?.let { s.copy(flags = s.flags.copy(seen = it)) } ?: s }
    }

    /**
     * [write], of what a read begun at [since] read of [folder] under [uidValidity], handed what was
     * marked since by UID to take over it: in the hold [record] takes, so no mark is recorded between
     * the look and the write.
     */
    @Synchronized
    fun <T> withMarked(since: Long, owner: String, folder: String, uidValidity: Long, write: (marked: Map<Long, Boolean>) -> T): T =
        write(markedSince(since, owner, folder, uidValidity))

    /** A sign-out: no mark of the student who left stands over anything any more. */
    @Synchronized
    fun clear() = marks.clear()

    /** How many marks it keeps: a test's way of knowing it lets them go. */
    val size: Int
        @Synchronized get() = marks.size
}
