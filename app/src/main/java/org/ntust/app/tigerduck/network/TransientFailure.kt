package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CancellationException
import okhttp3.internal.http2.ErrorCode
import okhttp3.internal.http2.StreamResetException
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.auth.PasswordSentFailure
import org.ntust.app.tigerduck.auth.SessionNotForThisBackend
import org.ntust.app.tigerduck.debug.DemoModeRefusedException
import org.ntust.app.tigerduck.emptyclassroom.ClassroomUsageError
import org.ntust.app.tigerduck.evaluation.CourseEvaluationError
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.push.PushApiException
import org.ntust.app.tigerduck.push.UnreadableSyncAnswerException
import org.ntust.app.tigerduck.shared.RequestsStoppedException
import org.ntust.app.tigerduck.ui.component.SimulatedHttpFailure
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

/** Server errors, which the next attempt may not meet. */
private val SERVER_ERRORS = 500..599

private const val REQUEST_TIMEOUT = 408
private const val TOO_MANY_REQUESTS = 429

/** How far down a failure's causes are read, against a cycle. */
private const val MAX_CAUSES = 16

/**
 * Whether [error] is a failure a moment can fix, so its request is worth asking again (#882): a
 * request that never got its answer at the transport (a timeout, a name that could not be looked
 * up, a host that could not be reached, a connection dropped or never made, an answer broken off),
 * a status that says "not now" ([isTransientStatus]: a 5xx, a 408, a 429), read before any body,
 * and a 200 the app cannot read (a maintenance page, a captive portal, a page cut off), which is
 * the server being away for a while, never a credentials problem (#928), and the course
 * evaluation's entry and list answering 5xx (#926), and School Mail's server not reached or lost
 * (#883), never one that answered busy. SSO's and course
 * selection's network failures, and Moodle's sign-in's, count by what they wrap. An IOException
 * counts only for being one of those, never for being an IOException: the app's own refusals are
 * IOExceptions too.
 *
 * Anything else is an answer, and asking again only repeats it: a password or token refused, a
 * session to sign in to again, a CAPTCHA, any other 4xx, Moodle's maintenance, the demo's
 * refusal. Asking again after a refused sign-in would send the stored password or token to the
 * school once more, which can lock the account or bring up a CAPTCHA. A TLS failure (a certificate
 * or a pin not met) is final wherever it sits among the causes, though it reads as the network's,
 * and a cancellation ([isCancellation]) is no failure at all.
 */
fun isTransientFailure(error: Throwable): Boolean {
    // School Mail's failures are read already: a drop under TLS is its Network, an untrusted server is not (#883).
    if (error is MailError) return error is MailError.Network
    if (error.causes().any { it.isFinal() }) return false
    return when (error) {
        is SsoLoginError.NetworkError -> isTransientFailure(error.cause_)
        is CourseServiceError.NetworkError -> isTransientFailure(error.cause_)
        is SsoLoginError.HttpStatus -> isTransientStatus(error.code)
        is MoodleWebserviceError.HttpStatus -> isTransientStatus(error.code)
        is BackendException -> isTransientStatus(error.error.status)
        is PushApiException -> error.statusCode?.let(::isTransientStatus) == true
        is SimulatedHttpFailure -> isTransientStatus(error.status)
        // No header, whatever kept its renewal from an answer: asked again at once, the renewal is
        // still paused, and a sign-in after it too.
        is NotSignedInException -> false
        is NtustScoreError.InvalidResponse -> error.code?.let(::isTransientStatus) == true
        // The school's HTML pages, their status read before their body (#884).
        is CourseServiceError.HttpStatus -> isTransientStatus(error.code)
        is NtustPortalError.InvalidResponse -> error.code?.let(::isTransientStatus) == true
        is ClassroomUsageError.ServerError -> isTransientStatus(error.code)
        // A 200 the app cannot read.
        is NtustScoreError.ParseFailed, is UnreadableSyncAnswerException -> true
        // The course evaluation's entry and list answering 5xx: a passing server error (#926).
        is CourseEvaluationError.ServerError -> true
        // Moodle's sign-in's TransientNetwork among them, by the IOException it keeps underneath.
        else -> error.causes().any { it.isTransport() || it is UnreadableAnswerException }
    }
}

/**
 * Whether [error] is the device not reaching the server, rather than a server that answered no (iOS
 * TransientRetry.isOffline, tigerduck-app#1230): a request that never got its answer at the
 * transport, as [isTransientFailure] reads one. Any answer is the server's, whatever its status
 * and an unreadable one too, and so is a refusal of the app's own. A cancellation is no failure.
 * TLS is the network's only when the connection under it dropped, a [SocketException] or an
 * [EOFException] among its causes, as Android's TLS stack reports a reset or a broken pipe; never
 * a certificate or a pin not met, nor any other TLS failure. A sign-in's failure after its
 * password went out is never asked again, yet a timeout under it is still the network's.
 */
fun isOffline(error: Throwable): Boolean {
    val causes = error.causes()
    if (causes.any { it.isCalledOff() || it.isCertificateFailure() }) return false
    if (causes.any { it is SSLException }) return causes.any { it is SocketException || it is EOFException }
    return causes.any { it.isTransport() }
}

/** A certificate or a pin not met, whose `PinMismatchException` is a [CertificateException]. */
private fun Throwable.isCertificateFailure(): Boolean = this is SSLPeerUnverifiedException || this is CertificateException

/** A status that says "not now" rather than "no": a server error, a request timeout, too many requests. */
internal fun isTransientStatus(code: Int): Boolean =
    code in SERVER_ERRORS || code == REQUEST_TIMEOUT || code == TOO_MANY_REQUESTS

/**
 * How long [error], a status that says "not now" ([isTransientStatus]), asks to be left before it is
 * asked again (its `Retry-After`), or null: any other failure, or one that does not say (#928).
 */
fun retryAfterMs(error: Throwable): Long? {
    val (status, asked) = when (error) {
        is SsoLoginError.HttpStatus -> error.code to error.retryAfterMs
        is MoodleWebserviceError.HttpStatus -> error.code to error.retryAfterMs
        is BackendException -> error.error.status to error.error.retryAfterMs
        is PushApiException -> (error.statusCode ?: return null) to error.retryAfterMs
        is NtustScoreError.InvalidResponse -> (error.code ?: return null) to error.retryAfterMs
        is CourseServiceError.HttpStatus -> error.code to error.retryAfterMs
        is NtustPortalError.InvalidResponse -> (error.code ?: return null) to error.retryAfterMs
        is ClassroomUsageError.ServerError -> error.code to error.retryAfterMs
        is CourseEvaluationError.ServerError -> return error.retryAfterMs
        else -> return null
    }
    return asked.takeIf { isTransientStatus(status) }
}

/**
 * [error] is no failure but the request being called off: a coroutine's cancellation, or OkHttp's
 * `IOException("Canceled")` for a call cancelled underneath (#928), or the stop of every request
 * while this version must be updated ([RequestsStoppedException]), however it is wrapped. Its
 * caller neither asks again nor records it failed.
 */
fun isCancellation(error: Throwable): Boolean = error.causes().any { it.isCalledOff() }

private fun Throwable.isCalledOff(): Boolean =
    this is CancellationException || this is RequestsStoppedException || (this is IOException && this !is InterruptedIOException && message == CANCELED)

/** The message OkHttp's own cancel fails a call with. */
private const val CANCELED = "Canceled"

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
        this is DemoModeRefusedException || this is SessionNotForThisBackend || isCalledOff()

/** Whether [error] carries a [PasswordNotSentException]: the sign-in form's POST failed before its body went out. */
internal fun passwordNeverLeft(error: Throwable): Boolean = error.causes().any { it is PasswordNotSentException }

/** This failure and what it wraps: its causes, and SSO's and course selection's wrapped failure. */
private fun Throwable.causes(): Sequence<Throwable> = generateSequence(this) {
    when (it) {
        is SsoLoginError.NetworkError -> it.cause_
        is CourseServiceError.NetworkError -> it.cause_
        else -> it.cause
    }
}.take(MAX_CAUSES)
