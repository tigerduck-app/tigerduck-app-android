package org.ntust.app.tigerduck.network

import okhttp3.Response
import org.ntust.app.tigerduck.auth.StoredPasswordLatch

/** Why a sign-in through NTUST SSO ([SsoLoginService]) did not get through. */
sealed class SsoLoginError : Exception() {
    class LoginFormNotFound : SsoLoginError()

    /**
     * The school kept the sign-in on its form, and [reason] is its message, when the page had one.
     * For a sign-in the user did not start, only when that message says the account or password is
     * wrong ([HtmlParser.namesWrongPassword]); any other is [SignInNotAccepted] (#928).
     */
    class LoginFailed(val reason: String? = null) : SsoLoginError()

    /**
     * The school kept an automatic sign-in on its form without saying the password is wrong: a
     * CAPTCHA, an expired form, a busy notice, no message at all. Counted toward the wait, quietly,
     * and never a reason to ask for the password. As iOS's `signInNotAccepted`.
     */
    class SignInNotAccepted(val reason: String?) : SsoLoginError()

    /**
     * An automatic sign-in held back by the wait after posts of the stored password that did not
     * get in, none of which the school called a wrong password. As iOS's `signInWaiting`.
     */
    class SignInWaiting : SsoLoginError()

    /**
     * SSO, or the service it signs in to, answered with a failure status in place of a page: a
     * 5xx, a 408 or a 429 ([isTransientFailure]), or on the sign-in form's POST any 4xx.
     * [retryAfterMs] is what a 429's `Retry-After` asks for, when it says.
     */
    data class HttpStatus(val code: Int, val retryAfterMs: Long? = null) : SsoLoginError()

    class InvalidResponse : SsoLoginError()
    data class NetworkError(val cause_: Exception) : SsoLoginError()

    /**
     * An automatic sign-in's credentials stopped being the stored account's while it ran, as a
     * sign-in by hand stored another password or the account signed out, so it posted nothing.
     */
    class AccountChanged : SsoLoginError()

    /** The service bounced to a login page OkHttp cannot complete (ssoam's NetIQ form, gated
     *  by a click-only reCAPTCHA). No session was established — only a WebView can finish it. */
    class InteractiveLoginRequired : SsoLoginError()

    /** SSO asked for the password where a sign-in for the browser posts none: the app holds no SSO session it can use. */
    class SessionMissing : SsoLoginError()

    companion object {
        /**
         * What an automatic sign-in held back by a wait throws: the school's refusal again after it
         * called the password wrong ([rejection]), a quiet wait otherwise.
         */
        fun storedPasswordWait(rejection: StoredPasswordLatch.Rejection?): SsoLoginError =
            rejection?.let { LoginFailed(it.reason) } ?: SignInWaiting()

        /** [response]'s status as an [HttpStatus] where a page cannot stand in for it: a 5xx, a 408, a 429. */
        fun checkStatus(response: Response) {
            if (isTransientStatus(response.code)) throw HttpStatus(response.code, response.retryAfterMs())
        }
    }
}
