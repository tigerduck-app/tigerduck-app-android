package org.ntust.app.tigerduck.mail

import jakarta.mail.AuthenticationFailedException
import jakarta.mail.MessagingException
import jakarta.mail.search.SearchException
import kotlinx.coroutines.CancellationException
import org.eclipse.angus.mail.iap.BadCommandException
import org.eclipse.angus.mail.util.DecodingException
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.UnsupportedEncodingException
import java.net.ConnectException
import javax.net.ssl.SSLHandshakeException

class MailErrorsTest {
    @Test
    fun `exceptions map to the error the UI shows`() {
        assertTrue(MailErrors.classify(AuthenticationFailedException("no")) is MailError.AuthFailed)
        assertTrue(MailErrors.classify(MessagingException("x", SSLHandshakeException("Pin verification failed"))) is MailError.Certificate)
        assertTrue(MailErrors.classify(MessagingException("x", ConnectException("refused"))) is MailError.Network)
        assertTrue(MailErrors.classify(MessagingException("NO Too many connections")) is MailError.ServerBusy)
        assertTrue(MailErrors.classify(SearchException("BADCHARSET")) is MailError.SearchUnsupported)
        assertTrue(MailErrors.classify(IllegalStateException("odd")) is MailError.Protocol)
        // An IOException as a lost connection is, but the mail's own bytes, whatever they say.
        assertTrue(MailErrors.classify(DecodingException("recent characters were: \"temporar\"")) is MailError.Protocol)
        assertTrue(MailErrors.classify(UnsupportedEncodingException("x-made-up")) is MailError.Protocol)
        val already = MailError.Network()
        assertTrue(MailErrors.classify(already) === already)
    }

    /**
     * There is no [MailError] that honestly describes a cancelled coroutine, and every caller of
     * [MailErrors.classify] routes plain `Exception` through it -- so without this a cancellation
     * would come back as [MailError.Protocol] and be recorded as a failure of a check or a
     * sign-in that was merely called off.
     */
    @Test
    fun `a cancellation is rethrown, never classified as a mail failure`() {
        val cancelled = CancellationException("called off")
        val thrown = runCatching { MailErrors.classify(cancelled) }.exceptionOrNull()
        assertSame(cancelled, thrown)
    }

    @Test
    fun `a full mailbox server is busy, not a rejected password`() {
        // Spec §12.3 keeps them apart: a busy server is retried next round, while a rejected
        // password cancels every background check and asks the user to sign in again. Mail2000
        // reports both as an authentication failure, so only the RFC 5530 response codes and
        // two unambiguous phrasings count as busy.
        val busy = listOf(
            "NO [UNAVAILABLE] Too many connections",
            "NO [LIMIT] maximum number of connections reached",
            "NO [INUSE] mailbox is in use, try again later",
            "NO too many connections from this address",
            "NO connection limit reached for this user",
        )
        busy.forEach { reply ->
            assertTrue(reply, MailErrors.classify(AuthenticationFailedException(reply)) is MailError.ServerBusy)
        }
        // The same list is what the generic fallback uses for a non-Authentication failure.
        assertTrue(MailErrors.classify(MessagingException("NO Too many connections")) is MailError.ServerBusy)
    }

    @Test
    fun `an ordinary rejection stays a rejected password`() {
        // Fail closed: the server's exact wording is unverified, so anything that is not an
        // unambiguous busy reply must keep stopping the retries -- including the ones that only
        // *sound* like "not now". "Please try again" is what a rejection says as well.
        listOf(
            "",
            "LOGIN failed",
            "LOGIN failed, please try again",
            "NO Authentication failed",
            "NO mailbox busy",
            "invalid credentials",
            "NO maximum login attempts exceeded",
        ).forEach { reply ->
            assertTrue(reply, MailErrors.classify(AuthenticationFailedException(reply)) is MailError.AuthFailed)
        }
        // A wrapper's wording must not turn a rejected password into "just busy" either.
        val wrapped = MessagingException("connect failed; try again", AuthenticationFailedException("LOGIN failed"))
        assertTrue(MailErrors.classify(wrapped) is MailError.AuthFailed)
    }

    /**
     * NTUST's Mail2000 answers IMAP LOGIN with a tagged NO and no response code for a wrong
     * password (tigerduck-app-android#928, captured 2026-12-16): that stays a wrong password. One
     * that says the server is busy or the failure temporary is not, as on the iPhone (#1162).
     */
    @Test
    fun `a LOGIN refusal that says busy, try again later or temporary is no wrong password`() {
        assertTrue(MailErrors.classify(AuthenticationFailedException("LOGIN failure: permission denied")) is MailError.AuthFailed)
        listOf(
            "NO [SERVERBUG] internal error",
            "NO Temporary authentication failure",
            "NO Authentication backend unavailable, try again later",
            "NO [UNAVAILABLE] temporarily unavailable",
        ).forEach { reply ->
            assertTrue(reply, MailErrors.classify(AuthenticationFailedException(reply)) is MailError.ServerBusy)
        }
    }

    /** A BAD to LOGIN is the server's trouble with the command, not a verdict on the password. */
    @Test
    fun `a LOGIN answered BAD is a busy server, not a wrong password`() {
        val bad = MessagingException("A1 BAD command unrecognized", BadCommandException("A1 BAD command unrecognized"))

        assertTrue(MailErrors.classifyLogin(bad) is MailError.ServerBusy)
        assertTrue(MailErrors.classifyLogin(AuthenticationFailedException("LOGIN failure: permission denied")) is MailError.AuthFailed)
    }
}
