package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.mail.imap.MailFolders
import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.imap.ResolvedFolders
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.shared.account.SignIn
import java.util.concurrent.atomic.AtomicLong

/**
 * The signed-in account's folders: resolved by one LIST per sign-in, and kept on the phone with the
 * account's other mail ([MailCache.saveFolderListIf]), which a sign-out or another student's sign-in
 * empties, so that the next run of the app shows them before the server answers. Thunderbird keeps
 * an account's folders in that account's own store the same way, and draws its folder list from
 * there while the refresh of it is out.
 */
internal class MailFolderList(private val account: MailAccount, private val cache: MailCache) {
    /** The server's folders as resolved for one account: [signIn] is the one that asked, and the list is nobody else's. */
    private class Resolved(val signIn: SignIn, val folders: ResolvedFolders)

    @Volatile private var resolved: Resolved? = null

    /** What a LIST of this run resolved for the signed-in account; null sends the next request to the server. */
    fun current(): ResolvedFolders? = resolved?.takeIf { it.signIn.isCurrent }?.folders

    /** A LIST's folders, numbered in the order the server answered ([list]). */
    class Listed(val folders: ResolvedFolders, val order: Long)

    private val answers = AtomicLong()

    // The newest answer kept here, under this object's lock, and on the phone, under the cache's.
    private var keptHere = 0L
    private var keptOnPhone = 0L

    /** [session]'s folders, resolved: called holding the connection, so the numbers run in the server's order. */
    fun list(session: MailSession): Listed = Listed(MailFolders.resolve(session.listFolders()), answers.incrementAndGet())

    /**
     * [listed], a LIST that [signIn] asked for, kept for that sign-in alone, here and on the phone,
     * unless an answer the server gave after it is kept already: a plain LIST whose answer reaches
     * the phone after a CREATE's own LIST must not put back the folders from before. Another student
     * can sign in over this one with no sign-out for the repository to see; a LIST already out then
     * comes back under their sign-in, and must be neither what their own first request finds
     * resolved nor what their next run of the app shows. Gives the newest folders [signIn] has, its own
     * and never the next one's; throws [MailError.Abandoned] once [signIn] has ended.
     */
    suspend fun keep(signIn: SignIn, listed: Listed): ResolvedFolders {
        synchronized(this) {
            if (signIn.isCurrent && listed.order > keptHere) {
                keptHere = listed.order
                resolved = Resolved(signIn, listed.folders)
            }
        }
        // Under the address read with that sign-in: a read of the encrypted store, so on IO.
        withContext(Dispatchers.IO) {
            val owner = account.snapshot()?.takeIf { it.signIn == signIn } ?: return@withContext
            cache.saveFolderListIf(owner.credentials.address, listed.folders) {
                (signIn.isCurrent && listed.order > keptOnPhone).also { if (it) keptOnPhone = listed.order }
            }
        }
        if (!signIn.isCurrent) throw MailError.Abandoned()
        return resolved?.takeIf { it.signIn == signIn }?.folders ?: listed.folders
    }

    /** Forgets this run's resolution; what is on the phone goes with the departing account's mail ([MailAccount.signOut]). */
    fun forget() {
        resolved = null
    }

    /**
     * [current], or else what the signed-in account's last LIST left on the phone, with no request.
     * Never another account's: what is kept names whose it is, and a sign-in that moved while it was
     * read gets nothing.
     */
    suspend fun stored(): ResolvedFolders? = current() ?: withContext(Dispatchers.IO) {
        val owner = account.snapshot() ?: return@withContext null
        cache.loadFolderList(owner.credentials.address)?.takeIf { owner.signIn.isCurrent }
    }
}
