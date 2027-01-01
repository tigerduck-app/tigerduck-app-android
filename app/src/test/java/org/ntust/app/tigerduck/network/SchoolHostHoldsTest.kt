package org.ntust.app.tigerduck.network

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.auth.PostFailure
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

/** A server that answered 429 is left alone until its wait is over (#1052), as iOS's SchoolHostPausesTests. */
class SchoolHostHoldsTest {
    private var now = 1_000L
    private val holds = SchoolHostHolds({ now }, isSchool = { true })
    private val requests = AtomicInteger()
    private val answers = ConcurrentLinkedQueue<Pair<Int, Map<String, String>>>()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { exchange ->
            requests.incrementAndGet()
            val (code, headers) = answers.poll() ?: (500 to emptyMap())
            headers.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
            exchange.sendResponseHeaders(code, -1)
            exchange.close()
        }
        start()
    }
    private val client = OkHttpClient.Builder().leavesBusySchoolHostsAlone(holds).build()

    private fun url(path: String = "/", host: String = HOST) = "http://$host:${server.address.port}$path"

    @After
    fun stop() = server.stop(0)

    private fun answer(code: Int, vararg headers: Pair<String, String>) {
        answers += code to headers.toMap()
    }

    private fun get(path: String = "/") = client.newCall(Request.Builder().url(url(path)).build()).execute().use { it.code }

    @Test
    fun `nothing goes out until the time the server asked for has passed`() {
        answer(429, "Retry-After" to "30")
        answer(200)
        assertEquals(429, get())

        now += 29_999
        val held = assertThrows(SchoolHostHeldException::class.java) { get("/other") }
        assertEquals(1L, held.leftMs)
        assertEquals("one request reached the server", 1, requests.get())

        now += 1
        assertEquals(200, get())
        assertNull(holds.leftMs(HOST))
    }

    @Test
    fun `without a time it waits a minute, then twice as long each time, up to fifteen minutes`() {
        val waits = List(6) {
            holds.note("a", 429, null)
            holds.leftMs("a")!!.also { now += it } / 60_000
        }
        assertEquals(listOf(1L, 2L, 4L, 8L, 15L, 15L), waits)
        holds.note("a", 200, null)
        holds.note("a", 429, null)
        assertEquals("an answer in between starts over", 60_000L, holds.leftMs("a"))
    }

    @Test
    fun `answers to requests already out neither end nor lengthen the wait, a later time asked for does`() {
        holds.note("a", 429, null)
        now += 10_000
        holds.note("a", 200, null)
        holds.note("a", 429, null)
        holds.note("a", 429, 5_000)
        assertEquals(50_000L, holds.leftMs("a"))
        holds.note("a", 429, 90_000)
        assertEquals(90_000L, holds.leftMs("a"))
    }

    @Test
    fun `only the school's servers are held, each on its own`() {
        val real = SchoolHostHolds({ now })
        for (host in listOf("moodle2.ntust.edu.tw", "api.tigerduck.app", "notntust.edu.tw")) real.note(host, 429, null)
        assertEquals(60_000L, real.leftMs("moodle2.ntust.edu.tw"))
        for (host in listOf("ssoam2.ntust.edu.tw", "api.tigerduck.app", "notntust.edu.tw")) assertNull(host, real.leftMs(host))
    }

    @Test
    fun `a redirect to a held server stops there`() {
        answer(302, "Location" to url("/next", host = "localhost"))
        answer(200)
        holds.note("localhost", 429, null)
        assertThrows(SchoolHostHeldException::class.java) { client.newCall(Request.Builder().url(url()).build()).execute().close() }
        assertEquals(1, requests.get())
    }

    @Test
    fun `a held sign-in sent no password, counts no failure and is not asked again`() {
        holds.note(HOST, 429, null)
        val form = Request.Builder().url(url("/login")).post("password=x".toRequestBody()).build()
        val failure = assertThrows(PasswordNotSentException::class.java) { client.executeSignInFormPost(form)?.close() }
        assertNull(PostFailure.afterPost(failure))
        assertFalse(isTransientFailure(failure))
        assertFalse(isTransientFailure(SsoLoginError.NetworkError(SchoolHostHeldException("a", 1))))
        assertEquals(0, requests.get())
        assertTrue(holds.leftMs(HOST) != null)
    }

    private companion object {
        const val HOST = "127.0.0.1"
    }
}
