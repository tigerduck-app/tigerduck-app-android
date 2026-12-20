package org.ntust.app.tigerduck.network.moodle

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import java.util.concurrent.CopyOnWriteArrayList

/**
 * An image of course page text loads only from the Moodle site's own files, by the request a file
 * download takes, every redirect hop held to the same rule and within the caps. The vectors of
 * iOS `MoodleFileTransferTests` and `MoodleCourseContentsServiceTests.inlineImageAfterSignOut`,
 * on NTUST's site.
 */
class MoodleInlineImageTest {

    private val site = MoodleSite.NTUST_ORIGIN
    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3)

    /** What reached the stand-in site: method, URL and form body. */
    private data class Sent(val method: String, val url: String, val body: String)

    private val sent = CopyOnWriteArrayList<Sent>()

    /** Answers by URL; anything unlisted is a 404. */
    private var answers: Map<String, (Request) -> Response> = emptyMap()

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val body = request.body?.let { Buffer().also(it::writeTo).readUtf8() }.orEmpty()
        sent += Sent(request.method, request.url.toString(), body)
        when {
            request.url.encodedPath == "/webservice/rest/server.php" ->
                answer(request, 200, "application/json", """{"userid": 7, "functions": []}""".toByteArray())
            else -> answers[request.url.toString()]?.invoke(request) ?: answer(request, 404, "text/html", ByteArray(0))
        }
    }.build()

    private fun answer(request: Request, code: Int, type: String?, bytes: ByteArray, headers: Map<String, String> = emptyMap()) =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .body(bytes.toResponseBody(type?.toMediaType()))
            .build()

    private fun image(bytes: ByteArray = png): (Request) -> Response = { answer(it, 200, "image/png", bytes) }

    private fun redirect(to: String, code: Int = 302): (Request) -> Response = { answer(it, code, null, ByteArray(0), mapOf("Location" to to)) }

    private suspend fun fetch(source: String, key: String?): ByteArray {
        val request = MoodleInlineImage.request(source, key, "t0k3n") ?: throw MoodleWebserviceError.MalformedResponse("image URL")
        return MoodleInlineImage.fetch(client, request)
    }

    @Test
    fun `an image of the site's files loads through the access key's GET`() = runTest {
        val served = "$site/tokenpluginfile.php/KEY123/37/mod_label/intro/a.png"
        answers = mapOf(served to image())

        val bytes = fetch("$site/pluginfile.php/37/mod_label/intro/a.png?token=old", key = "KEY123")

        assertArrayEquals(png, bytes)
        assertEquals(listOf(Sent("GET", served, "")), sent)
    }

    @Test
    fun `without a key the image is the web service POST, the token never in its URL`() = runTest {
        val served = "$site/webservice/pluginfile.php/37/mod_label/intro/a.png"
        answers = mapOf(served to image())

        fetch("$site/pluginfile.php/37/mod_label/intro/a.png", key = null)

        assertEquals(listOf(Sent("POST", served, "token=t0k3n")), sent)
    }

    @Test
    fun `only the site's own files under pluginfile php are a source`() {
        assertTrue(MoodleInlineImage.isFileSource("$site/pluginfile.php/37/a.png"))
        assertTrue(MoodleInlineImage.isFileSource("$site/webservice/pluginfile.php/37/a.png"))
        assertTrue(MoodleInlineImage.isFileSource("https://MOODLE2.ntust.edu.tw:443/pluginfile.php/37/a.png"))
        val refused = listOf(
            "https://other.invalid/pluginfile.php/37/a.png",
            "$site/mod/page/view.php?id=1",
            "https://moodle2.ntust.edu.tw:8443/pluginfile.php/37/a.png",
            "http://moodle2.ntust.edu.tw/pluginfile.php/37/a.png",
            "$site/pluginfile.php/../x",
            "$site/pluginfile.php/37/%2e%2e/x.png",
            "$site/pluginfile.php/37/%2E%2e/x.png",
            "$site/pluginfile.php/37/./x.png",
            "$site/pluginfile.php/37/a\\..\\..\\x.png",
            "$site/tokenpluginfile.php/KEY/37/a.png",
            "$site/plugin%66ile.php/37/a.png",
            "not a url",
        )
        for (source in refused) {
            assertFalse(source, MoodleInlineImage.isFileSource(source))
            assertNull(source, MoodleInlineImage.request(source, "KEY123", "t0k3n"))
        }
    }

    @Test
    fun `a source the transfer would not fetch sends nothing`() = runTest {
        val failure = runCatching {
            MoodleInlineImage.load(webservice(), "https://moodle2.ntust.edu.tw:8443/pluginfile.php/37/a.png") { true }
        }.exceptionOrNull()

        assertTrue("$failure", failure is MoodleWebserviceError.MalformedResponse)
        assertEquals(emptyList<Sent>(), sent)
    }

    @Test
    fun `a redirect is followed as a GET only on the site's origin under a file path, in either mode`() = runTest {
        for (key in listOf("KEY123", null)) {
            sent.clear()
            val first = if (key != null) "$site/tokenpluginfile.php/KEY123/37/a.png" else "$site/webservice/pluginfile.php/37/a.png"
            val next = "$site/pluginfile.php/37/b.png"
            answers = mapOf(first to redirect(next), next to image())

            assertArrayEquals(png, fetch("$site/pluginfile.php/37/a.png", key))

            assertEquals("$key", Sent("GET", next, ""), sent.last())
        }
    }

    @Test
    fun `a 307 keeps a GET but stops the POST that carries the token`() = runTest {
        val next = "$site/pluginfile.php/37/b.png"
        answers = mapOf("$site/tokenpluginfile.php/KEY123/37/a.png" to redirect(next, 307), next to image())
        assertArrayEquals(png, fetch("$site/pluginfile.php/37/a.png", "KEY123"))

        sent.clear()
        answers = mapOf("$site/webservice/pluginfile.php/37/a.png" to redirect(next, 307), next to image())
        val failure = runCatching { fetch("$site/pluginfile.php/37/a.png", key = null) }.exceptionOrNull()

        assertTrue("$failure", failure is MoodleWebserviceError.MalformedResponse)
        assertEquals(1, sent.size)
    }

    @Test
    fun `a redirect off the site's file paths is not followed`() = runTest {
        val first = "$site/tokenpluginfile.php/KEY123/37/a.png"
        val targets = listOf(
            "$site/login/index.php",
            "https://evil.example/pluginfile.php/37/b.png",
            "http://moodle2.ntust.edu.tw/pluginfile.php/37/b.png",
            "https://moodle2.ntust.edu.tw:8443/pluginfile.php/37/b.png",
            "$site/pluginfile.php/37/%2e%2e/%2e%2e/login/",
            "../../login/",
            "//evil.example/pluginfile.php/37/b.png",
        )
        for (target in targets) {
            sent.clear()
            answers = mapOf(first to redirect(target))

            val failure = runCatching { fetch("$site/pluginfile.php/37/a.png", "KEY123") }.exceptionOrNull()

            assertTrue("$target: $failure", failure is MoodleWebserviceError.MalformedResponse)
            assertEquals(target, listOf(first), sent.map { it.url })
        }
    }

    @Test
    fun `an image past 10 MB stops, whether its length is given or not`() = runTest {
        val served = "$site/tokenpluginfile.php/KEY123/37/big.png"
        val large = ByteArray(MoodleInlineImage.BYTE_LIMIT + 1)
        answers = mapOf(served to image(large))
        val declared = runCatching { fetch("$site/pluginfile.php/37/big.png", "KEY123") }.exceptionOrNull()
        assertEquals(MoodleWebserviceError.MalformedResponse("too large"), declared)

        answers = mapOf(
            served to { request ->
                answer(request, 200, "image/png", ByteArray(0)).newBuilder()
                    .body(Buffer().write(large).asResponseBody())
                    .build()
            },
        )
        val streamed = runCatching { fetch("$site/pluginfile.php/37/big.png", "KEY123") }.exceptionOrNull()
        assertEquals(MoodleWebserviceError.MalformedResponse("too large"), streamed)

        answers = mapOf(served to image(ByteArray(MoodleInlineImage.BYTE_LIMIT)))
        assertEquals(MoodleInlineImage.BYTE_LIMIT, fetch("$site/pluginfile.php/37/big.png", "KEY123").size)
    }

    @Test
    fun `an answer that is not an image is refused, and Moodle's own error is its own`() = runTest {
        val served = "$site/tokenpluginfile.php/KEY123/37/a.png"
        answers = mapOf(served to { answer(it, 200, "text/html", "<html>sign in</html>".toByteArray()) })
        assertEquals(
            MoodleWebserviceError.MalformedResponse("not an image"),
            runCatching { fetch("$site/pluginfile.php/37/a.png", "KEY123") }.exceptionOrNull(),
        )

        answers = mapOf(served to { answer(it, 200, "application/json", """{"errorcode":"invalidtoken"}""".toByteArray()) })
        val failure = runCatching { fetch("$site/pluginfile.php/37/a.png", "KEY123") }.exceptionOrNull()
        assertTrue("$failure", failure is MoodleWebserviceError.InvalidToken)
    }

    @Test
    fun `an image goes out only under the account that opened it, after the token wait`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var current = true
        val webservice = MoodleWebservice(
            { client },
            object : MoodleWebservice.TokenSource {
                override fun stored(): String? = null
                override suspend fun renew(rejected: String?): String {
                    gate.await()
                    return "t0k3n"
                }
            },
        )
        val image = async {
            runCatching { MoodleInlineImage.load(webservice, "$site/pluginfile.php/37/mod_label/intro/a.png") { current } }
        }
        yield()

        current = false
        gate.complete(Unit)

        assertTrue("${image.await().exceptionOrNull()}", image.await().exceptionOrNull() is CancellationException)
        assertTrue(sent.none { "pluginfile.php" in it.url })
    }

    private fun webservice() = MoodleWebservice(
        { client },
        object : MoodleWebservice.TokenSource {
            override fun stored() = "t0k3n"
            override suspend fun renew(rejected: String?) = "t0k3n"
        },
    )

    private fun Buffer.asResponseBody() = object : okhttp3.ResponseBody() {
        override fun contentType() = "image/png".toMediaType()
        override fun contentLength() = -1L
        override fun source() = this@asResponseBody
    }
}
