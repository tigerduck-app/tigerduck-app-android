package org.ntust.app.tigerduck.mail

import org.ntust.app.tigerduck.shared.account.SignIn
import java.util.concurrent.ConcurrentHashMap

/**
 * Which folders keep `\Flagged` (#860), from their PERMANENTFLAGS: asked of the server once per
 * folder and sign-in, as the iPhone's `MailFlagStorageCheck` asks once per list, since each answer
 * costs a SELECT. In memory only: a folder this process has not asked about yet is asked again, and
 * while that fails -- offline -- Flag is not offered for it. The demo mailbox, which has no server,
 * keeps every flag: there [ask] meets [MailError.DemoMode], the repository's one demo gate.
 */
internal class FolderFlagStorage(private val ask: suspend (signIn: SignIn, folder: String) -> Boolean) {
    // Only the sign-in asked for last: one that has ended is never asked about again.
    private val known = ConcurrentHashMap<Pair<SignIn, String>, Boolean>()

    /** Whether [folder] keeps `\Flagged` for [signIn]'s student. Throws whatever stopped the question. */
    suspend fun of(signIn: SignIn, folder: String): Boolean {
        known[signIn to folder]?.let { return it }
        val keeps = try {
            ask(signIn, folder)
        } catch (e: MailError.DemoMode) {
            true
        }
        if (signIn.isCurrent) {
            known.keys.removeAll { it.first != signIn }
            known[signIn to folder] = keeps
        }
        return keeps
    }
}
