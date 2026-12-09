package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CancellationException
import org.ntust.app.tigerduck.auth.SessionNotForThisBackend
import org.ntust.app.tigerduck.debug.DemoModeRefusedException
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.push.PushApiException
import org.ntust.app.tigerduck.ui.component.SimulatedHttpFailure
import java.io.IOException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/** Moodle's and the backend's server errors, which the next attempt may not meet. */
private val SERVER_ERRORS = 500..599

/** How far down a failure's causes are read, against a cycle. */
private const val MAX_CAUSES = 16

/**
 * Whether [error] is a failure a moment can fix, so its request is worth asking again (#882): a
 * timeout, a name that could not be looked up, a host that could not be reached, a connection
 * dropped or never made, an answer broken off at the transport, and Moodle's or the backend's 5xx.
 * SSO's and course selection's network failures count by what they wrap.
 *
 * Anything else is an answer, and asking again only repeats it: a password or token refused, a
 * session to sign in to again, a CAPTCHA, any 4xx, Moodle's maintenance, an answer that could not
 * be read, the demo's refusal. Asking again after a refused sign-in would send the stored password
 * or token to the school once more, which can lock the account or bring up a CAPTCHA. A TLS
 * failure — a certificate or a pin not met — is final wherever it sits among the causes, and a
 * cancellation is no failure at all.
 */
fun isTransientFailure(error: Throwable): Boolean {
    if (error.causes().any { it.isFinal() }) return false
    return when (error) {
        is SsoLoginError.NetworkError -> isTransientFailure(error.cause_)
        is CourseServiceError.NetworkError -> isTransientFailure(error.cause_)
        is MoodleWebserviceError.TransientNetwork -> true
        is MoodleWebserviceError.HttpStatus -> error.code in SERVER_ERRORS
        is BackendException -> error.error.status in SERVER_ERRORS
        is PushApiException -> error.statusCode?.let { it in SERVER_ERRORS } == true
        is SimulatedHttpFailure -> error.status in SERVER_ERRORS
        is IOException -> true
        else -> false
    }
}

/** Final wherever it sits: TLS, the demo's refusal, the session guard's, which sent nothing, and a cancellation. */
private fun Throwable.isFinal(): Boolean =
    this is SSLException || this is CertificateException || this is DemoModeRefusedException ||
        this is SessionNotForThisBackend || this is CancellationException

/** This failure and what it wraps: its causes, and SSO's and course selection's wrapped failure. */
private fun Throwable.causes(): Sequence<Throwable> = generateSequence(this) {
    when (it) {
        is SsoLoginError.NetworkError -> it.cause_
        is CourseServiceError.NetworkError -> it.cause_
        else -> it.cause
    }
}.take(MAX_CAUSES)
