package org.ntust.app.tigerduck.mail

/**
 * The newest read or unread mark made on the phone of each mail, queued or sent at once, at the
 * revision it took the moment the student made it, before any wait (#840); and how many marks of
 * each are still under way. A mark that runs late -- one sent at once that waited for the
 * connection -- asks here whether a newer one was made since. That one stands: it has gone out, or
 * will, and has shown on the phone already.
 *
 * One process's, the repository's ([MailSeenSync]). A mail is held only while a mark of it is under
 * way or a change of it queued: each mark that ends lets go of every other ([done]), so it holds no
 * more than that. A sign-out empties the queue, and with it all but the marks still under way,
 * which end as theirs are refused.
 */
internal class IssuedMarks {
    private data class Mail(val owner: String, val folder: String, val uid: Long)

    private class Mark(val revision: Long, val seen: Boolean)

    // Per mail, by folder version (0 where the mark knew none): the newest mark made.
    private val newest = HashMap<Mail, MutableMap<Long, Mark>>()
    private val underWay = HashMap<Mail, Int>()

    /** A mark of [uids] made now, at [revision], under way until [done]. */
    @Synchronized
    fun issue(owner: String, folder: String, uidValidity: Long?, uids: Collection<Long>, seen: Boolean, revision: Long) {
        val version = uidValidity ?: 0L
        for (uid in uids.toSet()) {
            val mail = Mail(owner, folder, uid)
            val byVersion = newest.getOrPut(mail) { HashMap() }
            if ((byVersion[version]?.revision ?: 0L) < revision) byVersion[version] = Mark(revision, seen)
            underWay[mail] = (underWay[mail] ?: 0) + 1
        }
    }

    /**
     * What the newest mark of [uid] made after [revision] made it, under [uidValidity] or where
     * either knew no version: null when none was. With [revision] 0, the newest mark there is.
     */
    @Synchronized
    fun newerThan(owner: String, folder: String, uidValidity: Long?, uid: Long, revision: Long): Boolean? =
        newest[Mail(owner, folder, uid)]?.entries
            ?.filter { (version, mark) -> mark.revision > revision && (uidValidity == null || version == 0L || version == uidValidity) }
            ?.maxByOrNull { it.value.revision }?.value?.seen

    /**
     * A mark of [uids] made with [issue] is through; then every mail with no mark under way and no
     * change in [queued] (address, folder, UID) is let go.
     */
    @Synchronized
    fun done(owner: String, folder: String, uids: Collection<Long>, queued: Set<Triple<String, String, Long>>) {
        for (uid in uids.toSet()) {
            val mail = Mail(owner, folder, uid)
            val left = (underWay[mail] ?: 1) - 1
            if (left > 0) underWay[mail] = left else underWay.remove(mail)
        }
        newest.keys.removeAll { it !in underWay && Triple(it.owner, it.folder, it.uid) !in queued }
    }

    /** How many mails it holds: a test's way of knowing it lets them go. */
    val size: Int
        @Synchronized get() = newest.size
}
