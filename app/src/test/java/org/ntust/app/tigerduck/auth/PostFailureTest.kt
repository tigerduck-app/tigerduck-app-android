package org.ntust.app.tigerduck.auth

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.PasswordNotSentException
import org.ntust.app.tigerduck.network.SsoFixtures
import org.ntust.app.tigerduck.network.SsoLoginError
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * What a failure once the stored password's POST began to go out counts as (#928): every one but a
 * cancellation, and the school's own refusal, which its caller counts. Only a failure the POST
 * itself met before its body went out ([PasswordNotSentException]) counts for nothing: where it
 * failed decides, never what it is.
 */
class PostFailureTest {

    private fun lost(error: Throwable) = assertTrue("$error should count as a lost answer", PostFailure.afterPost(error) is PostFailure.NoAnswer)
    private fun uncounted(error: Throwable) = assertNull("$error should count for nothing", PostFailure.afterPost(error))

    @Test
    fun `every failure once the password went out is a lost answer, whatever it is`() {
        lost(SsoLoginError.NetworkError(SocketTimeoutException("read timed out")))
        lost(SsoLoginError.NetworkError(SSLException("Connection reset by peer")))
        lost(SsoLoginError.NetworkError(ConnectException("refused on the way to SSO's answer")))
        lost(SsoLoginError.NetworkError(UnknownHostException("ssoam2.ntust.edu.tw")))
        lost(SsoLoginError.InvalidResponse())
        lost(SsoLoginError.HttpStatus(503))
        lost(MoodleWebserviceError.MalformedResponse("SSO sign-in redirect not followed"))
        lost(MoodleWebserviceError.SiteMaintenance())
        lost(IllegalStateException("bug"))
    }

    @Test
    fun `a failure of the POST before its body went out counts for nothing`() {
        uncounted(SsoLoginError.NetworkError(PasswordNotSentException(ConnectException("refused"))))
        uncounted(MoodleWebserviceError.TransientNetwork("dns").apply { initCause(PasswordNotSentException(UnknownHostException("x"))) })
        uncounted(PasswordNotSentException(SocketTimeoutException("connect timed out")))
    }

    @Test
    fun `a cancellation counts for nothing`() {
        uncounted(CancellationException("left the page"))
        uncounted(SsoLoginError.NetworkError(IOException("Canceled")))
    }

    @Test
    fun `the school's refusal is its caller's to count`() {
        uncounted(SsoLoginError.LoginFailed(SsoFixtures.WRONG_PASSWORD_LINE))
        uncounted(SsoLoginError.SignInNotAccepted(SsoFixtures.CAPTCHA_LINE))
        uncounted(MoodleWebserviceError.SsoLoginRejected(SsoFixtures.WRONG_PASSWORD_LINE))
        uncounted(MoodleWebserviceError.SignInNotAccepted(SsoFixtures.CAPTCHA_LINE))
    }

    @Test
    fun `a 4xx the form was answered with is a refusal, and a 429 or a 5xx keeps its Retry-After`() {
        assertEquals(PostFailure.NotAccepted, PostFailure.afterPost(MoodleWebserviceError.HttpStatus(400)))
        assertEquals(PostFailure.NotAccepted, PostFailure.afterPost(SsoLoginError.HttpStatus(403)))
        assertEquals(PostFailure.NoAnswer(retryAfterMs = 900_000L), PostFailure.afterPost(SsoLoginError.HttpStatus(429, 900_000L)))
        // A 5xx that says when to come back holds the next post as long too: later, never sooner.
        assertEquals(PostFailure.NoAnswer(retryAfterMs = 900_000L), PostFailure.afterPost(SsoLoginError.HttpStatus(503, 900_000L)))
        assertEquals(PostFailure.NoAnswer(), PostFailure.afterPost(MoodleWebserviceError.HttpStatus(408)))
    }
}
