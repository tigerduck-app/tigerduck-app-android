package org.ntust.app.tigerduck.weblogin

import android.content.Context
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.backendError
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A1 to A3 on the wire: a POST of `{"code"}` with the session, the code in the body and never in
 * the URL, and each refusal read as the backend's code. A fake backend answers; nothing leaves the JVM.
 */
class WebPairingClientTest {
    private class Answer(val code: Int, val body: String = "")

    private val code = WebLoginCode("aB3_-xYz09QwErTyUiOpAsDfGhJkLzXcVbNm1234567")
    private val sent = CopyOnWriteArrayList<Request>()
    private val bodies = CopyOnWriteArrayList<String>()
    private val answers = ConcurrentLinkedQueue<Answer>()
    private val backend = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            sent += request
            bodies += Buffer().also { request.body?.writeTo(it) }.readUtf8()
            val answer = answers.poll() ?: Answer(500)
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(answer.code)
                .message("")
                .body(answer.body.toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private lateinit var manager: AuthTokenManager

    private val client: WebPairingClient = run {
        val context = JvmContext()
        val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
        // Never the real backend, even past the fake one.
        assertTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-web-pairing-test", Context.MODE_PRIVATE))
        tokens.save("access", "refresh", Long.MAX_VALUE)
        manager = AuthTokenManager(tokens, backend, prefs, "device-1").apply {
            // Stands in for AuthService's, which sends the stored account through login().
            signInWithStoredAccount = { signIn ->
                login("B00000000", "moodle", moodlePrivateToken = null, signIn = signIn)
                AuthTokenManager.SignInAttempt.SIGNED_IN
            }
        }
        WebPairingClient(manager, prefs, backend)
    }

    private val answer = """{"confirmation_number": "0420", "client": {"browser": "Chrome", "os": "macOS",
        "city": "Taipei", "region": "Taipei City", "country": "TW", "network": "127.0.0.0/24",
        "latitude": 25.0, "longitude": 121.5}, "created_at": "2026-11-29T08:00:00+00:00",
        "expires_at": "2026-11-29T08:02:00+00:00", "expires_in": 120}"""

    @Test
    fun `each route posts the code in its body, with the session, at the API the app speaks`() = runTest {
        answers += Answer(200, answer)
        answers += Answer(200, answer)
        answers += Answer(204)

        assertEquals("0420", client.inspect(code, testSignIn()).confirmationNumber)
        client.approve(code, testSignIn())
        client.deny(code, testSignIn())

        assertEquals(
            listOf("/v4/web-pairings/inspect", "/v4/web-pairings/approve", "/v4/web-pairings/deny"),
            sent.map { it.url.encodedPath },
        )
        for ((request, body) in sent.zip(bodies)) {
            assertEquals("POST", request.method)
            assertEquals("Bearer access", request.header("Authorization"))
            assertEquals(code.value, JSONObject(body).getString("code"))
            assertFalse(request.url.toString().contains(code.value))
        }
    }

    @Test
    fun `a refusal carries the backend's status and code`() = runTest {
        answers += Answer(409, """{"error": "pairing_expired", "message": "This pairing has expired."}""")
        try {
            client.approve(code, testSignIn())
            fail("expected a refusal")
        } catch (e: Exception) {
            assertEquals(BackendError(409, "pairing_expired"), e.backendError())
            assertFalse(e.message.orEmpty().contains(code.value))
        }
    }

    @Test
    fun `a refused session signs in again once, and the same request goes again under it`() = runTest {
        answers += Answer(401, """{"error": "session_revoked", "message": "Signed out."}""")
        answers += Answer(200, """{"access_token": "access-2", "refresh_token": "refresh-2", "expires_in": 900, "device_id": "d"}""")
        answers += Answer(200, answer)

        // The account's own sign-in, as the page reads it: a sign-in again is only ever its.
        @OptIn(StartsAccountWork::class)
        val signIn = manager.session.current
        assertEquals("0420", client.approve(code, signIn).confirmationNumber)

        assertEquals(
            listOf("/v4/web-pairings/approve", "/v4/auth/login", "/v4/web-pairings/approve"),
            sent.map { it.url.encodedPath },
        )
        assertEquals("Bearer access-2", sent.last().header("Authorization"))
    }

    @Test
    fun `an answer that is no pairing is refused`() = runTest {
        answers += Answer(200, "<html>proxy</html>")
        try {
            client.inspect(code, testSignIn())
            fail("expected a refusal")
        } catch (_: WebPairingFormatException) {
        }
    }

    @Test
    fun `nothing is sent under a sign-in that has ended`() = runTest {
        val series = SignInSeries()
        val ended = series.current
        series.end()
        try {
            client.inspect(code, ended)
            fail("expected no session")
        } catch (_: NotSignedInException) {
        }
        assertTrue(sent.isEmpty())
    }
}
