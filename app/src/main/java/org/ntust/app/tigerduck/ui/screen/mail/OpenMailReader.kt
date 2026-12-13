package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.session.AccountEvent
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.shared.account.SignIn

/**
 * The sign-in the open mail is read under: the one it opened under, or once the same student has
 * signed in again, the one that followed. What a load read under one that has ended since shows
 * nothing ([ensure]). When the student who opened the mail leaves -- a sign-out, another student,
 * the app-wide demo beginning or ending -- the reader is emptied and closed ([onLeft]), as the list
 * is (spec §7.5): whoever comes next must find none of it.
 */
@OptIn(StartsAccountWork::class)
internal class OpenMailReader(scope: CoroutineScope, private val account: MailAccount, onLeft: () -> Unit) {
    // Main thread.
    private var opened: SignIn = account.currentSignIn

    init {
        // Subscribed before this returns, so a departure from here on is heard.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            account.events.collect { if (it !is AccountEvent.SignedIn) onLeft() }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) { account.demoMoves.collect { onLeft() } }
    }

    /**
     * The sign-in a load reads the mail under: the one it opened under, or the next one of the same
     * student in the same mailbox. Never one an app-wide demo move led to: that is another mailbox,
     * whose mail of the same UID is not this one, even before the reader hears of the move.
     */
    fun signIn(): SignIn {
        if (!opened.isCurrent && !account.hasLeft(opened) && account.inMailboxOf(opened)) opened = account.currentSignIn
        return opened
    }

    /** Throws [MailError.Abandoned] once [signIn] has ended: what was read under it is not to be shown. */
    fun ensure(signIn: SignIn) {
        if (!signIn.isCurrent) throw MailError.Abandoned()
    }
}
