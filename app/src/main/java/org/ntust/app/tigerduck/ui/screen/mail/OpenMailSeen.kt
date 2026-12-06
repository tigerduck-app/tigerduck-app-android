package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.mail.MailChange
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.shared.account.SignIn
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The open mail's read state, as the repository settles it (#840). A mark made on the message
 * screen shows at once; one the server refuses later is read back and told as a [MailChange.Seen],
 * which reaches the open mail here too, not only the list behind it. Only the changes of [folder]'s
 * [uid] made under [signIn], the sign-in the screen opened under, which another student's sign-in
 * ends.
 *
 * A [MailChange.Changed] -- the folder recreated, or a read-back that failed -- says nothing of
 * this mail's flag the phone could show, so the mail keeps what it shows and the list reads the
 * folder again.
 */
internal class OpenMailSeen(
    scope: CoroutineScope,
    repository: SchoolMailRepository,
    private val folder: String,
    private val uid: Long,
    private val signIn: SignIn,
    private val show: (Boolean) -> Unit,
) {
    // Whether a change of this mail's reached the screen since the mark under way began.
    private val told = AtomicBoolean()

    init {
        scope.launch {
            repository.changes.collect { change ->
                if (change is MailChange.Seen && change.signIn == signIn && change.folder == folder && change.uid == uid) {
                    told.set(true)
                    show(change.seen)
                }
            }
        }
    }

    /**
     * Runs [write], a mark of the open mail as [seen], and shows [seen] once it returns, unless the
     * repository has told the screen of the mail since it began: then what it told, a read-back
     * included, stands, and is not put back by a mark that returned after it.
     */
    suspend fun mark(seen: Boolean, write: suspend () -> Unit) {
        told.set(false)
        write()
        if (!told.getAndSet(false)) show(seen)
    }
}
