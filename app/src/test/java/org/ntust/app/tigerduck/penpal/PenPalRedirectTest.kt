package org.ntust.app.tigerduck.penpal

import android.content.Context
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * The pen pal client follows no redirect, as the course-change store does not
 * (CourseChangeRedirectTest): a 307 or 308 to another host would resend a POST's body, the pairing
 * code, there. OkHttp drops the session's header on the way, so the session guard never sees it, and
 * the code's owner goes without one anyway. Two servers on 127.0.0.1 stand for the backend and the
 * host a redirect names (`localhost`), as the project has no MockWebServer.
 */
class PenPalRedirectTest {

    /** Answers every request with what [reply] gives, and counts them and keeps each body. */
    private class Server(private val reply: () -> String) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val port: Int = socket.localPort
        val requests = AtomicInteger()
        val bodies = CopyOnWriteArrayList<String>()

        init {
            thread(isDaemon = true) {
                while (true) {
                    val connection = runCatching { socket.accept() }.getOrNull() ?: break
                    val _ = runCatching {
                        connection.use {
                            val input = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                            var length = 0
                            while (true) {
                                val line = input.readLine()
                                if (line.isNullOrEmpty()) break
                                if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(':').trim().toInt()
                            }
                            bodies += buildString { repeat(length) { append(input.read().toChar()) } }
                            requests.incrementAndGet()
                            it.getOutputStream().write(reply().toByteArray())
                            it.getOutputStream().flush()
                        }
                    }
                }
            }
        }

        override fun close() = socket.close()
    }

    private val code = "7K2M9XQ4T8RWN6C3HVPJ5YDA0B"

    private val elsewhere = Server { ok("""{"student": {"student_id": "B11300000", "name": null}}""") }

    /** The redirect each request the backend takes answers with, in order: 307 or 308, which keep the body. */
    private val statuses = ConcurrentLinkedQueue<Int>()
    private val backend = Server {
        "HTTP/1.1 ${statuses.poll()} Redirect\r\nLocation: http://localhost:${elsewhere.port}/api/pen-pals/codes/inviter\r\n" +
            "Content-Length: 0\r\nConnection: close\r\n\r\n"
    }

    private val client: PenPalClient = run {
        val context = JvmContext()
        val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:${backend.port}/api" }
        // Never the real backend.
        assertTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-pen-pal-redirect-test", Context.MODE_PRIVATE))
        tokens.save("access", "refresh", Long.MAX_VALUE)
        PenPalClient(OkHttpClient(), prefs, AuthTokenManager(tokens, OkHttpClient(), prefs, "device-1")) { false }
    }

    @After
    fun tearDown() {
        elsewhere.close()
        backend.close()
    }

    @Test
    fun `a redirect of the code's owner to another host fails, and the code goes nowhere else`() = runBlocking {
        for (status in REDIRECTS) {
            statuses += status
            val failure = runCatching { client.owner(code, testSignIn()) }.exceptionOrNull()

            assertEquals("a $status took the code elsewhere", 0, elsewhere.requests.get())
            assertTrue("a $status is not an answer", failure != null)
        }
        assertEquals(REDIRECTS.size, backend.requests.get())
        assertEquals(0, elsewhere.requests.get())
        assertTrue(elsewhere.bodies.none { code in it })
    }

    @Test
    fun `a redirect of a look, an ask or a withdraw to another host fails, and the code goes nowhere else`() = runBlocking {
        val routes: List<suspend () -> Unit> = listOf(
            { client.look(code, testSignIn()) },
            { client.ask(code, testSignIn()) },
            { client.withdraw(code, testSignIn()) },
        )
        for (status in REDIRECTS) {
            for (route in routes) {
                statuses += status
                val failure = runCatching { route() }.exceptionOrNull()

                assertEquals("a $status took the code elsewhere", 0, elsewhere.requests.get())
                assertTrue("a $status is not an answer", failure != null)
            }
        }
        assertEquals(REDIRECTS.size * routes.size, backend.requests.get())
        assertEquals(0, elsewhere.requests.get())
        assertTrue(elsewhere.bodies.none { code in it })
    }

    private companion object {
        val REDIRECTS = listOf(307, 308)

        fun ok(body: String) =
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
    }
}
