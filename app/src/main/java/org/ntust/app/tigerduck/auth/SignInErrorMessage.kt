package org.ntust.app.tigerduck.auth

import android.content.Context
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.network.SsoLoginError
import org.ntust.app.tigerduck.network.isOffline
import org.ntust.app.tigerduck.util.replaceIosArg

/** The message the school sign-in shows for [error]. */
internal fun Context.signInErrorMessage(error: Exception): String = when (error) {
    // A certificate or a pin not met among them: final, but the network's, never the password's.
    is SsoLoginError.NetworkError -> getString(R.string.error_network_unavailable)
    is SsoLoginError.LoginFailed -> schoolRefusalMessage(error.reason)
    // An automatic sign-in's, which a typed one never gets: nothing about the password (#928).
    is SsoLoginError.SignInNotAccepted, is SsoLoginError.SignInWaiting -> getString(R.string.common_auto_sign_in_failed)
    // Never the exception's own text, which names hosts and is in English.
    else -> getString(if (isOffline(error)) R.string.error_network_unavailable else R.string.error_sign_in_failed)
}

/**
 * What to say when the school refused a sign-in: its own message where its page had one ([reason]),
 * otherwise a request to check the account and password. Mirrors iOS's `SSOLoginError.loginFailed`.
 */
internal fun Context.schoolRefusalMessage(reason: String?): String =
    if (reason.isNullOrBlank()) {
        getString(R.string.error_sso_sign_in_failed)
    } else {
        getString(R.string.error_sso_sign_in_failed_with_reason).replaceIosArg(1, reason)
    }
