package org.ntust.app.tigerduck.auth

import org.ntust.app.tigerduck.network.HtmlParser
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.SsoLoginError
import org.ntust.app.tigerduck.network.isCancellation
import org.ntust.app.tigerduck.network.isTransientStatus
import org.ntust.app.tigerduck.network.passwordNeverLeft
import org.ntust.app.tigerduck.network.retryAfterMs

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
     * every 5 minutes, quietly, and never sooner than [retryAfterMs], what a 429's Retry-After asked.
     */
    data class NoAnswer(val retryAfterMs: Long? = null) : PostFailure

    companion object {
        /** The school kept the sign-in on its form, with [reason] as its message or none. */
        fun refusal(reason: String?): PostFailure =
            if (HtmlParser.namesWrongPassword(reason)) WrongPassword(reason) else NotAccepted

        /**
         * What [error], thrown once the post of the password began, counts as. Where it failed
         * decides, never what it is: every failure once the password went out counts, a TLS reset,
         * a page that cannot be read and a connection refused on the way to SSO's answer
         * included, as a [NoAnswer] (with a 429's Retry-After), or a [NotAccepted] for a 4xx the
         * school answered the form with, an expired one say. Null only for a failure the POST met
         * before its body went out ([passwordNeverLeft]), a cancellation, and the school's own
         * refusal, which its caller counts (#928).
         */
        fun afterPost(error: Throwable): PostFailure? = when {
            isCancellation(error) || passwordNeverLeft(error) || isRefusal(error) -> null
            statusOf(error)?.let { it in REFUSALS && !isTransientStatus(it) } == true -> NotAccepted
            else -> NoAnswer(retryAfterMs(error))
        }

        private fun isRefusal(error: Throwable): Boolean =
            error is SsoLoginError.LoginFailed || error is SsoLoginError.SignInNotAccepted || MoodleWebserviceError.isRefusal(error)

        private fun statusOf(error: Throwable): Int? = when (error) {
            is SsoLoginError.HttpStatus -> error.code
            is MoodleWebserviceError.HttpStatus -> error.code
            else -> null
        }

        private val REFUSALS = 400..499
    }
}
