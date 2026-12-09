package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.auth.PasswordSentFailure
import org.ntust.app.tigerduck.auth.SessionNotForThisBackend
import org.ntust.app.tigerduck.debug.DemoModeRefusedException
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
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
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
        // The session guard kept the token from a host it was not issued for: nothing went out.
        final(SessionNotForThisBackend())
    }

    @Test
    fun `Moodle's maintenance and an answer that cannot be read are not retried`() {
        final(MoodleWebserviceError.SiteMaintenance())
        final(MoodleWebserviceError.MalformedResponse("decode failed"))
        final(MoodleWebserviceError.WebserviceDisabled())
        final(NtustScoreError.ParseFailed())
        final(NtustScoreError.InvalidResponse())
        final(CourseServiceError.NoCourseData())
        final(UnreadableSyncAnswerException(JSONException("bad")))
        final(IllegalStateException("bug"))
    }

    @Test
    fun `a certificate or pin failure is never retried, however it is wrapped`() {
        final(SSLHandshakeException("handshake failed"))
        final(SSLPeerUnverifiedException("pins not met"))
        final(SSLHandshakeException("pins").apply { initCause(PinMismatchException(PinMismatch("school", "moodle2.ntust.edu.tw", emptyList(), emptyList(), emptySet()))) })
        final(MoodleWebserviceError.TransientNetwork("handshake").apply { initCause(SSLHandshakeException("handshake failed")) })
        final(SsoLoginError.NetworkError(SSLPeerUnverifiedException("hostname")))
        final(CourseServiceError.NetworkError(IOException("wrapped", CertificateException("expired"))))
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
}
