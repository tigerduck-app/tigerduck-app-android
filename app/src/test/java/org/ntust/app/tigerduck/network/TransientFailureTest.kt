package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.auth.PasswordSentFailure
import org.ntust.app.tigerduck.auth.SessionNotForThisBackend
import org.ntust.app.tigerduck.debug.DemoModeRefusedException
import org.ntust.app.tigerduck.emptyclassroom.ClassroomUsageError
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.push.PushApiException
import org.ntust.app.tigerduck.push.UnreadableSyncAnswerException
import org.ntust.app.tigerduck.shared.tls.PinMismatch
import org.ntust.app.tigerduck.shared.tls.PinMismatchException
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.SimulatedHttpFailure
import okhttp3.internal.http2.ErrorCode
import okhttp3.internal.http2.StreamResetException
import org.json.JSONException
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * Which failures a request is asked again for (#882): only those a moment can fix. Anything the
 * server or the school answered on purpose turns red at once, and a refused sign-in above all,
 * since asking again would send the stored password or token to the school again.
 */
class TransientFailureTest {

    private fun transient(error: Throwable) = assertTrue("$error should be retried", isTransientFailure(error))
    private fun final(error: Throwable) = assertFalse("$error should not be retried", isTransientFailure(error))

    @Test
    fun `a timeout, a lookup that failed, an unreachable host and a dropped connection are retried`() {
        transient(SocketTimeoutException("timeout"))
        transient(UnknownHostException("moodle2.ntust.edu.tw"))
        transient(ConnectException("refused"))
        transient(NoRouteToHostException("no route"))
        transient(SocketException("Connection reset"))
        transient(EOFException("\n not found: limit=0"))
        transient(IOException("unexpected end of stream on moodle2.ntust.edu.tw", EOFException()))
        transient(ProtocolException("unexpected status line"))
    }

    @Test
    fun `an HTTP 2 stream reset is a dropped connection, unless it may be our own cancel`() {
        transient(StreamResetException(ErrorCode.REFUSED_STREAM))
        transient(StreamResetException(ErrorCode.INTERNAL_ERROR))
        transient(StreamResetException(ErrorCode.PROTOCOL_ERROR))
        final(StreamResetException(ErrorCode.CANCEL))
    }

    @Test
    fun `a failure after the stored password went out is final, however it is wrapped`() {
        final(PasswordSentFailure(SocketTimeoutException("the answer never came")))
        final(SsoLoginError.NetworkError(PasswordSentFailure(SocketTimeoutException("timeout"))))
        final(CourseServiceError.NetworkError(PasswordSentFailure(ConnectException("refused"))))
    }

    @Test
    fun `an IOException is retried for what it is, not for being one`() {
        // OkHttp's own when a call is cancelled, and anything else naming no transport failure.
        final(IOException("Canceled"))
        final(IOException("refused before anything went out"))
        // Moodle's sign-in keeps what failed underneath, and is judged by it.
        final(MoodleWebserviceError.TransientNetwork("io error"))
        final(MoodleWebserviceError.TransientNetwork("io error").apply { initCause(IOException("Canceled")) })
    }

    @Test
    fun `Moodle's network failure and its 5xx are retried`() {
        transient(MoodleWebserviceError.TransientNetwork("timeout").apply { initCause(SocketTimeoutException("timeout")) })
        transient(MoodleWebserviceError.HttpStatus(500))
        transient(MoodleWebserviceError.HttpStatus(502))
        transient(MoodleWebserviceError.HttpStatus(503))
    }

    @Test
    fun `the backend's 5xx is retried`() {
        transient(BackendException(BackendError(503, null), "sync/full failed"))
        transient(PushApiException("sync/full failed: HTTP 500", 500))
    }

    @Test
    fun `SSO and course selection failures that wrap a network error are retried`() {
        transient(SsoLoginError.NetworkError(SocketTimeoutException("timeout")))
        transient(CourseServiceError.NetworkError(ConnectException("refused")))
    }

    @Test
    fun `a 4xx from any server turns red at once`() {
        final(MoodleWebserviceError.HttpStatus(401))
        final(MoodleWebserviceError.HttpStatus(403))
        final(MoodleWebserviceError.HttpStatus(404))
        final(BackendException(BackendError(401, null), "sync/full failed"))
        final(BackendException(BackendError(403, "device_secret_invalid"), "refused"))
        final(PushApiException("sync/full failed: HTTP 401", 401))
        final(PushApiException("no status"))
    }

    @Test
    fun `rejected credentials, an expired session and a sign-in the user must finish are never retried`() {
        final(MoodleWebserviceError.InvalidCredentials())
        final(MoodleWebserviceError.InvalidToken())
        final(MoodleWebserviceError.AccessDenied())
        final(MoodleWebserviceError.MissingStoredCredentials())
        final(MoodleWebserviceError.SsoLoginRejected("wrong password"))
        final(MoodleWebserviceError.SsoLoginFormUnavailable("locked"))
        final(SsoLoginError.LoginFailed("wrong password"))
        final(SsoLoginError.SignInNotAccepted("captcha"))
        final(SsoLoginError.SignInWaiting())
        final(MoodleWebserviceError.SignInNotAccepted("captcha"))
        final(MoodleWebserviceError.SignInWaiting())
        final(SsoLoginError.LoginFormNotFound())
        final(SsoLoginError.InteractiveLoginRequired())
        final(SsoLoginError.SessionMissing())
        final(SsoLoginError.AccountChanged())
        final(CourseServiceError.NotAuthenticated())
        final(CourseServiceError.RedirectedToSSO())
        final(NtustScoreError.NotAuthenticated())
        final(NtustScoreError.RedirectedToSSO())
        final(AuthTokenManager.AuthException("login failed: 503", 503))
        final(NotSignedInException())
        // Its renewal got no answer: asked again at once, the renewal is still paused.
        final(NotSignedInException(ConnectException("Failed to connect")))
        final(NotSignedInException(UnknownHostException("Unable to resolve host")))
        // The session guard kept the token from a host it was not issued for: nothing went out.
        final(SessionNotForThisBackend())
    }

    @Test
    fun `Moodle's maintenance, an answer Moodle sent on purpose and a bug are not retried`() {
        final(MoodleWebserviceError.SiteMaintenance())
        final(MoodleWebserviceError.MalformedResponse("decode failed"))
        final(MoodleWebserviceError.WebserviceDisabled())
        final(NtustScoreError.InvalidResponse())
        final(NtustScoreError.InvalidResponse(404))
        final(CourseServiceError.NoCourseData())
        final(IllegalStateException("bug"))
    }

    /** A maintenance page, a captive portal, a page cut off: temporarily unavailable (#928). */
    @Test
    fun `a 200 the app cannot read is retried, however it is wrapped`() {
        transient(UnreadableAnswerException("Moodle answered a page"))
        transient(MoodleWebserviceError.TransientNetwork("page").apply { initCause(UnreadableAnswerException("page")) })
        transient(SsoLoginError.NetworkError(UnreadableAnswerException("page")))
        transient(NtustScoreError.ParseFailed())
        transient(UnreadableSyncAnswerException(JSONException("bad")))
    }

    /** The status first: a 5xx, a 408 or a 429 says "not now", whatever the body (#928). */
    @Test
    fun `a request timeout and too many requests are retried, from any server`() {
        listOf(408, 429, 500, 503).forEach { code ->
            transient(MoodleWebserviceError.HttpStatus(code))
            transient(SsoLoginError.HttpStatus(code))
            transient(BackendException(BackendError(code, null), "refused"))
            transient(PushApiException("HTTP $code", code))
            transient(NtustScoreError.InvalidResponse(code))
            transient(SimulatedHttpFailure(code, ServerKind.MOODLE))
        }
        final(SsoLoginError.HttpStatus(400))
        final(SsoLoginError.HttpStatus(404))
    }

    @Test
    fun `the Retry-After of a status that says not now is read from the failure, and nothing else's`() {
        assertEquals(30_000L, retryAfterMs(MoodleWebserviceError.HttpStatus(429, retryAfterMs = 30_000L)))
        assertEquals(2_000L, retryAfterMs(SsoLoginError.HttpStatus(429, retryAfterMs = 2_000L)))
        assertEquals(5_000L, retryAfterMs(BackendException(BackendError(429, null, retryAfterMs = 5_000L), "slow down")))
        assertNull(retryAfterMs(MoodleWebserviceError.HttpStatus(429)))
        assertNull(retryAfterMs(SocketTimeoutException("timeout")))
        // The score page and the sync carry theirs too.
        assertEquals(60_000L, retryAfterMs(NtustScoreError.InvalidResponse(429, retryAfterMs = 60_000L)))
        assertEquals(60_000L, retryAfterMs(PushApiException("sync/full failed: HTTP 429", 429, retryAfterMs = 60_000L)))
        // A 5xx and a 408 as a 429, from every server (#928).
        for (code in listOf(500, 503, 408)) {
            for (error in listOf(
                MoodleWebserviceError.HttpStatus(code, 60_000L), SsoLoginError.HttpStatus(code, 60_000L),
                BackendException(BackendError(code, null, 60_000L), "away"), PushApiException("away", code, 60_000L),
                NtustScoreError.InvalidResponse(code, 60_000L), CourseServiceError.HttpStatus(code, 60_000L),
                NtustPortalError.InvalidResponse(code, 60_000L), ClassroomUsageError.ServerError(code, 60_000L),
            )) assertEquals("$error", 60_000L, retryAfterMs(error))
        }
        assertEquals(60_000L, retryAfterMs(org.ntust.app.tigerduck.evaluation.CourseEvaluationError.ServerError(60_000L)))
        assertNull("no status to come back to", retryAfterMs(SsoLoginError.HttpStatus(403, 60_000L)))
    }

    /** OkHttp's own when a call is cancelled under it: no failure, as a coroutine's cancellation. */
    @Test
    fun `a call cancelled underneath is a cancellation, however it is wrapped`() {
        assertTrue(isCancellation(IOException("Canceled")))
        assertTrue(isCancellation(CancellationException("left the page")))
        assertTrue(isCancellation(SsoLoginError.NetworkError(IOException("Canceled"))))
        assertTrue(isCancellation(MoodleWebserviceError.TransientNetwork("io").apply { initCause(IOException("Canceled")) }))
        assertFalse(isCancellation(SocketTimeoutException("Canceled")))
        assertFalse(isCancellation(IOException("Connection reset")))
        assertFalse(isCancellation(SsoLoginError.LoginFailed("Canceled")))
    }

    @Test
    fun `a POST that failed before its body went out says so, however it is wrapped`() {
        assertTrue(passwordNeverLeft(PasswordNotSentException(ConnectException("refused"))))
        assertTrue(passwordNeverLeft(SsoLoginError.NetworkError(PasswordNotSentException(UnknownHostException("x")))))
        assertTrue(passwordNeverLeft(MoodleWebserviceError.TransientNetwork("io").apply { initCause(PasswordNotSentException(NoRouteToHostException("no route"))) }))
        assertFalse(passwordNeverLeft(SsoLoginError.NetworkError(ConnectException("refused after the POST"))))
        assertFalse(passwordNeverLeft(SocketException("Connection reset")))
        // Retried as what it wraps: nothing went out.
        assertTrue(isTransientFailure(SsoLoginError.NetworkError(PasswordNotSentException(ConnectException("refused")))))
    }

    @Test
    fun `a certificate or pin failure is never retried, however it is wrapped`() {
        final(SSLHandshakeException("handshake failed"))
        final(SSLPeerUnverifiedException("pins not met"))
        final(SSLHandshakeException("pins").apply { initCause(PinMismatchException(PinMismatch("school", "moodle2.ntust.edu.tw", emptyList(), emptyList(), emptySet()))) })
        final(MoodleWebserviceError.TransientNetwork("handshake").apply { initCause(SSLHandshakeException("handshake failed")) })
        final(SsoLoginError.NetworkError(SSLPeerUnverifiedException("hostname")))
        final(CourseServiceError.NetworkError(IOException("wrapped", CertificateException("expired"))))
        // A connection dropped under TLS reads as offline (isOffline), yet is never retried either.
        final(SSLException("Read error", SocketException("Connection reset by peer")))
    }

    @Test
    fun `a cancellation is no failure, and the demo's refusal is final`() {
        final(CancellationException("left the page"))
        final(DemoModeRefusedException("moodle2.ntust.edu.tw"))
        final(MoodleWebserviceError.TransientNetwork("demo").apply { initCause(DemoModeRefusedException("moodle2.ntust.edu.tw")) })
    }

    @Test
    fun `the debug simulator's failures follow the same rules`() {
        transient(SimulatedHttpFailure(500, ServerKind.MOODLE))
        final(SimulatedHttpFailure(401, ServerKind.MOODLE))
        final(SimulatedHttpFailure(403, ServerKind.SCORE_SYSTEM))
    }

    private fun offline(error: Throwable) = assertTrue("$error should read as offline", isOffline(error))
    private fun answered(error: Throwable) = assertFalse("$error should read as the server's answer", isOffline(error))

    /** iOS TransientRetry.connectivityCodes: timed out, no host, no connection, a connection lost. */
    @Test
    fun `a request that never reached the server, or lost it, is offline`() {
        offline(SocketTimeoutException("timeout"))
        // OkHttp's call timeout.
        offline(InterruptedIOException("timeout"))
        offline(UnknownHostException("Unable to resolve host"))
        offline(ConnectException("Failed to connect"))
        offline(NoRouteToHostException("no route"))
        offline(SocketException("Connection reset"))
        offline(IOException("unexpected end of stream on backend", EOFException()))
        offline(StreamResetException(ErrorCode.REFUSED_STREAM))
        offline(SsoLoginError.NetworkError(SocketTimeoutException("timeout")))
        // The network failed, whatever the sign-in it failed for may do about it.
        offline(PasswordSentFailure(SocketTimeoutException("the answer never came")))
        // No header, as the session's renewal never reached the backend.
        offline(NotSignedInException(ConnectException("Failed to connect")))
        offline(NotSignedInException(UnknownHostException("Unable to resolve host")))
        offline(NotSignedInException(SocketTimeoutException("timeout")))
    }

    @Test
    fun `any answer is the server's, whatever its status, and so is a failure of the app's own`() {
        answered(BackendException(BackendError(400, "bad_request"), "pen pal switches failed: HTTP 400"))
        answered(BackendException(BackendError(401, "session_revoked"), "pen pal end failed: HTTP 401"))
        // "Not now" is still an answer: asked again, but not the network's.
        answered(BackendException(BackendError(503, null), "pen pal end failed: HTTP 503"))
        answered(PushApiException("sync/full failed: HTTP 500", 500))
        answered(UnreadableAnswerException("a captive portal's page"))
        // No header, and no transport failure under it: a renewal the backend refused, or a sign-out.
        answered(NotSignedInException())
        answered(IOException("pen pals: the class table list could not be saved"))
        answered(IllegalArgumentException("not a pen pal or code id"))
    }

    /**
     * Android's TLS stack reports a reset or a broken pipe on a TLS connection as an SSLException,
     * read by the socket failure under it, never by its message.
     */
    @Test
    fun `a connection dropped under TLS is offline, however it is wrapped`() {
        offline(SSLException("Read error", SocketException("Connection reset by peer")))
        offline(SSLException("Write error", SocketException("Broken pipe")))
        offline(SSLException("closed", EOFException()))
        offline(SSLHandshakeException("reset").apply { initCause(SocketException("Connection reset")) })
        offline(IOException("wrapped", SSLException("Read error", SocketException("Connection reset by peer"))))
        offline(SsoLoginError.NetworkError(SSLException("Read error", SocketException("Connection reset by peer"))))
    }

    @Test
    fun `a certificate or pin failure, other TLS failures and a cancellation are not offline, however they are wrapped`() {
        answered(SSLHandshakeException("handshake failed"))
        // Its message may say the connection was reset; only a socket failure under it says so.
        answered(SSLException("Read error: Connection reset by peer"))
        answered(SsoLoginError.NetworkError(SSLPeerUnverifiedException("pins not met")))
        answered(SSLPeerUnverifiedException("hostname").apply { initCause(SocketException("Connection reset")) })
        answered(SSLHandshakeException("untrusted").apply { initCause(CertificateException("Trust anchor not found", SocketException("reset"))) })
        answered(SSLHandshakeException("pins").apply { initCause(PinMismatchException(PinMismatch("school", "moodle2.ntust.edu.tw", emptyList(), emptyList(), emptySet()))) })
        answered(IOException("Canceled"))
        answered(StreamResetException(ErrorCode.CANCEL))
        answered(CancellationException("left the page"))
    }

    /** The school's HTML pages answering 5xx are the server's trouble, whatever their body (#884). */
    @Test
    fun `a 5xx from a school page is retried, and what the page says is not`() {
        for (code in listOf(500, 503, 408, 429)) {
            transient(CourseServiceError.HttpStatus(code))
            transient(NtustPortalError.InvalidResponse(code))
            transient(ClassroomUsageError.ServerError(code))
        }
        final(CourseServiceError.HttpStatus(404))
        final(NtustPortalError.InvalidResponse(403))
        final(NtustPortalError.InvalidResponse())
        final(CourseServiceError.NoCourseData())
        final(CourseServiceError.RedirectedToSSO())
        final(NtustPortalError.ParseFailed())
        final(NtustPortalError.RedirectedToSSO())
        final(ClassroomUsageError.Unreadable())
        final(ClassroomUsageError.NotSignedIn())
        final(ClassroomUsageError.SignedOut())
        assertEquals(4_000L, retryAfterMs(CourseServiceError.HttpStatus(429, 4_000L)))
        assertEquals(4_000L, retryAfterMs(NtustPortalError.InvalidResponse(429, 4_000L)))
        assertEquals(4_000L, retryAfterMs(ClassroomUsageError.ServerError(429, 4_000L)))
    }

    /** Mail (#883): only a server that could not be reached or was lost, a drop under TLS included. */
    @Test
    fun `a lost mail server is retried, and any answer of it is not`() {
        transient(MailError.Network())
        transient(MailError.Network(SSLException("Connection reset").apply { initCause(SocketException("Connection reset")) }))
        final(PasswordSentFailure(MailError.Network()))
        final(MailError.AuthFailed(SocketTimeoutException("timeout")))
        final(MailError.ServerBusy(SocketTimeoutException("timeout")))
        final(MailError.Certificate(SocketException("reset")))
        final(MailError.Protocol("NO", SocketException("reset")))
        final(MailError.FolderChanged())
        final(MailError.Abandoned())
        final(MailError.DemoMode())
        final(MailError.SendUnconfirmed(SocketTimeoutException("timeout")))
    }
}
