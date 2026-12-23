package org.ntust.app.tigerduck.network.moodle

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.buffer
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

    /** The call the stand-in last answered, whose cancellation a [WireBody] asks, as OkHttp's own body would. */
    @Volatile
    private var lastCall: okhttp3.Call? = null

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        lastCall = chain.call()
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
        assertTrue(MoodleFileUrls.isFileSource("$site/pluginfile.php/37/a.png"))
        assertTrue(MoodleFileUrls.isFileSource("$site/webservice/pluginfile.php/37/a.png"))
        assertTrue(MoodleFileUrls.isFileSource("https://MOODLE2.ntust.edu.tw:443/pluginfile.php/37/a.png"))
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
            assertFalse(source, MoodleFileUrls.isFileSource(source))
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

    /**
     * A body that never ends unless [length] says otherwise, counting what is read of it, and
     * closing as OkHttp's does: a call not cancelled is drained, as for its connection's reuse. With
     * [stall], a read waits until the call is cancelled.
     */
    private inner class WireBody(private val length: Long = -1L, private val stall: Boolean = false) : okhttp3.ResponseBody() {
        @Volatile var read = 0L
        @Volatile var closed = false
        val reading = CompletableDeferred<Unit>()
        private val call = lastCall
        private val source = object : okio.Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                reading.complete(Unit)
                while (stall) {
                    if (call?.isCanceled() == true) throw java.io.IOException("canceled")
                    Thread.sleep(10)
                }
                check(read < 2L * MoodleInlineImage.BYTE_LIMIT) { "read on past the cap" }
                val n = minOf(byteCount, 8192L)
                sink.write(ByteArray(n.toInt()))
                read += n
                return n
            }
            override fun timeout() = okio.Timeout.NONE
            override fun close() {
                if (call?.isCanceled() != true && !stall) runCatching { while (true) read(Buffer(), 8192) }
                closed = true
            }
        }.buffer()
        override fun contentType() = "image/png".toMediaType()
        override fun contentLength() = length
        override fun source() = source
    }

    private fun serving(url: String, body: () -> okhttp3.ResponseBody) {
        answers = mapOf(url to { request -> answer(request, 200, "image/png", ByteArray(0)).newBuilder().body(body()).build() })
    }

    @Test
    fun `an image past 10 MB stops at the cap, never read further, and its call is cancelled rather than drained`() = runTest {
        val served = "$site/tokenpluginfile.php/KEY123/37/big.png"
        var streamed: WireBody? = null
        serving(served) { WireBody().also { streamed = it } }
        assertEquals(MoodleWebserviceError.MalformedResponse("too large"), runCatching { fetch("$site/pluginfile.php/37/big.png", "KEY123") }.exceptionOrNull())
        assertTrue(streamed!!.closed)
        // Never past the allowance, but for the one segment a buffered read takes at a time.
        assertTrue("read ${streamed!!.read}", streamed!!.read <= MoodleInlineImage.BYTE_LIMIT + 8192L)

        var declared: WireBody? = null
        serving(served) { WireBody(length = MoodleInlineImage.BYTE_LIMIT + 1L).also { declared = it } }
        assertEquals(MoodleWebserviceError.MalformedResponse("too large"), runCatching { fetch("$site/pluginfile.php/37/big.png", "KEY123") }.exceptionOrNull())
        assertTrue(declared!!.closed)
        assertEquals("nothing read of a body announced too long", 0L, declared!!.read)

        answers = mapOf(served to image(ByteArray(MoodleInlineImage.BYTE_LIMIT)))
        assertEquals(MoodleInlineImage.BYTE_LIMIT, fetch("$site/pluginfile.php/37/big.png", "KEY123").size)
    }

    // A read that leaving does not stop would hold the test forever: it fails instead.
    @Test(timeout = 20_000)
    fun `leaving while the body stalls cancels the call and closes the response`() = runBlocking {
        val served = "$site/tokenpluginfile.php/KEY123/37/slow.png"
        var stalled: WireBody? = null
        serving(served) { WireBody(stall = true).also { stalled = it } }
        val image = launch(Dispatchers.Default) { runCatching { fetch("$site/pluginfile.php/37/slow.png", "KEY123") } }
        withTimeout(5_000) {
            while (stalled == null) delay(10)
            stalled!!.reading.await()
        }

        withTimeout(5_000) { image.cancelAndJoin() }

        assertTrue(lastCall!!.isCanceled())
        assertTrue(stalled!!.closed)
    }

    @Test
    fun `a response is closed and its call cancelled when the page has gone before the read starts`() = runBlocking {
        val call = client.newCall(Request.Builder().url("$site/tokenpluginfile.php/KEY123/37/a.png").build())
        lastCall = call
        val body = WireBody()
        val response = answer(call.request(), 200, "image/png", ByteArray(0)).newBuilder().body(body).build()

        launch {
            cancel()
            MoodleInlineImage.readImage(call, response)
        }.join()

        assertTrue(body.closed)
        assertTrue(call.isCanceled())
        assertEquals(0L, body.read)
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

    @Test
    fun `a backslash, raw or encoded, or a dot segment encoded twice or with a parameter, is no source`() {
        for (source in listOf(
            "$site/pluginfile.php/37/a%5C..%5Cx.png",
            "$site/pluginfile.php/37/a%5cb.png",
            "$site/pluginfile.php/37/%252e%252e/x.png",
            "$site/pluginfile.php/37/..;/x.png",
        )) {
            assertFalse(source, MoodleFileUrls.isFileSource(source))
            assertNull(source, MoodleInlineImage.request(source, "KEY123", "t0k3n"))
        }
    }

    @Test
    fun `a redirect hop carrying a credential, a backslash or user information is not followed`() = runTest {
        val first = "$site/tokenpluginfile.php/KEY123/37/a.png"
        for (target in listOf(
            "$site/pluginfile.php/37/b.png?token=x",
            "$site/pluginfile.php/37/b.png?a=1&WSTOKEN=x",
            "$site/pluginfile.php/37/b.png?%74oken=x",
            "$site/pluginfile.php/wstoken/x/37/b.png",
            "$site/pluginfile.php/37/a%5Cb.png",
            "https://u:p@moodle2.ntust.edu.tw/pluginfile.php/37/b.png",
        )) {
            sent.clear()
            answers = mapOf(first to redirect(target), target to image())

            val failure = runCatching { fetch("$site/pluginfile.php/37/a.png", "KEY123") }.exceptionOrNull()

            assertTrue("$target: $failure", failure is MoodleWebserviceError.MalformedResponse)
            assertEquals(target, listOf(first), sent.map { it.url })
        }
    }

    @Test
    fun `a redirect hop carrying a token name or a wstoken segment escaped again and again, as iOS decodes them, is not followed`() = runTest {
        val first = "$site/tokenpluginfile.php/KEY123/37/a.png"
        for (target in listOf(
            "$site/pluginfile.php/37/b.png?%2574oken=x",
            "$site/pluginfile.php/37/b.png?a=1&%252577stoken=x",
            "$site/pluginfile.php/%2577stoken/x/37/b.png",
        )) {
            sent.clear()
            answers = mapOf(first to redirect(target), target to image())

            val failure = runCatching { fetch("$site/pluginfile.php/37/a.png", "KEY123") }.exceptionOrNull()

            assertTrue("$target: $failure", failure is MoodleWebserviceError.MalformedResponse)
            assertEquals(target, listOf(first), sent.map { it.url })
        }
    }

    @Test
    fun `neither the token's POST nor the key's GET is followed to another key's path`() = runTest {
        val next = "$site/tokenpluginfile.php/OTHERKEY/37/b.png"
        answers = mapOf("$site/webservice/pluginfile.php/37/a.png" to redirect(next), next to image())
        val failure = runCatching { fetch("$site/pluginfile.php/37/a.png", key = null) }.exceptionOrNull()
        assertTrue("$failure", failure is MoodleWebserviceError.MalformedResponse)
        assertEquals(1, sent.size)

        sent.clear()
        answers = mapOf("$site/tokenpluginfile.php/KEY123/37/a.png" to redirect(next), next to image())
        val other = runCatching { fetch("$site/pluginfile.php/37/a.png", "KEY123") }.exceptionOrNull()
        assertTrue("$other", other is MoodleWebserviceError.MalformedResponse)
        assertEquals(1, sent.size)
    }

    @Test
    fun `a request held past a sign-out goes out under no one, a redirect hop neither`() = runTest {
        var checks = 0
        val failure = runCatching {
            // The check after the token passes; by the time the call runs, the account has gone.
            MoodleInlineImage.load(webservice(), "$site/pluginfile.php/37/a.png") { checks++ == 0 }
        }.exceptionOrNull()
        assertTrue("$failure", failure != null)
        assertTrue(sent.none { "pluginfile.php" in it.url })

        sent.clear()
        var current = true
        val next = "$site/pluginfile.php/37/b.png"
        answers = mapOf(
            "$site/webservice/pluginfile.php/37/a.png" to { request -> current = false; redirect(next)(request) },
            next to image(),
        )
        val hop = runCatching { MoodleInlineImage.load(webservice(), "$site/pluginfile.php/37/a.png") { current } }.exceptionOrNull()
        assertTrue("$hop", hop != null)
        assertTrue(sent.none { it.url == next })
    }

    @Test
    fun `the request drops token and wstoken in any case, and one still carrying a credential is not built`() {
        val request = MoodleInlineImage.request("$site/pluginfile.php/37/a.png?WSTOKEN=x&Token=y&a=1", "KEY123", "t0k3n")

        assertEquals("$site/tokenpluginfile.php/KEY123/37/a.png?a=1", request?.url.toString())
        assertNull(MoodleInlineImage.request("$site/pluginfile.php/wstoken/x/37/a.png", "KEY123", "t0k3n"))
        assertNull(MoodleInlineImage.request("$site/pluginfile.php/wstoken/x/37/a.png", null, "t0k3n"))
    }

    @Test
    fun `the site's host written encoded is the site's, fetched at its own name`() {
        val request = MoodleInlineImage.request("https://%6Doodle2.ntust.edu.tw/pluginfile.php/37/a.png", null, "t0k3n")

        assertEquals("$site/webservice/pluginfile.php/37/a.png", request?.url.toString())
    }

    @Test
    fun `a segment that decodes to a slash, or a host with a trailing dot, is no source and no hop`() {
        for (source in listOf(
            "$site/pluginfile.php/37/%2e%2e%2fimage.png",
            "$site/pluginfile.php/37/a%2Fb.png",
            "$site/pluginfile.php/37/a%252fb.png",
            "https://moodle2.ntust.edu.tw./pluginfile.php/37/a.png",
        )) {
            assertFalse(source, MoodleFileUrls.isFileSource(source))
            assertNull(source, MoodleInlineImage.request(source, "KEY123", "t0k3n"))
        }
    }

    @Test
    fun `a hop to the site's host with a trailing dot is not followed`() = runTest {
        val first = "$site/tokenpluginfile.php/KEY123/37/a.png"
        val target = "https://moodle2.ntust.edu.tw./pluginfile.php/37/b.png"
        answers = mapOf(first to redirect(target), target to image())

        val failure = runCatching { fetch("$site/pluginfile.php/37/a.png", "KEY123") }.exceptionOrNull()

        assertTrue("$failure", failure is MoodleWebserviceError.MalformedResponse)
        assertEquals(listOf(first), sent.map { it.url })
    }

    @Test
    fun `an access key not of Moodle's form builds no request, for an image or any file`() {
        for (key in listOf("..", ".", "a/b", "%2e%2e", "a b", "k\\x")) {
            assertNull(key, MoodleInlineImage.request("$site/pluginfile.php/37/map.png", key, "t0k3n"))
            assertNull(key, MoodleFileUrls.downloadRequest("$site/pluginfile.php/37/map.png", key, "t0k3n"))
        }
        assertEquals(
            "$site/tokenpluginfile.php/0f3a9c51d2e84b7a9c0d1e2f3a4b5c6d/37/map.png",
            MoodleInlineImage.request("$site/pluginfile.php/37/map.png", "0f3a9c51d2e84b7a9c0d1e2f3a4b5c6d", "t0k3n")?.url.toString(),
        )
    }

    @Test
    fun `a redirect hop carrying the token or the key anywhere, written any way, is not followed`() = runTest {
        val cases = listOf(
            "KEY123" to "$site/pluginfile.php/37/b.png?ref=t0k3n",
            null to "$site/pluginfile.php/37/b.png?ref=t0k3n",
            null to "$site/pluginfile.php/37/b.png?ref=%74%30k3n",
            null to "$site/pluginfile.php/37/T0K3N/b.png",
            "KEY123" to "$site/pluginfile.php/37/b.png?ref=KEY123",
            "KEY123" to "$site/pluginfile.php/37/KEY123/b.png",
            "KEY123" to "$site/pluginfile.php/37/b.png?ref=%4B%45%59123",
        )
        for ((key, target) in cases) {
            sent.clear()
            val first = if (key != null) "$site/tokenpluginfile.php/KEY123/37/a.png" else "$site/webservice/pluginfile.php/37/a.png"
            answers = mapOf(first to redirect(target), target to image())

            val failure = runCatching { fetch("$site/pluginfile.php/37/a.png", key) }.exceptionOrNull()

            assertTrue("$target: $failure", failure is MoodleWebserviceError.MalformedResponse)
            assertEquals(target, listOf(first), sent.map { it.url })
        }
    }

    @Test
    fun `the key's GET still follows a hop to its own key's path`() = runTest {
        val first = "$site/tokenpluginfile.php/KEY123/37/a.png"
        val next = "$site/tokenpluginfile.php/KEY123/37/b.png"
        answers = mapOf(first to redirect(next), next to image())

        assertArrayEquals(png, fetch("$site/pluginfile.php/37/a.png", "KEY123"))
    }

    @Test
    fun `a redirect's own body is never drained, its call cancelled, whether the hop is followed or not`() = runTest {
        val first = "$site/tokenpluginfile.php/KEY123/37/a.png"
        for (target in listOf("$site/pluginfile.php/37/b.png", "$site/login/index.php")) {
            var hopBody: WireBody? = null
            answers = mapOf(
                first to { request ->
                    redirect(target)(request).newBuilder().body(WireBody().also { hopBody = it }).build()
                },
                target to image(),
            )

            runCatching { fetch("$site/pluginfile.php/37/a.png", "KEY123") }

            assertTrue(target, hopBody!!.closed)
            assertEquals("$target: nothing read of the redirect's body", 0L, hopBody!!.read)
        }
    }

    private fun webservice() = MoodleWebservice(
        { client },
        object : MoodleWebservice.TokenSource {
            override fun stored() = "t0k3n"
            override suspend fun renew(rejected: String?) = "t0k3n"
        },
    )
}
