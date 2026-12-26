package org.ntust.app.tigerduck.network

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Over real sockets on 127.0.0.1, so what OkHttp does of its own, such as a redirect, counts; the project has no MockWebServer. */
class ReachabilityProbeTest {

    /** Answers every request on a connection with [reply], and keeps it open, as a server a pool would reuse does. */
    private class Server(private val socket: ServerSocket, private val reply: String) : AutoCloseable {
        val port: Int = socket.localPort
        val connections = AtomicInteger()
        val requests = AtomicInteger()

        init {
            thread(isDaemon = true) {
                while (true) {
                    val connection = runCatching { socket.accept() }.getOrNull() ?: break
                    connections.incrementAndGet()
                    thread(isDaemon = true) {
                        val _ = runCatching {
                            connection.use {
                                val input = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                                while (true) {
                                    var line = input.readLine() ?: break
                                    while (line.isNotEmpty()) line = input.readLine() ?: break
                                    requests.incrementAndGet()
                                    it.getOutputStream().apply { write(reply.toByteArray()); flush() }
                                }
                            }
                        }
                    }
                }
            }
        }

        override fun close() = socket.close()
    }

    private val servers = mutableListOf<Server>()

    @After
    fun tearDown() = servers.forEach { it.close() }

    private fun reply(status: String, body: String = "", headers: String = "") =
        "HTTP/1.1 $status\r\n${headers}Content-Length: ${body.length}\r\n\r\n$body"

    private val healthy = reply("200 OK", """{"status":"ok"}""")

    private fun http(reply: String) = Server(ServerSocket(0, 50, InetAddress.getLoopbackAddress()), reply).also { servers += it }

    private fun https(certificate: HeldCertificate, reply: String): Server {
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val socket = tls.sslContext().serverSocketFactory.createServerSocket(0, 50, InetAddress.getLoopbackAddress())
        return Server(socket, reply).also { servers += it }
    }

    private fun certificate() = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()

    private fun trusting(certificate: HeldCertificate): OkHttpClient {
        val tls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        return OkHttpClient.Builder().sslSocketFactory(tls.sslSocketFactory(), tls.trustManager).build()
    }

    private fun answered(server: Server, scheme: String = "http", client: OkHttpClient = OkHttpClient()): Boolean =
        answered(server.port, scheme, client)

    private fun answered(port: Int, scheme: String = "http", client: OkHttpClient = OkHttpClient()): Boolean =
        runBlocking { ReachabilityProbe(client) { "$scheme://127.0.0.1:$port/v4" }.answered() }

    @Test
    fun `any answer under the backend's certificate proves the network, an error's or a redirect's too`() {
        val certificate = certificate()
        for (reply in listOf(healthy, reply("503 Service Unavailable"), reply("302 Found", headers = "Location: http://127.0.0.1:1/\r\n"))) {
            assertTrue(reply, answered(https(certificate, reply), "https", trusting(certificate)))
        }
    }

    @Test
    fun `an answer under another certificate, as a portal's, does not`() {
        val portal = https(certificate(), healthy)

        assertFalse(answered(portal, "https", trusting(certificate())))
        assertEquals(0, portal.requests.get())
    }

    @Test
    fun `a redirect is not followed`() {
        val elsewhere = http(healthy)
        val portal = http(reply("302 Found", headers = "Location: http://127.0.0.1:${elsewhere.port}/health\r\n"))

        assertFalse(answered(portal))
        assertEquals(0, elsewhere.requests.get())
    }

    @Test
    fun `a plain HTTP backend must give its health, not a portal's page`() {
        assertTrue(answered(http(healthy)))
        assertFalse(answered(http(reply("200 OK", "<html>Sign in</html>"))))
    }

    /** Port 1, where nothing listens: one just closed may be taken again, or still be answered on. */
    @Test
    fun `no answer is none`() {
        assertFalse(answered(port = 1))
    }

    /** A pooled one may go over the network from before the one asked about. */
    @Test
    fun `each probe opens a connection of its own, the shared client's included`() {
        val server = http(healthy)
        val shared = OkHttpClient()
        shared.newCall(okhttp3.Request.Builder().url("http://127.0.0.1:${server.port}/").build()).execute().use { it.body.string() }

        assertTrue(answered(server, client = shared))
        assertTrue(answered(server, client = shared))

        assertEquals(3, server.connections.get())
    }
}
