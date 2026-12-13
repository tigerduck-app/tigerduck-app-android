package org.ntust.app.tigerduck.mail

import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.shared.account.SignIn
import java.util.Collections
import java.util.WeakHashMap

/**
 * The mail session's sign-ins as [MailAccount] moves them, each call under the account's lock but
 * [hasLeft]: which are the present student's, which have left, and when the series stays closed.
 *
 * Two steps hold it closed. A student change, from the departing sign-in's end, before its mail is
 * cleared, until the next student is in place ([closeForReplacement], [move]); and the app-wide demo
 * moving, from before the school's demo changes where mail goes until after ([closeForDemo],
 * [openAfterDemo]). It opens once neither holds it, whichever ends last: nothing starts under a
 * sign-in that the other step would have to end again, nor under the departing student's credentials
 * after their mail is cleared.
 */
internal class MailSignIns(private val session: AccountSession) {
    // The sign-ins of the student here now, the current one and those a password typed again ended.
    private var present: Set<SignIn> = setOf(session.signIns.current)

    // The sign-ins of students who have left, while anything still holds one to ask about. Added
    // to only as one leaves, so a sign-in just opened is never in it, whoever reads it without the lock.
    private val gone: MutableSet<SignIn> = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private var replacing = false
    private var demoMoving = false

    /** The student here now leaves. */
    fun studentLeaves() {
        gone += present
        present = emptySet()
    }

    /** Whether [signIn]'s student has left ([MailAccount.hasLeft]); without the account's lock. */
    fun hasLeft(signIn: SignIn): Boolean = signIn in gone

    /**
     * Ends the sign-in and starts the next, a student change done by now: [ownDemo] says whether it is
     * the demo mailbox's, which the series answers from here on; null leaves that as it is. While the
     * demo moves, the next opens once that move ends. Gives the sign-in that ended.
     */
    fun move(ownDemo: Boolean? = false): SignIn {
        replacing = false
        val ended = session.signIns.end()
        ownDemo?.let { if (it) session.signIns.startDemo() else session.signIns.leaveDemo() }
        // The demo mailbox's start opens the series itself.
        if (demoMoving) session.signIns.end() else open()
        return ended
    }

    /** A student change ends the departing sign-in before its mail is cleared; closed until [move]. */
    fun closeForReplacement() {
        replacing = true
        session.signIns.end()
    }

    /** The app-wide demo is about to move: closed until [openAfterDemo]. */
    fun closeForDemo() {
        demoMoving = true
        session.signIns.end()
    }

    /** The app-wide demo has moved: open, unless a student change still holds the series closed. */
    fun openAfterDemo() {
        demoMoving = false
        if (!replacing) open()
    }

    private fun open() {
        session.open()
        present += session.signIns.current
    }
}
