package org.ntust.app.tigerduck.coursechanges

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.util.JvmContext
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * The course-change store follows no redirect, as the club client does not (ClubRedirectTest): a
 * 307 to another host would resend the POST's body, the student's course numbers and the class
 * tables' with them, there without the session, and its answer would be kept as the backend's. Two
 * servers on 127.0.0.1 stand for the backend and the host a redirect names (`localhost`).
 */
class CourseChangeRedirectTest {

    /** Answers every request with [reply], and counts them. */
    private class Server(private val reply: String) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val port: Int = socket.localPort
        val requests = AtomicInteger()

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
                            repeat(length) { input.read() }
                            requests.incrementAndGet()
                            it.getOutputStream().write(reply.toByteArray())
                            it.getOutputStream().flush()
                        }
                    }
                }
            }
        }

        override fun close() = socket.close()
    }

    private val elsewhere = Server(ok("""{"term":"1151","version":"x","unchanged":false,"changes":[]}"""))
    private val backend = Server(
        "HTTP/1.1 307 Temporary Redirect\r\nLocation: http://localhost:${elsewhere.port}/v4/calendar/course-changes\r\n" +
            "Content-Length: 0\r\nConnection: close\r\n\r\n",
    )
    private val prefs = JvmContext().getSharedPreferences("course_change_redirect_test", 0).also { it.edit().clear().commit() }
    private val list = CourseChangeList.of("1151", listOf("CS3001301"), emptyList())
    private val signIn = SignInSeries().current

    @After
    fun tearDown() {
        elsewhere.close()
        backend.close()
    }

    private fun store(session: CourseChangeStore.Session?) =
        CourseChangeStore(prefs, OkHttpClient(), { "http://127.0.0.1:${backend.port}/v4" }, { true }, { list }, session)

    @Test
    fun `a redirect of the POST to another host sends nothing there, and the copy stays`() = runBlocking {
        val store = store(CourseChangeStore.Session(header = { "Bearer session" }, relogin = { false }))
        store.replaceFeed(FEED)

        assertFalse(store.refresh(signIn))

        assertEquals(1, backend.requests.get())
        assertEquals(0, elsewhere.requests.get())
        assertEquals(CourseChanges.decode(FEED), store.current())
    }

    @Test
    fun `a redirect of F-Droid's GET to another host sends nothing there, and the copy stays`() = runBlocking {
        val store = store(null)
        store.replaceFeed(FEED)

        assertFalse(store.refresh(signIn))

        assertEquals(1, backend.requests.get())
        assertEquals(0, elsewhere.requests.get())
        assertEquals(CourseChanges.decode(FEED), store.current())
    }

    private companion object {
        val FEED = """{"term":"1151","changes":[{"id":2,"course_no":"CC900","kind":"room","room":"T4-502","periods":["3"],"class_days":["2026-11-12"]}]}"""

        fun ok(body: String) =
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
    }
}
