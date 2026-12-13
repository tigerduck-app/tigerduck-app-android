package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.mail.imap.ResolvedFolders
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.shared.account.SignIn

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

    /**
     * [folders], as a LIST that [signIn] asked for resolved them: kept for that sign-in alone, here
     * and on the phone. Another student can sign in over this one with no sign-out for the
     * repository to see; a LIST already out then comes back under their sign-in, and must be
     * neither what their own first request finds resolved nor what their next run of the app shows.
     */
    suspend fun keep(signIn: SignIn, folders: ResolvedFolders) {
        if (!signIn.isCurrent) return
        resolved = Resolved(signIn, folders)
        // Under the address read with that sign-in: a read of the encrypted store, so on IO.
        withContext(Dispatchers.IO) {
            val owner = account.snapshot()?.takeIf { it.signIn == signIn } ?: return@withContext
            cache.saveFolderListIf(owner.credentials.address, folders) { signIn.isCurrent }
        }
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
