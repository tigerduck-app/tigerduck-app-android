package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.auth.PasswordAttempt
import org.ntust.app.tigerduck.auth.PasswordSentFailure
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.WaitingMarks
import org.ntust.app.tigerduck.network.NetworkChecker
import org.ntust.app.tigerduck.ui.component.retryingTransient
import javax.inject.Inject

/**
 * Asks for a folder load that lost the mail server again, after 1 s, 3 s and 5 s, before the dot
 * turns red (#883), as [retryingTransient] does for the other sources.
 *
 * Only [MailError.Network] is asked again: any answer of the server's, a refused password or a busy
 * server among them, is reported at once. And a try that sent the password is the last, whatever it
 * failed with: a reconnect logs in, the school may count a login whose answer was lost, and enough
 * of those lock the account. So one [Load] never logs in twice for its retries. Within one try, a
 * connection the waiting marks lost may still be opened anew ([WaitingMarks]): its login had been
 * accepted by then, so the password is known to be right, and no retry follows the second.
 */
class MailRetry internal constructor(private val online: (suspend () -> Boolean)?) {
    @Inject
    constructor(network: NetworkChecker) : this(network::isReachable)

    internal fun load() = Load()

    /** The requests of one load, which share whether the password went out. */
    internal inner class Load {
        private var passwordSent = false

        /**
         * [request], asked again while it loses the server. As a wait ends, with no network the turn
         * goes by; once the load is no longer wanted ([isWanted]: another account, another folder, a
         * newer load) it ends as [MailError.Abandoned]; and with the page gone ([isPageHere]), in
         * the failure met. A retry sends none of the marks that wait: a write is not its to repeat.
         */
        suspend fun <T> run(isWanted: () -> Boolean, isPageHere: () -> Boolean, request: suspend () -> T): T {
            val isOnline = online ?: return request()
            var isRetry = false
            try {
                return retryingTransient(
                    mayAsk = { failure ->
                        val online = isOnline()
                        if (!isWanted()) throw MailError.Abandoned()
                        if (!isPageHere()) throw failure
                        online
                    },
                ) {
                    val attempt = checkNotNull(currentCoroutineContext()[PasswordAttempt])
                    if (passwordSent) attempt.sentPassword = true
                    try {
                        if (isRetry) withContext(WaitingMarks.LEFT) { request() } else request()
                    } finally {
                        isRetry = true
                        passwordSent = attempt.sentPassword
                    }
                }
            } catch (e: PasswordSentFailure) {
                throw e.cause
            }
        }
    }

    companion object {
        /** Never asks again: for tests that are not about it. */
        val NONE = MailRetry(null)
    }
}
