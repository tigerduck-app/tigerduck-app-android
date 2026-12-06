package org.ntust.app.tigerduck.mail

import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.mail.store.MailStateStore

/**
 * A read or unread change made on the phone that the server has not taken yet, as Thunderbird's
 * pending set-flag command (#840): [owner]'s mail [uid] of [folder] is to be [seen]. [uidValidity]
 * is the version of the folder its UID was read under, 0 where the screen that made it did not know.
 */
data class PendingSeen(val owner: String, val folder: String, val uidValidity: Long, val uid: Long, val seen: Boolean)

/** How a [PendingSeen] is stored: one string each in [MailStateStore.pendingSeen]. */
object PendingSeenCodec {
    private const val SEP = '\u001f'

    fun encode(change: PendingSeen): String =
        listOf(change.owner, change.folder, change.uidValidity, change.uid, if (change.seen) 1 else 0).joinToString(SEP.toString())

    /** Null for anything this build did not write. A folder's name may hold [SEP]; an address may not. */
    fun decode(entry: String): PendingSeen? {
        val parts = entry.split(SEP)
        if (parts.size < 5) return null
        val seen = when (parts.last()) {
            "1" -> true
            "0" -> false
            else -> return null
        }
        val uid = parts[parts.size - 2].toLongOrNull() ?: return null
        val validity = parts[parts.size - 3].toLongOrNull() ?: return null
        return PendingSeen(parts.first(), parts.subList(1, parts.size - 3).joinToString(SEP.toString()), validity, uid, seen)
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
 * pending commands for the seen flag. One per mail, the latest winning, so marking a mail read and
 * then unread again sends one STORE. They are [MailStateStore]'s, so a sign-out or another
 * student's sign-in empties them and the same student signing in again keeps them; every write
 * asks first that the state is still the one the caller read for ([MailStateStore.clears]).
 *
 * Every read is of the state's file and every write commits it: off the main thread.
 */
class PendingSeenQueue(private val state: MailStateStore) {
    /** [owner]'s queued changes. */
    fun of(owner: String): List<PendingSeen> = state.pendingSeen().mapNotNull(PendingSeenCodec::decode).filter { it.owner == owner }

    /**
     * Queues [uids] of [folder] as [seen] for [owner], whose state stood at [clears] when read,
     * each in place of what was queued for that mail. False, with nothing queued, once the state
     * is another student's.
     */
    fun add(owner: String, clears: Int, folder: String, uidValidity: Long, uids: Collection<Long>, seen: Boolean): Boolean {
        val marked = uids.toSet()
        val added = marked.map { PendingSeenCodec.encode(PendingSeen(owner, folder, uidValidity, it, seen)) }
        return state.updatePendingSeenIf(clears) { stored ->
            // What no build of this one could read goes too: it would never leave.
            stored.filterTo(HashSet()) { entry ->
                PendingSeenCodec.decode(entry)?.let { it.owner != owner || it.folder != folder || it.uid !in marked } == true
            } + added
        }
    }

    /** Takes [sent] off the queue, each only while it is still what is queued for its mail: one made since stays. */
    private fun remove(clears: Int, sent: Collection<PendingSeen>) {
        val gone = sent.mapTo(HashSet(), PendingSeenCodec::encode)
        state.updatePendingSeenIf(clears) { it - gone }
    }

    /** Drops [owner]'s changes to [folder] under [uidValidity], whose UIDs name other mail since it was recreated. */
    private fun dropFolder(owner: String, clears: Int, folder: String, uidValidity: Long) {
        state.updatePendingSeenIf(clears) { stored ->
            stored.filterNotTo(HashSet()) { entry ->
                PendingSeenCodec.decode(entry)?.let { it.owner == owner && it.folder == folder && it.uidValidity == uidValidity } == true
            }
        }
    }

    /**
     * Sends [owner]'s queued changes on [session], [owner]'s own, whose state stood at [clears]: as
     * Thunderbird runs its pending commands before a sync reads the server's flags, so nothing read
     * after them undoes them. One `UID STORE` per folder, version and flag, of at most
     * [MailRepository.SEEN_STORE_UIDS] mail; [sent] is told each once it has landed and left the queue.
     *
     * A change the server cannot take is dropped, as Thunderbird drops a command that failed for
     * good, and told to [drops]: under a UIDVALIDITY the folder no longer has, where nothing was
     * sent, or refused, maybe once some of its mail was marked. A mail gone since is skipped by the
     * server, and its change leaves with the rest. Any other failure -- the network, the server busy
     * -- is thrown, and every change not sent yet stays for the next try. Blocking.
     */
    fun sendOn(session: MailSession, owner: String, clears: Int, drops: PendingSeenDrops, sent: (List<PendingSeen>) -> Unit = {}) {
        for ((at, changes) in of(owner).groupBy { it.folder to it.uidValidity }) {
            val (folder, validity) = at
            try {
                for ((seen, marked) in changes.groupBy { it.seen }) {
                    for (part in marked.sortedBy { it.uid }.chunked(MailRepository.SEEN_STORE_UIDS)) {
                        storeOne(session, clears, part, seen, drops)?.let(sent)
                    }
                }
            } catch (e: MailError.FolderChanged) {
                dropFolder(owner, clears, folder, validity)
                drops.recreated += folder
            }
        }
    }

    /** One STORE of [part]; the part once it has landed, null once it was refused. Throws [MailError.FolderChanged] for the caller. */
    private fun storeOne(session: MailSession, clears: Int, part: List<PendingSeen>, seen: Boolean, drops: PendingSeenDrops): List<PendingSeen>? {
        val first = part.first()
        try {
            session.setSeen(first.folder, part.map { it.uid }, seen, first.uidValidity.takeIf { it != 0L })
        } catch (e: Exception) {
            val error = MailErrors.classify(e)
            if (error !is MailError.Protocol) throw error
            remove(clears, part)
            drops.refused += part
            return null
        }
        remove(clears, part)
        return part
    }

    /**
     * [summaries] of [folder] read under [uidValidity] (any where null), each with what is queued
     * for it in place of the flag it was read with: until a change has gone out, the server's
     * answer is older than the phone's. [owner] is asked only when something is queued at all.
     */
    fun overlay(owner: () -> String?, folder: String, uidValidity: Long?, summaries: List<MailSummary>): List<MailSummary> {
        val queued = queuedIn(owner, folder, uidValidity)
        if (queued.isEmpty() || summaries.none { (queued[it.uid] ?: it.flags.seen) != it.flags.seen }) return summaries
        return summaries.map { s -> queued[s.uid]?.takeIf { it != s.flags.seen }?.let { s.copy(flags = s.flags.copy(seen = it)) } ?: s }
    }

    /** [overlay] for flags read by UID. */
    fun overlayFlags(owner: () -> String?, folder: String, uidValidity: Long?, flags: Map<Long, MailFlags>): Map<Long, MailFlags> {
        val queued = queuedIn(owner, folder, uidValidity)
        if (queued.isEmpty()) return flags
        return flags.mapValues { (uid, now) -> queued[uid]?.let { now.copy(seen = it) } ?: now }
    }

    /** What is queued for [folder] by UID, of [owner]'s under [uidValidity], or under none known. */
    private fun queuedIn(owner: () -> String?, folder: String, uidValidity: Long?): Map<Long, Boolean> {
        val stored = state.pendingSeen()
        if (stored.isEmpty()) return emptyMap()
        val who = owner() ?: return emptyMap()
        return stored.mapNotNull(PendingSeenCodec::decode)
            .filter { it.owner == who && it.folder == folder && (uidValidity == null || it.uidValidity == 0L || it.uidValidity == uidValidity) }
            .associate { it.uid to it.seen }
    }
}
