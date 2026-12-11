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
 * recorded ([record]) before its own writes, and a read's write takes what is recorded by then,
 * under the repository's mark lock or, for the index, with a look again once it is written: the
 * mark's value is the last written either way. Nothing here is held through IO.
 *
 * Process-wide, and in memory only. A mark is kept only while a read that began before it is under
 * way: once every such read has ended no read can need it, so it goes ([end]). With no read under
 * way a mark is not kept at all. A sign-out forgets every one ([clear]).
 */
internal object MarkLedger {
    // Each flag of a mail apart (#860): a flag marked since a read began stands over the server's,
    // and the read's answer for the mail's other flag still lands.
    private data class Key(val owner: String, val folder: String, val uidValidity: Long, val uid: Long, val flag: MarkFlag)

    private class Mark(val epoch: Long, val on: Boolean)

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
     * A mark of [uids] made now, [flag] [on], kept for the reads under way. Before the mark's own
     * writes: a read's write that comes after takes it ([withMarked]), and one that came before is
     * written over by the mark's.
     */
    @Synchronized
    fun record(owner: String, folder: String, uidValidity: Long, uids: Collection<Long>, on: Boolean, flag: MarkFlag = MarkFlag.SEEN) {
        epoch++
        if (reads.isNotEmpty()) uids.forEach { marks[Key(owner, folder, uidValidity, it, flag)] = Mark(epoch, on) }
    }

    /** What each of [folder]'s mail marked since [since] was marked, by UID, each flag marked as it was. */
    @Synchronized
    fun markedSince(since: Long, owner: String, folder: String, uidValidity: Long): Map<Long, FlagMarks> =
        marks.entries.filter { (k, m) -> m.epoch > since && k.owner == owner && k.folder == folder && k.uidValidity == uidValidity }
            .groupBy({ it.key.uid }) { it }
            .mapValues { (_, entries) -> entries.fold(FlagMarks()) { marked, (k, m) -> marked.with(k.flag, m.on) } }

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
        return flags.mapValues { (uid, now) -> marked[uid]?.applyTo(now) ?: now }
    }

    @Synchronized
    private fun markedAnySince(since: Long, folder: String): Boolean = marks.any { (k, m) -> m.epoch > since && k.folder == folder }

    /** [summaries] read under [uidValidity] by a read begun at [since], each marked since as it was marked. */
    fun overlay(since: Long, owner: String, folder: String, uidValidity: Long, summaries: List<MailSummary>): List<MailSummary> {
        val marked = markedSince(since, owner, folder, uidValidity).ifEmpty { return summaries }
        return summaries.map { s -> marked[s.uid]?.applyTo(s) ?: s }
    }

    /**
     * [write], of what a read begun at [since] read of [folder] under [uidValidity], handed what was
     * marked since by UID to take over it. The write is the caller's IO -- the search index's, which
     * can wait long on the index's own lock -- so nothing of the ledger is held through it: a
     * sign-out's [clear] on the main thread, and a mark's [record], never wait for it.
     *
     * A mark recorded after the look, whose own write lands before [write]'s, would be undone. So
     * once [write] is done, the mail marked since the look are handed to [rewrite] with every mark of
     * theirs since [since], and again for any recorded during that, until a look finds none newer: the
     * last word on each mail is its newest marks'. A mark whose own write lands after [write]'s needs none of it.
     */
    fun <T> withMarked(
        since: Long, owner: String, folder: String, uidValidity: Long,
        rewrite: (newer: Map<Long, FlagMarks>) -> Unit, write: (marked: Map<Long, FlagMarks>) -> T,
    ): T {
        var (looked, marked) = look(since, owner, folder, uidValidity)
        val written = write(marked)
        while (true) {
            val (now, newer) = look(looked, owner, folder, uidValidity)
            if (newer.isEmpty()) return written
            // Each of these with every mark made since [since], not the newer ones alone: written
            // again over the server's answer, a flag marked before the look must not go (#860).
            rewrite(markedSince(since, owner, folder, uidValidity).filterKeys { it in newer })
            looked = now
        }
    }

    /** The epoch now, with what was marked since [since], read together. */
    @Synchronized
    private fun look(since: Long, owner: String, folder: String, uidValidity: Long): Pair<Long, Map<Long, FlagMarks>> =
        epoch to markedSince(since, owner, folder, uidValidity)

    /** How many reads are under way: a test's way of knowing one that ended, however, let go. */
    val readsUnderWay: Int
        @Synchronized get() = reads.size

    /** A sign-out, or another student signing in: no mark of the one who left stands over anything any more. Quick, for the main thread. */
    @Synchronized
    fun clear() = marks.clear()

    /** How many marks it keeps: a test's way of knowing it lets them go. */
    val size: Int
        @Synchronized get() = marks.size
}
