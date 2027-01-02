package org.ntust.app.tigerduck.mail

import jakarta.mail.AuthenticationFailedException
import jakarta.mail.FolderClosedException
import jakarta.mail.StoreClosedException
import jakarta.mail.search.SearchException
import org.eclipse.angus.mail.iap.BadCommandException
import org.eclipse.angus.mail.util.DecodingException
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.io.UnsupportedEncodingException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** What went wrong, in the terms the UI and the checker act on (spec §7.1, §12.3). */
sealed class MailError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class AuthFailed(cause: Throwable? = null) : MailError("authentication failed", cause)
    class Network(cause: Throwable? = null) : MailError("network error", cause)
    /**
     * Includes a pin mismatch. The mail screens never offer to continue: where the chain may be
     * continued past, PinManager queues the app-wide prompt itself, and the next connect after a
     * Continue or a newer pin document goes through (TLS pins spec, A4).
     */
    class Certificate(cause: Throwable? = null) : MailError("certificate check failed", cause)
    class ServerBusy(cause: Throwable? = null) : MailError("server busy", cause)
    class SearchUnsupported(cause: Throwable? = null) : MailError("search unsupported", cause)
    /** The mail is bigger than [MailLimits] will hold in memory at once, so it was not fetched. */
    class TooLarge(val sizeBytes: Long, val limitBytes: Long) : MailError("message is $sizeBytes bytes, over the $limitBytes limit")
    /** [uidValidity], for a body that could not be read, is the folder's version as it was tried. */
    class Protocol(message: String, cause: Throwable? = null, val uidValidity: Long? = null) : MailError(message, cause)
    /** Thrown if anything tries to open a socket while the demo mailbox is active. */
    class DemoMode : MailError("demo mode never opens sockets")
    /** A folder's UIDVALIDITY no longer matches the caller's cached page; nothing on the server was touched. */
    class FolderChanged : MailError("folder changed; refresh")
    /**
     * The request was no longer wanted by the time the session came free -- the account or the
     * view that asked had gone -- so it was never sent; see [SchoolMailRepository.loadPage]'s
     * `stillWanted`. Not a failure of anything: the page that asked simply lets it go.
     */
    class Abandoned : MailError("request abandoned before it was sent")
    /**
     * The marks that wait were not sent: they are no reason to log in while the last login's answer
     * is lost ([org.ntust.app.tigerduck.mail.imap.MailLogins]). They go with the next request's connection.
     */
    class LoginUnanswered(cause: Throwable? = null) : MailError("the last login went unanswered", cause)
    /**
     * The whole mail went to the SMTP server, whose reply never came: it may have been delivered,
     * and sending it again may deliver it twice. As the iPhone's `sendUnconfirmed`.
     */
    class SendUnconfirmed(cause: Throwable? = null) : MailError("send unconfirmed", cause)
}

object MailErrors {
    /**
     * How a mailbox server says "not now" rather than "wrong password": the RFC 5530
     * response codes, plus the few phrasings that can mean nothing else: "try again later"
     * and "temporary" (or "temporarily"), as on the iPhone (tigerduck-app#1162, #928).
     *
     * Deliberately narrow. Mail2000 answers a wrong password with a tagged NO and no
     * code (`LOGIN failure: permission denied`), and a marker that is merely *likely* to
     * mean "busy" is far more dangerous than one that is missing: "please try again" or
     * "busy" also appear in genuine rejections, and reading one of those as a busy server
     * would keep re-sending a password the server has already rejected -- the §7.4 harm.
     * Anything unrecognized therefore stays [MailError.AuthFailed], which stops the retries.
     */
    private val BUSY_MARKERS = listOf(
        "[unavailable]", "[limit]", "[inuse]", "[serverbug]",
        "too many connections", "connection limit", "try again later", "temporar",
    )

    private fun looksBusy(message: String?): Boolean {
        val text = message?.lowercase() ?: return false
        return BUSY_MARKERS.any { it in text }
    }

    /**
     * Throws rather than returns for a [CancellationException]: a cancelled coroutine is not a
     * mail failure and there is no [MailError] that honestly describes one. Every caller here
     * routes `Exception` through this ([SessionHolder], `AngusMailSessionFactory.open`,
     * `AngusMailTransport.send`, `MailAccount.signIn`, `MailChecker`), so without this one of
     * them would eventually turn a cancellation into [MailError.Protocol] -- a failure recorded
     * against a check or a sign-in that was merely called off.
     */
    fun classify(t: Throwable): MailError {
        if (t is MailError) return t
        if (t is CancellationException) throw t
        val seen = HashSet<Throwable>()
        var current: Throwable? = t
        while (current != null && seen.add(current)) {
            when (current) {
                // A refused connection is reported as an authentication failure too
                // (`NO [UNAVAILABLE] Too many connections`). Spec §12.3 keeps the two
                // apart: a busy server is retried next round, a rejected password
                // cancels every background check and asks the user to sign in again.
                // Only this exception's own message is inspected -- that is where the
                // server's tagged NO text lands, and a wrapper's wording must never
                // turn a genuinely rejected password into "just busy". Unrecognized
                // wording fails closed, as AuthFailed.
                is AuthenticationFailedException ->
                    return if (looksBusy(current.message)) MailError.ServerBusy(t) else MailError.AuthFailed(t)
                is SSLPeerUnverifiedException, is SSLHandshakeException,
                is CertificateException, is CertPathValidatorException -> return MailError.Certificate(t)
                is SearchException -> return MailError.SearchUnsupported(t)
                is UnknownHostException, is ConnectException, is SocketTimeoutException,
                is NoRouteToHostException, is SocketException,
                is FolderClosedException, is StoreClosedException -> return MailError.Network(t)
                // The mail's own bytes, which no retry mends, though both are an IOException. Nor
                // is the message looked at: it quotes the sender's text.
                is DecodingException, is UnsupportedEncodingException ->
                    return MailError.Protocol(current.message ?: current.javaClass.simpleName, t)
            }
            current = current.cause
        }
        val text = generateSequence(t) { it.cause }.take(8).mapNotNull { it.message }.joinToString(" ")
        return when {
            looksBusy(text) -> MailError.ServerBusy(t)
            t is IOException -> MailError.Network(t)
            else -> MailError.Protocol(t.message ?: t.javaClass.simpleName, t)
        }
    }

    /**
     * [classify] for the IMAP sign-in: a LOGIN the server answered BAD is its trouble with the
     * command, never a verdict on the password, and passes as a busy server (#928). A NO stays
     * [classify]'s: a wrong password unless it says busy.
     */
    fun classifyLogin(t: Throwable): MailError =
        if (t !is MailError && generateSequence(t) { it.cause }.take(MAX_CAUSES).any { it is BadCommandException }) {
            MailError.ServerBusy(t)
        } else {
            classify(t)
        }

    /**
     * An SMTP AUTH the server refused, by the reply [code] it ended on (Angus's last return code):
     * a 5xx is a wrong password (Mail2000 says `504 Authentication failed.`, not 535); a 4xx, or a
     * connection that dropped on the way (no reply, -1 or 0, or a failure while talking), is a busy
     * server, which neither asks the student nor flags the account. Anything else, such as no
     * mechanism the two share, is the server's set-up ([MailError.Protocol]), no password's (#928).
     */
    fun smtpAuthRefusal(e: AuthenticationFailedException, code: Int): MailError = when {
        code in SMTP_PERMANENT -> MailError.AuthFailed(e)
        code in SMTP_TRANSIENT || code <= 0 || e.cause != null -> MailError.ServerBusy(e)
        else -> MailError.Protocol(e.message ?: "SMTP AUTH refused", e)
    }

    private val SMTP_PERMANENT = 500..599
    private val SMTP_TRANSIENT = 400..499
    private const val MAX_CAUSES = 8
}
