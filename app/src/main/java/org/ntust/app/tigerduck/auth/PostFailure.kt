package org.ntust.app.tigerduck.auth

import org.ntust.app.tigerduck.network.HtmlParser
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.SsoLoginError
import org.ntust.app.tigerduck.network.isTransientFailure
import org.ntust.app.tigerduck.network.neverLeftTheDevice

/**
 * What became of an automatic post of the stored school password that did not get in, each counted
 * toward the wait before the next ([StoredPasswordLatch]); one that never reached the school is
 * not counted at all (#928). Only [WrongPassword] asks the student for the password.
 */
sealed interface PostFailure {
    /**
     * The school's message says the account or password is wrong ([HtmlParser.namesWrongPassword]):
     * the waits of [org.ntust.app.tigerduck.shared.StoredPasswordSchedule], and the banner.
     */
    class WrongPassword(val reason: String?) : PostFailure

    /**
     * The school answered with its sign-in page and no message the app knows: a CAPTCHA, an expired
     * form, a busy notice, a locked account, an English page, none at all. The same waits, quietly:
     * the 6 hours from the fourth keep an unrecognized refusal from going out all day.
     */
    data object NotAccepted : PostFailure

    /**
     * The password went out and no answer the app could use came back: a timeout, a dropped
     * connection, a server error, a page it could not read. 10 seconds, 1 minute, 5 minutes, then
     * every 5 minutes, quietly.
     */
    data object NoAnswer : PostFailure

    companion object {
        /** The school kept the sign-in on its form, with [reason] as its message or none. */
        fun refusal(reason: String?): PostFailure =
            if (HtmlParser.namesWrongPassword(reason)) WrongPassword(reason) else NotAccepted

        /**
         * What [error], thrown once the password was on its way, counts as: a [NoAnswer] for a
         * failure a moment could fix ([isTransientFailure]), whose answer the app did not get, and a
         * [NotAccepted] for a 4xx the school answered the form with, an expired one say. Null for
         * the rest: the school's own refusal, which its caller counts, a cancellation, or a failure
         * before anything left the device (a name not looked up, a connection refused or never
         * routed), which the school never got.
         */
        fun afterPost(error: Throwable): PostFailure? = when {
            isTransientFailure(error) -> NoAnswer.takeUnless { neverLeftTheDevice(error) }
            statusOf(error) in REFUSALS -> NotAccepted
            else -> null
        }

        private fun statusOf(error: Throwable): Int? = when (error) {
            is SsoLoginError.HttpStatus -> error.code
            is MoodleWebserviceError.HttpStatus -> error.code
            else -> null
        }

        private val REFUSALS = 400..499
    }
}
