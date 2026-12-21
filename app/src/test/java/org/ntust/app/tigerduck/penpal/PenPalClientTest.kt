package org.ntust.app.tigerduck.penpal

import android.content.Context
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.network.isOffline
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList

/**
 * [PenPalClient] against a fake backend that answers as an interceptor, as iOS's
 * `PenPalClientTests`: each route's method and path, the code only in bodies, the list's ETag,
 * and each refusal by its name. Nothing leaves the JVM.
 */
class PenPalClientTest {

    /** What the fake backend answers, or [fails] with, as a request that never reached it. */
    private class Answer(val code: Int, val body: String = "", val etag: String? = null, val fails: IOException? = null)

    private val pairing = "0b6f2b0e-52c7-4b0c-9e0f-6a1f4c1d2e3f"
    private val codeId = "5d1c9a62-3b0e-4f4a-8a51-7c2d9e0f1a2b"
    private val code = "7K2M9XQ4T8RWN6C3HVPJ5YDA0B"

    private val sent = CopyOnWriteArrayList<Request>()
    private val bodies = CopyOnWriteArrayList<String>()
    private val answers = ConcurrentLinkedQueue<Answer>()
    private val backend = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            sent += request
            bodies += request.body?.let { body -> Buffer().also(body::writeTo).readUtf8() }.orEmpty()
            val answer = answers.poll() ?: Answer(500)
            answer.fails?.let { throw it }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(answer.code)
                .message("")
                .apply { answer.etag?.let { header("ETag", it) } }
                .body(answer.body.toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private var relogins = 0
    private var reloginSucceeds = false

    private val client: PenPalClient = run {
        val context = JvmContext()
        val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/api" }
        // Never the real backend, even past the fake one.
        assertTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-pen-pal-test", Context.MODE_PRIVATE))
        tokens.save("access", "refresh", Long.MAX_VALUE)
        PenPalClient(backend, prefs, AuthTokenManager(tokens, backend, prefs, "device-1")) {
            relogins++
            reloginSucceeds
        }
    }

    private fun penPal(extra: String = "") = """
        {"id": "$pairing", "student_id": "B11234568", "name": "王小明", "paired_at": "2026-12-09T01:45:00+00:00",
         "allows_me": {"live_class_table": true, "clubs": false, "assignments": false},
         "i_allow": {"live_class_table": true, "clubs": true, "assignments": false}$extra}
    """.trimIndent()

    private val state = """{"status": "asked", "expires_at": "2026-12-09T01:55:00+00:00", "student": null, "pen_pal": null}"""

    /** The request's method and its path under the base. */
    private fun Request.route() = "$method ${url.encodedPath.removePrefix("/api/")}"

    @Test
    fun `each route goes by its method and path, an id in lower case`() = runTest {
        val upper = pairing.uppercase()
        val upperCode = codeId.uppercase()
        val signIn = testSignIn()
        answers += Answer(200, """{"pen_pals": [], "version": "v1"}""")
        answers += Answer(200, """{"terms": [], "version": "a1"}""")
        answers += Answer(200, """{"clubs": [], "version": "b1"}""")
        answers += Answer(200, """{"assignments": [], "version": "c1"}""")
        answers += Answer(200, penPal())
        answers += Answer(204)
        answers += Answer(201, """{"id": "$codeId", "code": "$code", "link": "L", "expires_at": "2026-12-09T01:55:00+00:00"}""")
        answers += Answer(200, state)
        answers += Answer(200, penPal())
        answers += Answer(204)

        client.list(null, signIn)
        client.classTable(upper, signIn)
        client.clubs(upper, signIn)
        client.assignments(upper, signIn)
        client.allow(PenPalAllowChange(clubs = true), upper, signIn)
        client.end(upper, signIn)
        assertEquals(codeId, client.issueCode(signIn).id)
        client.code(upperCode, signIn)
        client.accept(upperCode, signIn)
        client.takeBack(upperCode, signIn)

        assertEquals(
            listOf(
                "GET pen-pals",
                "GET pen-pals/$pairing/class-table",
                "GET pen-pals/$pairing/clubs",
                "GET pen-pals/$pairing/assignments",
                "PATCH pen-pals/$pairing",
                "DELETE pen-pals/$pairing",
                "POST pen-pals/codes",
                "GET pen-pals/codes/$codeId",
                "POST pen-pals/codes/$codeId/accept",
                "DELETE pen-pals/codes/$codeId",
            ),
            sent.map { it.route() },
        )
        assertTrue(sent.all { it.header("Authorization") == "Bearer access" })
        assertEquals("""{"allow":{"clubs":true}}""", bodies[4])
    }

    @Test
    fun `a pairing code goes in the body, never in the address`() = runTest {
        answers += Answer(200, """{"status": "waiting", "student": {"student_id": "B11234567", "name": null}}""")
        answers += Answer(200, state)
        answers += Answer(204)
        answers += Answer(200, """{"student": {"student_id": "B11234567", "name": "陳怡君"}}""")

        val seen = client.look(code, testSignIn())
        val asked = client.ask(code, testSignIn())
        client.withdraw(code, testSignIn())
        val owner = client.owner(code, testSignIn())

        assertEquals(PenPalStudent("B11234567", null), seen.student)
        assertEquals(PenPalCodeState.Status.ASKED, asked.status)
        assertEquals(PenPalStudent("B11234567", "陳怡君"), owner)
        assertEquals(
            listOf("POST pen-pals/codes/look", "POST pen-pals/codes/ask", "POST pen-pals/codes/withdraw", "POST pen-pals/codes/inviter"),
            sent.map { it.route() },
        )
        assertEquals(List(4) { """{"code":"$code"}""" }, bodies)
        assertTrue(sent.none { code in it.url.toString() || code.lowercase() in it.url.toString() })
    }

    @Test
    fun `the code's owner is asked without the session`() = runTest {
        answers += Answer(200, """{"student": {"student_id": "B11300000", "name": null}}""")

        client.owner(code, testSignIn())

        assertNull(sent.single().header("Authorization"))
    }

    @Test
    fun `the list goes with its ETag, a 304 keeps the copy, and a new list comes with its ETag`() = runTest {
        answers += Answer(200, """{"pen_pals": [${penPal()}], "version": "v1"}""", etag = "\"v1\"")
        answers += Answer(304)

        val first = client.list(null, testSignIn())
        val second = client.list(first?.etag, testSignIn())

        assertEquals("\"v1\"", first?.etag)
        assertEquals(pairing, first?.value?.penPals?.single()?.id)
        assertNull(second)
        assertNull(sent[0].header("If-None-Match"))
        assertEquals("\"v1\"", sent[1].header("If-None-Match"))
    }

    @Test
    fun `each refusal the backend names comes as its own`() = runTest {
        for (refusal in PenPalRefusal.entries) {
            answers += Answer(409, """{"error": "${refusal.code}", "message": "for logs"}""")

            val failure = runCatching { client.classTable(pairing, testSignIn()) }.exceptionOrNull()

            assertTrue(failure.toString(), failure is PenPalRefusedException)
            assertEquals(refusal, (failure as PenPalRefusedException).refusal)
            assertEquals(409, failure.status)
        }
    }

    @Test
    fun `a refusal the backend names on an unsessioned read comes as its own too`() = runTest {
        answers += Answer(429, """{"error": "too_many_pen_pal_codes", "message": "slow down"}""")

        val failure = runCatching { client.owner(code, testSignIn()) }.exceptionOrNull()

        assertEquals(PenPalRefusal.TOO_MANY_CODES, (failure as? PenPalRefusedException)?.refusal)
    }

    @Test
    fun `any other failure carries the backend's status`() = runTest {
        answers += Answer(500, """{"error": "internal_error", "message": "?"}""")
        answers += Answer(404, """{"error": "not_found", "message": "?"}""")

        val server = runCatching { client.clubs(pairing, testSignIn()) }.exceptionOrNull()
        val unknown = runCatching { client.clubs(pairing, testSignIn()) }.exceptionOrNull()

        assertEquals(500, (server as? BackendException)?.error?.status)
        assertEquals("not_found", (unknown as? BackendException)?.error?.code)
    }

    /** tigerduck-app#1230: a pen pal's page names the network only for a request that never reached the backend. */
    @Test
    fun `a switch or an end the backend refused is its answer, and one that never reached it the network's`() = runTest {
        val signIn = testSignIn()
        answers += Answer(400, """{"error": "bad_request", "message": "?"}""")
        answers += Answer(401, """{"error": "session_revoked", "message": "?"}""")
        answers += Answer(0, fails = UnknownHostException("Unable to resolve host"))
        answers += Answer(0, fails = SocketTimeoutException("timeout"))

        val refused = listOf(
            runCatching { client.allow(PenPalAllowChange(clubs = true), pairing, signIn) }.exceptionOrNull(),
            runCatching { client.end(pairing, signIn) }.exceptionOrNull(),
        )
        val unreached = listOf(
            runCatching { client.allow(PenPalAllowChange(clubs = true), pairing, signIn) }.exceptionOrNull(),
            runCatching { client.end(pairing, signIn) }.exceptionOrNull(),
        )

        assertEquals(listOf(400, 401), refused.map { (it as? BackendException)?.error?.status })
        refused.forEach { assertFalse(it.toString(), isOffline(it!!)) }
        unreached.forEach { assertTrue(it.toString(), it != null && isOffline(it)) }
    }

    @Test
    fun `an answer of the wrong shape is unreadable, and names no code`() = runTest {
        answers += Answer(201, """{"id": "$codeId", "code": "$code", "link": "L"}""")

        val failure = runCatching { client.issueCode(testSignIn()) }.exceptionOrNull()

        assertTrue(failure.toString(), failure is PenPalUnreadableException)
        assertFalse(failure.toString().contains(code))
    }

    @Test
    fun `a refused session is signed in again, and the request sent once more`() = runTest {
        reloginSucceeds = true
        answers += Answer(401, """{"error": "session_revoked", "message": "?"}""")
        answers += Answer(200, """{"clubs": [], "version": "b2"}""")

        assertEquals("b2", client.clubs(pairing, testSignIn()).version)
        assertEquals(1, relogins)
        assertEquals(2, sent.size)
    }

    @Test
    fun `a refused session that cannot sign in again stays refused`() = runTest {
        answers += Answer(401, """{"error": "session_revoked", "message": "?"}""")

        val failure = runCatching { client.clubs(pairing, testSignIn()) }.exceptionOrNull()

        assertEquals(401, (failure as? BackendException)?.error?.status)
        assertEquals(1, sent.size)
    }

    @Test
    fun `an id that is no UUID, such as a pairing code, never reaches an address`() = runTest {
        val signIn = testSignIn()
        val byId: List<suspend (String) -> Unit> = listOf(
            { client.classTable(it, signIn) },
            { client.clubs(it, signIn) },
            { client.assignments(it, signIn) },
            { client.allow(PenPalAllowChange(clubs = true), it, signIn) },
            { client.end(it, signIn) },
            { client.code(it, signIn) },
            { client.accept(it, signIn) },
            { client.takeBack(it, signIn) },
        )

        for (route in byId) {
            for (id in listOf(code, "$pairing/x", "..", "")) {
                val failure = runCatching { route(id) }.exceptionOrNull()

                assertTrue(failure.toString(), failure is IllegalArgumentException)
                assertFalse(failure.toString().contains(code))
            }
        }
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `nothing is sent for a sign-in that ended`() = runTest {
        val series = SignInSeries()
        val ended: SignIn = series.current
        series.end()

        val list = runCatching { client.list(null, ended) }.exceptionOrNull()
        val owner = runCatching { client.owner(code, ended) }.exceptionOrNull()

        assertTrue(list.toString(), list is NotSignedInException)
        assertTrue(owner.toString(), owner is NotSignedInException)
        assertTrue(sent.isEmpty())
    }
}
