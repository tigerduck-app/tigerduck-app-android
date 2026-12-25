package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.mail.imap.MailSession
import kotlin.coroutines.CoroutineContext

/**
 * What a hold of the connection does with the marks that wait on the phone ([PendingSeenQueue]), as
 * iOS #1271 has it. Carried by the coroutine: a request goes through several of the repository's
 * functions before it holds the connection.
 */
internal enum class WaitingMarks : CoroutineContext.Element {
    /** Sent before the hold's own request, so what it reads has them: every hold that says nothing else. */
    FIRST,

    /** All the hold is for: nothing waits behind them. */
    ONLY,

    /** Left for the next hold: a mail on its way out waits for none of them. */
    LEFT;

    override val key: CoroutineContext.Key<*> get() = Key

    companion object Key : CoroutineContext.Key<WaitingMarks>
}

/**
 * Runs [request], a hold of the connection, to send the queue first in it with the function it is
 * handed ([send]); what the server could not take goes to [settle] once the hold is over, whatever
 * became of the request.
 *
 * Marks that fail never fail the request behind them (iOS #1271). A busy server or a refusal leaves
 * the connection as it was, and the request goes on in the same hold. A connection the marks lost is
 * gone for the request too, which has not been sent: it runs once more, on a fresh connection and
 * without them, so a server that drops every STORE can still be read. Not where the marks sent the
 * password for a connection of their own: its answer may be what was lost, and the fresh one would
 * send it again (iOS's `signInUnanswered`).
 */
internal suspend fun <T> sendingMarksFirst(
    send: (MailSession, PendingSeenDrops) -> Unit,
    settle: suspend (PendingSeenDrops) -> Unit,
    request: suspend (sendMarks: (MailSession) -> Unit) -> T,
): T {
    val marks = currentCoroutineContext()[WaitingMarks] ?: WaitingMarks.FIRST
    if (marks == WaitingMarks.LEFT) return request { }
    val drops = PendingSeenDrops()
    var cutOff = false
    try {
        return try {
            request { session ->
                val logins = session.logins
                try {
                    send(session, drops)
                } catch (e: MailError.Network) {
                    cutOff = session.logins == logins
                    throw e
                }
            }
        } catch (e: MailError.Network) {
            if (!cutOff || marks == WaitingMarks.ONLY) throw e
            request { }
        }
    } finally {
        // Its read-back is a request like any other, whatever this hold was for.
        if (!drops.isEmpty) withContext(NonCancellable + WaitingMarks.FIRST) { settle(drops) }
    }
}
