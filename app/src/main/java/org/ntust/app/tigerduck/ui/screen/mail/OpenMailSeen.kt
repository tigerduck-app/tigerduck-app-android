package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.mail.MailChange
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.shared.account.SignIn
import java.util.concurrent.atomic.AtomicLong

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
    // Each mark begun here, numbered; and the newest of them a change of the mail was told during.
    private val marks = AtomicLong()
    @Volatile private var toldDuring = 0L

    init {
        scope.launch {
            repository.changes.collect { change ->
                if (change is MailChange.Seen && change.signIn == signIn && change.folder == folder && change.uid == uid) {
                    toldDuring = marks.get()
                    show(change.seen)
                }
            }
        }
    }

    /**
     * Runs [write], a mark of the open mail as [seen], and shows [seen] once it returns, when it is
     * still the newest mark begun here and the repository has told the screen nothing of the mail
     * since it began. Otherwise what was told stands, a read-back included, and so does a newer
     * mark's: one that returns after a newer one never puts its own state back.
     */
    suspend fun mark(seen: Boolean, write: suspend () -> Unit) {
        val mark = marks.incrementAndGet()
        write()
        if (marks.get() == mark && toldDuring < mark) show(seen)
    }
}
