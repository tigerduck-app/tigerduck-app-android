package org.ntust.app.tigerduck.evaluation

import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.util.testSignIn
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList

/** [EvaluationBackendClient] against a fake backend that answers as an interceptor; nothing leaves the JVM. */
class EvaluationBackendClientTest {

    private class Answer(val code: Int, val body: String = "", val etag: String? = null)

    private val sent = CopyOnWriteArrayList<Request>()
    private val bodies = CopyOnWriteArrayList<ByteArray>()
    private val answers = ConcurrentLinkedQueue<Answer>()
    private var relogins = 0

    private val backend = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            sent += request
            bodies += request.body?.let { body -> Buffer().also(body::writeTo).readByteArray() } ?: ByteArray(0)
            val answer = answers.poll() ?: Answer(500)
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

    private val client = EvaluationBackendClient(
        backend,
        base = { "http://127.0.0.1:9/api" },
        authHeader = { "Token session" },
        relogin = {
            relogins++
            true
        },
        guard = { it },
    )

    private fun Request.route() = "$method ${url.encodedPath.removePrefix("/api/")}"

    @Test
    fun `the captcha goes alone as a PNG with the session, and only four digits come back`() = runTest {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        answers += Answer(200, """{"code": "0427"}""")
        answers += Answer(200, """{"code": null}""")
        answers += Answer(200, """{"code": "12a4"}""")
        answers += Answer(200, """{"code": 1234}""")
        assertEquals("0427", client.readCaptcha(png, testSignIn()))
        assertNull(client.readCaptcha(png, testSignIn()))
        assertNull(client.readCaptcha(png, testSignIn()))
        assertNull(client.readCaptcha(png, testSignIn()))
        val request = sent.first()
        assertEquals("POST course-evaluations/captcha", request.route())
        assertEquals("Token session", request.header("Authorization"))
        assertEquals("image/png", request.body?.contentType().toString())
        assertArrayEquals(png, bodies.first())
    }

    @Test
    fun `a captcha the backend will not read throws with its status`() = runTest {
        answers += Answer(429, """{"error": "too_many_captcha_reads", "message": "x"}""")
        try {
            client.readCaptcha(ByteArray(4), testSignIn())
            fail("a refusal reads no code")
        } catch (e: BackendException) {
            assertEquals(429, e.error.status)
            assertEquals("too_many_captcha_reads", e.error.code)
        }
    }

    @Test
    fun `a refused session signs in again once and the request goes once more`() = runTest {
        answers += Answer(401, """{"error": "invalid_access_token"}""")
        answers += Answer(200, """{"code": "1234"}""")
        assertEquals("1234", client.readCaptcha(ByteArray(4), testSignIn()))
        assertEquals(1, relogins)
        assertEquals(2, sent.size)
    }

    @Test
    fun `the rules go without a session and are revalidated by their ETag`() = runTest {
        answers += Answer(200, """{"schema": 1}""", etag = "\"v1\"")
        answers += Answer(304)
        assertEquals(RulesAnswer.Document("""{"schema": 1}""", "\"v1\""), client.rules("http://127.0.0.1:9/api", null))
        assertEquals(RulesAnswer.NotModified, client.rules("http://127.0.0.1:9/api", "\"v1\""))
        assertEquals("GET course-evaluations/rules", sent[0].route())
        assertNull(sent[0].header("Authorization"))
        assertNull(sent[0].header("If-None-Match"))
        assertEquals("\"v1\"", sent[1].header("If-None-Match"))
    }

    @Test
    fun `a rules answer that is no success throws`() = runTest {
        answers += Answer(503)
        val failed = runCatching { client.rules("http://127.0.0.1:9/api", null) }.exceptionOrNull()
        assertTrue(failed is BackendException)
    }

    @Test
    fun `a report carries the fields the backend takes and leaves out a missing ETag`() = runTest {
        answers += Answer(204)
        answers += Answer(413, """{"error": "invalid_request"}""")
        val report = EvaluationReport(
            EvaluationReport.Kind.UNKNOWN_FORM, EvaluationTerm.FINAL, listOf("notice x"), "<html>STUDENT_ID</html>",
            rulesEtag = null, platform = "android", appVersion = "4.2.0",
        )
        client.report(report, testSignIn())
        val body = JSONObject(bodies.first().decodeToString())
        assertEquals("POST course-evaluations/reports", sent.first().route())
        assertEquals("Token session", sent.first().header("Authorization"))
        assertEquals("unknown_form", body.getString("kind"))
        assertEquals("final", body.getString("term"))
        assertEquals("notice x", body.getJSONArray("problems").getString(0))
        assertEquals("<html>STUDENT_ID</html>", body.getString("page"))
        assertEquals("android", body.getString("platform"))
        assertEquals("4.2.0", body.getString("app_version"))
        assertFalse(body.has("rules_etag"))
        val refused = runCatching { client.report(report.copy(rulesEtag = "\"v1\""), testSignIn()) }.exceptionOrNull()
        assertEquals(413, (refused as BackendException).error.status)
        assertEquals("\"v1\"", JSONObject(bodies[1].decodeToString()).getString("rules_etag"))
    }
}
