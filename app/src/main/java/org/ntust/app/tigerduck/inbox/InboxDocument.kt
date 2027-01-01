package org.ntust.app.tigerduck.inbox

/**
 * Everything the notifications page keeps on this phone: its items, newest first, and what each
 * source has told before, as the iPhone's `InboxDocument`.
 */
data class InboxDocument(
    val items: List<InboxItem> = emptyList(),
    val reads: Map<InboxSource, Read> = emptyMap(),
    /** Whether a forum is a course's announcements, by its id. */
    val isNewsForum: Map<Int, Boolean> = emptyMap(),
    /** The courses items are of, by Moodle id. */
    val courses: Map<Int, InboxCourse> = emptyMap(),
    val gradesAskedAtMs: Long? = null,
    /** When the backend was last asked whether it takes a report ([InboxReports]). */
    val reportAskedAtMs: Long? = null,
    /** News no notification told yet, by item key: the system may end the app before it does. */
    val untold: Set<String> = emptySet(),
) {
    /** When a source was last read, and the keys of all it told. */
    data class Read(val atMs: Long, val seen: Set<String>)

    fun lastRead(source: InboxSource): Long? = reads[source]?.atMs

    fun hasSeen(key: String, source: InboxSource): Boolean = reads[source]?.seen?.contains(key) == true

    /** Forgets the keys [source] told that [matches], so what comes under them again is listed again. */
    fun forgetting(source: InboxSource, matches: (String) -> Boolean): InboxDocument {
        val last = reads[source] ?: return this
        return copy(reads = reads + (source to last.copy(seen = last.seen.filterNotTo(mutableSetOf(), matches))))
    }

    /**
     * Lists what [source] found and had not told before. What its first read finds is no news to
     * the student, so it comes read. [item] gives null for what is not to be listed, which counts
     * as told all the same; its `lastRead` is null on the first read, which [firstIsNews] makes news
     * all the same. The unread ones it added are to be told ([untold]).
     */
    fun <T> taking(
        found: List<T>, source: InboxSource, nowMs: Long, key: (T) -> String, firstIsNews: Boolean = false,
        item: (found: T, lastRead: Long?) -> InboxItem?,
    ): InboxDocument {
        val last = reads[source]
        val new = found.filter { last == null || key(it) !in last.seen }
        val told = copy(reads = reads + (source to Read(nowMs, last?.seen.orEmpty() + new.map(key))))
        return told.adding(new.mapNotNull { item(it, last?.atMs)?.let { item -> if (last == null && !firstIsNews) item.copy(isRead = true) else item } })
    }

    /**
     * An item that comes again with a later date, such as an assignment graded once more, moves up
     * and is unread again.
     */
    private fun adding(new: List<InboxItem>): InboxDocument {
        val byKey = items.associateByTo(LinkedHashMap()) { it.key }
        val added = new.filter { item -> (byKey[item.key]?.let { it.atMs < item.atMs } ?: true).also { if (it) byKey[item.key] = item } }
        val kept = byKey.values.sortedAndTrimmed()
        val listed = kept.mapTo(HashSet()) { it.key }
        return copy(items = kept, untold = untold + added.filter { !it.isRead && it.key in listed }.map { it.key })
    }

    /** [shown] in place of every item, keeping what was read: the demo's. */
    fun showing(shown: List<InboxItem>): InboxDocument {
        val read = items.filter { it.isRead }.mapTo(HashSet()) { it.key }
        return copy(items = shown.map { if (it.key in read) it.copy(isRead = true) else it }.sortedAndTrimmed())
    }

    fun without(matches: (InboxItem) -> Boolean): InboxDocument = copy(items = items.filterNot(matches))

    fun marking(isRead: Boolean, matches: (InboxItem) -> Boolean): InboxDocument =
        copy(items = items.map { if (it.isRead != isRead && matches(it)) it.copy(isRead = isRead) else it })

    private fun Collection<InboxItem>.sortedAndTrimmed(): List<InboxItem> =
        sortedWith(compareByDescending<InboxItem> { it.atMs }.thenBy { it.title }).take(LIMIT)

    companion object {
        const val LIMIT = 200
    }
}
