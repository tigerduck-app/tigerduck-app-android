package org.ntust.app.tigerduck.mail

import org.ntust.app.tigerduck.mail.notify.MailMuteSettings
import org.ntust.app.tigerduck.mail.store.MailStateStore
import org.ntust.app.tigerduck.mail.store.PendingSeenWrite

class InMemoryMailStateStore : MailStateStore {
    override var displayName: String? = null
    override var notificationsEnabled: Boolean = true
    /** Fires as [authFailed] is set, before it takes: a test acts while the account marks a refusal. */
    @Volatile var onAuthFailedSet: ((Boolean) -> Unit)? = null
    override var authFailed: Boolean = false
        set(value) {
            onAuthFailedSet?.invoke(value)
            field = value
        }
    override var demoMailbox: Boolean = false
    /** Fires on every [inboxUidValidity] read, after the value was read: lets a test act between the read and what follows it. */
    var onUidValidityRead: (() -> Unit)? = null
    override var inboxUidValidity: Long = 0
        get() = field.also { onUidValidityRead?.invoke() }
    override var inboxSeenUidNext: Long = 0
    override var lastForegroundCheckAt: Long = 0
    override var muteSettings: MailMuteSettings = MailMuteSettings()
    private val fetchedAt = mutableMapOf<String, Long>()
    private val owned = mutableMapOf<Pair<String, Long>, Set<Long>>()
    // The queue as this process has it, and as the file on disk does: one not stored is only the first.
    @Volatile private var pending: Set<String> = emptySet()
    @Volatile private var pendingOnDisk: Set<String> = emptySet()

    override fun fetchedAt(folder: String): Long = fetchedAt[folder] ?: 0L

    @Synchronized
    override fun setFetchedAtIf(folder: String, atMs: Long, stillCurrent: () -> Boolean): Boolean {
        if (!stillCurrent()) return false
        fetchedAt[folder] = atMs
        return true
    }

    /** Fires on every [ownedDeleted] read; with [beforeSetOwnedDeleted] it lets a test drive the
     *  exact interleaving of two overlapping owned-set read-modify-writes. */
    var onOwnedDeletedRead: (() -> Unit)? = null

    /** Fires just before a [setOwnedDeleted] write lands, with the set about to be stored. */
    var beforeSetOwnedDeleted: ((Set<Long>) -> Unit)? = null

    override fun ownedDeleted(folder: String, uidValidity: Long): Set<Long> {
        onOwnedDeletedRead?.invoke()
        return owned[folder to uidValidity].orEmpty()
    }

    override fun setOwnedDeleted(folder: String, uidValidity: Long, uids: Set<Long>) {
        beforeSetOwnedDeleted?.invoke(uids)
        owned.keys.removeAll { it.first == folder }
        owned[folder to uidValidity] = uids
    }

    // Volatile as the real store's: a write reads it off the main thread, without the lock.
    @Volatile override var clears: Int = 0
        private set

    @Synchronized
    override fun setOwnedDeletedIf(folder: String, uidValidity: Long, uids: Set<Long>, clearsSince: Int): Boolean {
        if (clears != clearsSince) return false
        setOwnedDeleted(folder, uidValidity, uids)
        return true
    }

    override fun pendingSeen(): Set<String> = pending

    /** Set, every write of the queue fails to reach the disk, which keeps what it had; memory takes it. */
    @Volatile var failPendingWrites = false

    @Synchronized
    override fun updatePendingSeenIf(clearsSince: Int, transform: (Set<String>) -> Set<String>): PendingSeenWrite {
        if (clears != clearsSince) return PendingSeenWrite.CLEARED
        val next = transform(pending).toSet()
        if (failPendingWrites && next != pending) {
            // In memory all the same, as Android's preferences keep a commit that failed.
            pending = next
            return PendingSeenWrite.NOT_STORED
        }
        pending = next
        pendingOnDisk = next
        return PendingSeenWrite.WRITTEN
    }

    /** A new process: the queue as it was last stored, nothing of what was only in memory. */
    fun restart() {
        pending = pendingOnDisk
    }

    @Synchronized
    override fun clear() {
        clears++
        reset()
    }

    /** What both clears empty; only [clear] counts, so a write never sees a same-student sign-in move [clears]. */
    private fun reset() {
        displayName = null; notificationsEnabled = true; authFailed = false; demoMailbox = false
        inboxUidValidity = 0; inboxSeenUidNext = 0; lastForegroundCheckAt = 0
        muteSettings = MailMuteSettings()
        fetchedAt.clear()
        owned.clear()
        pending = emptySet()
        pendingOnDisk = emptySet()
    }

    @Synchronized
    override fun clearSignIn() {
        val name = displayName
        val notify = notificationsEnabled
        val mute = muteSettings
        val kept = owned.toMap()
        val queued = pending
        val queuedOnDisk = pendingOnDisk
        reset()
        displayName = name
        notificationsEnabled = notify
        muteSettings = mute
        owned.putAll(kept)
        pending = queued
        pendingOnDisk = queuedOnDisk
    }
}
