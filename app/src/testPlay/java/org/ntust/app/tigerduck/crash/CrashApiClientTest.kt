package org.ntust.app.tigerduck.crash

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
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn
import java.io.IOException

/**
 * The two uploads (`docs/api-v4.md`, "POST /crashes"), against a stand-in for the backend: the
 * session's to `crashes` with `{reports}`, the signed-out device's to `crashes/anonymous` with
 * its id and secret and no session, and nothing at all in the demo.
 */
class CrashApiClientTest {

    private val requests = mutableListOf<Pair<Request, String>>()
    private var status = 204

    private fun client(vararg first: okhttp3.Interceptor): OkHttpClient = OkHttpClient.Builder()
        .apply { first.forEach { addInterceptor(it) } }
        .addInterceptor { chain ->
            val body = Buffer().also { chain.request().body?.writeTo(it) }.readUtf8()
            requests += chain.request() to body
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message("answer")
                .body("".toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private fun api(client: OkHttpClient = client()) =
        CrashApiClient(client, { "https://api.example.test/v4" }) { "Bearer fake-access-token" }

    private val facts = DeviceFacts(appVersion = "4.1.1", appBuild = "32", osVersion = "14", model = "Google Pixel 8")

    private val report = CrashReport.of(
        id = "0f8fad5b-d9cb-469f-a165-70867728950e",
        userId = USER,
        source = CrashReport.Source.UNCAUGHT_HANDLER,
        facts = facts,
        exceptionType = "java.lang.IllegalStateException",
        occurredAtMs = 1_796_169_600_000L,
        frames = listOf(CrashFrame("a.B", "c")),
    )!!

    @Test
    fun `signed in, the reports go to crashes with the session and nothing else`() = runTest {
        status = 204

        assertEquals(204, api().signedIn(listOf(report), testSignIn()))

        val (request, body) = requests.single()
        assertEquals("POST", request.method)
        assertEquals("https://api.example.test/v4/crashes", request.url.toString())
        assertEquals("Bearer fake-access-token", request.header("Authorization"))
        val json = JSONObject(body)
        assertEquals(setOf("reports"), json.keyNames())
        assertEquals(USER, json.getJSONArray("reports").getJSONObject(0).getString("user_id"))
        assertEquals(report, CrashReport.fromJson(json.getJSONArray("reports").getJSONObject(0)))
    }

    @Test
    fun `signed out, they go to crashes anonymous with the device's id and secret, naming no account`() = runTest {
        status = 403

        assertEquals(403, api().anonymous(DEVICE_ID, FAKE_SECRET, listOf(report)))

        val (request, body) = requests.single()
        assertEquals("https://api.example.test/v4/crashes/anonymous", request.url.toString())
        assertNull(request.header("Authorization"))
        val json = JSONObject(body)
        assertEquals(setOf("device_id", "device_secret", "reports"), json.keyNames())
        assertEquals(DEVICE_ID, json.getString("device_id"))
        assertEquals(FAKE_SECRET, json.getString("device_secret"))
        val sent = json.getJSONArray("reports").getJSONObject(0)
        assertTrue(!sent.has("user_id"))
    }

    @Test
    fun `in the demo no upload leaves the phone`() = runTest {
        val fixtures = DebugFixtureStore(JvmContext()).apply { demoMode = true }
        val demo = api(client(DemoModeInterceptor(fixtures)))

        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { demo.signedIn(listOf(report), testSignIn()) } }
        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { demo.anonymous(DEVICE_ID, FAKE_SECRET, listOf(report)) } }
        assertTrue(requests.isEmpty())
    }

    private companion object {
        const val USER = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
        const val DEVICE_ID = "00000000-0000-5000-8000-000000000000"

        /** Not a secret: the shape the backend takes, 43 base64url characters, and nothing more. */
        const val FAKE_SECRET = "FAKE-device-secret-for-tests-only-xxxxxxxxx"
    }
}
