package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.index.MailIndexer
import org.ntust.app.tigerduck.mail.index.MailSearchIndex
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.shared.account.SignIn

/**
 * Read and unread for the real account, [MailRepository.setSeen]'s: the STORE, and the phone's
 * copy of the mail and the lists told once it lands.
 */
internal class MailSeenSync(
    private val account: MailAccount,
    private val searchIndex: MailSearchIndex,
    private val host: Host,
) {
    /** What this needs of the repository: its connection, its copy of the mail and its lists. */
    interface Host {
        suspend fun <T> withSession(stillWanted: () -> Boolean, owner: MailAccount.Snapshot, block: (MailSession) -> T): T

        /** Only a cached page of the version [uidValidity] names, when given; [stillWanted] as the write's own. */
        suspend fun updateCached(folder: String, uidValidity: Long?, stillWanted: () -> Boolean, transform: (MailSummary) -> MailSummary)

        suspend fun changed(change: MailChange)

        /** The index's owner while it is [signIn]'s; see [MailRepository]'s. */
        fun writerOfIndex(signIn: SignIn): MailIndexer.Owner?

        fun stillIndexOwner(owner: MailIndexer.Owner): Boolean
    }

    /** [write] to [signIn]'s index of [folder], at its version, while that is the one [uidValidity] names. */
    private fun inIndex(signIn: SignIn, folder: String, uidValidity: Long?, write: (MailIndexer.Owner, Long) -> Unit) {
        val owner = host.writerOfIndex(signIn) ?: return
        searchIndex.uidValidity(owner.address, folder)?.takeIf { uidValidity == null || it == uidValidity }?.let { write(owner, it) }
    }

    private fun markInIndex(signIn: SignIn, folder: String, uids: List<Long>, seen: Boolean, uidValidity: Long?) =
        inIndex(signIn, folder, uidValidity) { owner, validity ->
            val flags = searchIndex.summaries(owner.address, folder, validity, uids).mapValues { (_, s) -> s.flags.copy(seen = seen) }
            if (flags.isNotEmpty()) searchIndex.updateFlags(owner.address, folder, validity, flags) { host.stillIndexOwner(owner) }
        }

    /** One `UID STORE` of [MailRepository.setSeen]'s, told to the lists as it lands, before the next part goes. */
    suspend fun store(signIn: SignIn, folder: String, uidValidity: Long?, uids: List<Long>, seen: Boolean) {
        // [signIn]'s own credentials, read with it off the caller's thread: never a later student's.
        val owner = withContext(Dispatchers.IO) { account.snapshot() }?.takeIf { it.signIn == signIn } ?: throw MailError.Abandoned()
        var asked = false
        try {
            host.withSession({ signIn.isCurrent }, owner) { session ->
                asked = true
                session.setSeen(folder, uids, seen, uidValidity)
                markInIndex(signIn, folder, uids, seen, uidValidity)
            }
        } catch (e: Exception) {
            // A folder recreated is read again; a STORE refused or cut off once out, or its caller cancelled, its mail's flags.
            if (e is MailError.FolderChanged) host.changed(MailChange.Changed(folder, signIn))
            else if (asked) reconcile(signIn, owner, folder, uidValidity, uids)
            throw e
        }
        host.updateCached(folder, uidValidity, { signIn.isCurrent }) { s -> if (s.uid in uids) s.copy(flags = s.flags.copy(seen = seen)) else s }
        uids.forEach { host.changed(MailChange.Seen(folder, it, seen, signIn)) }
    }

    /**
     * [uids]' flags as the server holds them, after a STORE that may have marked only some: read back as [signIn]'s
     * account under [uidValidity], into the index, cache and lists; if that fails, out of the index, so pages ask the server.
     * Run to its end whatever becomes of the caller, whose list the student may have left; a read-back past [SEEN_READ_BACK_MS] failed.
     */
    private suspend fun reconcile(signIn: SignIn, owner: MailAccount.Snapshot, folder: String, uidValidity: Long?, uids: List<Long>) =
        withContext(Dispatchers.IO + NonCancellable) {
            val flags = try {
                withTimeoutOrNull(SEEN_READ_BACK_MS) {
                    host.withSession({ signIn.isCurrent }, owner) { session ->
                        if (uidValidity != null && session.uidValidity(folder) != uidValidity) throw MailError.FolderChanged()
                        session.refreshFlags(folder, uids).also { read ->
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
