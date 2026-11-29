package org.ntust.app.tigerduck.weblogin

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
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
import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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
    /** No route to the backend: every request fails before it is sent, as with the radio off. */
    @Volatile
    private var offline = false

    /** Holds A1's answer until it is let go, as a slow backend would, and sends [heldBody] then. */
    @Volatile
    private var held: CountDownLatch? = null
    private val heldBody = TrackedBody(
        """{"confirmation_number": "0420", "client": {}, "expires_in": 120}""",
    )

    private val backend = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            if (offline) throw UnknownHostException("offline")
            sent += request
            bodies += Buffer().also { request.body?.writeTo(it) }.readUtf8()
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("")
            val gate = held?.takeIf { request.url.encodedPath.endsWith("/inspect") }
            if (gate != null) {
                gate.await()
                response.code(200).body(heldBody).build()
            } else {
                val answer = answers.poll() ?: Answer(500)
                response.code(answer.code).body(answer.body.toResponseBody("application/json".toMediaType())).build()
            }
        }
        .build()

    /** A body that says when it is closed, which is when its connection goes back to the pool, and where it was read. */
    private class TrackedBody(private val text: String) : ResponseBody() {
        val closed = CountDownLatch(1)

        @Volatile
        var readOn: String? = null
        private val source by lazy {
            readOn = Thread.currentThread().name
            Buffer().writeUtf8(text)
        }

        override fun contentType() = "application/json".toMediaType()

        override fun contentLength() = -1L

        override fun source() = source

        override fun close() {
            closed.countDown()
            super.close()
        }
    }

    private lateinit var tokens: V3TokenStore

    private lateinit var manager: AuthTokenManager

    private val client: WebPairingClient = run {
        val context = JvmContext()
        val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
        // Never the real backend, even past the fake one.
        assertTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-web-pairing-test", Context.MODE_PRIVATE))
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
    fun `offline with an access token past its time, the session cannot be had now, which is no sign-out`() = runTest {
        // A stored session whose access token has run out: the header takes a refresh first.
        tokens.save("access", "refresh", 0L)
        offline = true

        @OptIn(StartsAccountWork::class)
        val signIn = manager.session.current
        // Both now and during the pause that follows the failed refresh.
        repeat(2) {
            try {
                client.inspect(code, signIn)
                fail("expected no connection")
            } catch (e: NotSignedInException) {
                fail("signed in, only offline: $e")
            } catch (_: IOException) {
            }
        }
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `a call called off while it is out closes its answer, so its connection goes back`() = runBlocking {
        held = CountDownLatch(1)
        val call = launch(Dispatchers.IO) { client.inspect(code, testSignIn()) }
        withTimeout(5_000) { while (sent.none { it.url.encodedPath.endsWith("/inspect") }) delay(10) }

        call.cancel()
        held!!.countDown()

        assertTrue(heldBody.closed.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun `the answer is read off the caller's thread, which is the page's main thread`() = runBlocking {
        held = CountDownLatch(0)
        val caller = Executors.newSingleThreadExecutor { Thread(it, "page-main") }.asCoroutineDispatcher()
        try {
            withContext(caller) { client.inspect(code, testSignIn()) }
        } finally {
            caller.close()
        }
        // The debug agent adds the coroutine's name to the thread's: " @coroutine#1".
        val readOn = heldBody.readOn
        assertTrue("read on $readOn", readOn != null && !readOn.startsWith("page-main"))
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
