package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CancellationException
import okhttp3.internal.http2.ErrorCode
import okhttp3.internal.http2.StreamResetException
import org.ntust.app.tigerduck.auth.PasswordSentFailure
import org.ntust.app.tigerduck.auth.SessionNotForThisBackend
import org.ntust.app.tigerduck.debug.DemoModeRefusedException
import org.ntust.app.tigerduck.evaluation.CourseEvaluationError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.push.PushApiException
import org.ntust.app.tigerduck.ui.component.SimulatedHttpFailure
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/** Moodle's and the backend's server errors, which the next attempt may not meet. */
private val SERVER_ERRORS = 500..599

/** How far down a failure's causes are read, against a cycle. */
private const val MAX_CAUSES = 16

/**
 * Whether [error] is a failure a moment can fix, so its request is worth asking again (#882): a
 * request that never got its answer at the transport (a timeout, a name that could not be looked
 * up, a host that could not be reached, a connection dropped or never made, an answer broken off),
 * and Moodle's or the backend's 5xx. SSO's and course selection's network failures, and Moodle's
 * sign-in's, count by what they wrap. An IOException counts only for being one of those, never for
 * being an IOException: the app's own refusals are IOExceptions too.
 *
 * Anything else is an answer, and asking again only repeats it: a password or token refused, a
 * session to sign in to again, a CAPTCHA, any 4xx, Moodle's maintenance, an answer that could not
 * be read (a school page's 5xx, whose body is HTML, among them, but for the course evaluation's,
 * which says so itself), the demo's refusal. Asking again
 * after a refused sign-in would send the stored password or token to the school once more, which
 * can lock the account or bring up a CAPTCHA. A TLS failure (a certificate or a pin not met) is
 * final wherever it sits among the causes, and a cancellation is no failure at all.
 */
fun isTransientFailure(error: Throwable): Boolean {
    if (error.causes().any { it.isFinal() }) return false
    return when (error) {
        is SsoLoginError.NetworkError -> isTransientFailure(error.cause_)
        is CourseServiceError.NetworkError -> isTransientFailure(error.cause_)
        is MoodleWebserviceError.HttpStatus -> error.code in SERVER_ERRORS
        is BackendException -> error.error.status in SERVER_ERRORS
        is PushApiException -> error.statusCode?.let { it in SERVER_ERRORS } == true
        is SimulatedHttpFailure -> error.status in SERVER_ERRORS
        // The course evaluation's entry and list answering 5xx: a passing server error (#926).
        is CourseEvaluationError.ServerError -> true
        // Moodle's sign-in's TransientNetwork among them, by the IOException it keeps underneath.
        else -> error.causes().any { it.isTransport() }
    }
}

/**
 * A request that never got its answer: a timeout (OkHttp's call timeout included), a name not
 * looked up, a connection refused, reset or never routed, an answer cut short, an HTTP/2 stream
 * reset. A reset that says CANCEL is left out: it may be this app's own cancel.
 */
private fun Throwable.isTransport(): Boolean =
    this is InterruptedIOException || this is UnknownHostException || this is SocketException ||
        this is EOFException || this is ProtocolException ||
        (this is StreamResetException && errorCode != ErrorCode.CANCEL)

/**
 * Final wherever it sits: TLS, a sign-in's failure after the stored password went out, the demo's
 * refusal, the session guard's, which sent nothing, and a cancellation.
 */
private fun Throwable.isFinal(): Boolean =
    this is SSLException || this is CertificateException || this is PasswordSentFailure ||
        this is DemoModeRefusedException || this is SessionNotForThisBackend || this is CancellationException

/** This failure and what it wraps: its causes, and SSO's and course selection's wrapped failure. */
private fun Throwable.causes(): Sequence<Throwable> = generateSequence(this) {
    when (it) {
        is SsoLoginError.NetworkError -> it.cause_
        is CourseServiceError.NetworkError -> it.cause_
        else -> it.cause
    }
}.take(MAX_CAUSES)
