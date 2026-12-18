package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.content.res.Resources
import androidx.annotation.StringRes
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.PasswordSentFailure
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.util.replaceIosArg

/**
 * The SSO sign-in's refusal for [moodleErrorText]: the school's own reason when it gave one, else
 * [fallback]. Only a wrong password falls back to checking the account and password (#928).
 */
internal fun ssoRejectedText(
    resources: Resources,
    reason: String?,
    @StringRes fallback: Int = R.string.error_moodle_sso_rejected,
): String =
    reason?.takeIf { it.isNotBlank() }
        ?.let { resources.getString(R.string.error_moodle_sso_rejected_with_reason).replaceIosArg(1, it) }
        ?: resources.getString(fallback)

/** [moodleErrorMessage] outside composition, as for a toast. */
internal fun moodleErrorText(resources: Resources, error: Throwable): String {
    // A failure after the stored password went out is final for the retry; the reader is told what failed.
    if (error is PasswordSentFailure) return moodleErrorText(resources, error.cause)
    if (MoodleWebserviceError.isNetwork(error)) return resources.getString(R.string.error_network_unavailable)
    return when (error) {
        is MoodleWebserviceError.SiteMaintenance -> resources.getString(R.string.error_moodle_site_maintenance)
        is MoodleWebserviceError.InvalidToken -> resources.getString(R.string.error_moodle_invalid_token)
        is MoodleWebserviceError.InvalidCredentials -> resources.getString(R.string.error_moodle_invalid_credentials)
        is MoodleWebserviceError.MissingStoredCredentials -> resources.getString(R.string.error_moodle_missing_credentials)
        is MoodleWebserviceError.SsoLoginRejected -> ssoRejectedText(resources, error.reason)
        // No password went out, or SSO did not call it wrong: nothing here is the password's (#928).
        is MoodleWebserviceError.SsoLoginFormUnavailable ->
            ssoRejectedText(resources, error.reason, fallback = R.string.common_auto_sign_in_failed)
        is MoodleWebserviceError.SignInNotAccepted,
        is MoodleWebserviceError.SignInWaiting -> resources.getString(R.string.common_auto_sign_in_failed)
        is MoodleWebserviceError.AccessDenied,
        is MoodleWebserviceError.WebserviceDisabled -> resources.getString(R.string.error_moodle_webservice_disabled)
        is MoodleWebserviceError.HttpStatus -> resources.getString(R.string.error_moodle_http_status_format, error.code)
        // Moodle's own words for a write it would not store; without them, its code, as a reply the app cannot read.
        is MoodleWebserviceError.Declined -> error.reason?.trim()?.takeIf { it.isNotEmpty() }
            ?: resources.getString(R.string.error_moodle_malformed_response_format).replaceIosArg(1, error.code ?: "warning")
        // The part this app wrote: what follows a colon quotes the server -- a sign-in page's
        // address and the start of its HTML, a parser's message -- and stays in the log.
        is MoodleWebserviceError.MalformedResponse ->
            resources.getString(R.string.error_moodle_malformed_response_format)
                .replaceIosArg(1, error.detail.substringBefore(':').trim())
        else -> resources.getString(R.string.error_moodle_malformed_response_format)
            .replaceIosArg(1, error.javaClass.simpleName)
    }
}
