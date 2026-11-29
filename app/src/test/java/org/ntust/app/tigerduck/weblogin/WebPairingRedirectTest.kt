package org.ntust.app.tigerduck.weblogin

import android.content.Context
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.network.backend.backendError
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A pairing request answered with a redirect goes nowhere else: the code in its body is for the
 * backend the app speaks to, and a redirect would carry it, without the session, to whatever host
 * the answer names. Two servers on this machine stand in for the backend and that host.
 */
class WebPairingRedirectTest {
    private val code = WebLoginCode("aB3_-xYz09QwErTyUiOpAsDfGhJkLzXcVbNm1234567")
    private val elsewhere = CopyOnWriteArrayList<String>()

    private val other = server { exchange ->
        elsewhere += exchange.requestBody.readBytes().decodeToString()
        val body = """{"confirmation_number": "0420", "client": {}, "expires_in": 120}""".toByteArray()
        exchange.sendResponseHeaders(200, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }

    private val backend = server { exchange ->
        exchange.requestBody.readBytes()
        exchange.responseHeaders.add("Location", "http://localhost:${other.address.port}/collect")
        exchange.sendResponseHeaders(redirectStatus, -1)
        exchange.close()
    }

    @Volatile
    private var redirectStatus = 307

    private fun server(handle: (com.sun.net.httpserver.HttpExchange) -> Unit): HttpServer =
        // IPv4 on purpose: the backend's address is 127.0.0.1, and localhost, the other host, reaches it too.
        HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0).apply {
            createContext("/") { exchange -> handle(exchange) }
            start()
        }

    private val client: WebPairingClient = run {
        val context = JvmContext()
        val prefs = AppPreferences(context).apply {
            announcementApiBaseUrlOverride = "http://127.0.0.1:${backend.address.port}/v3"
        }
        assertTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-web-pairing-redirect-test", Context.MODE_PRIVATE))
        tokens.save("access", "refresh", Long.MAX_VALUE)
        val http = OkHttpClient()
        WebPairingClient(AuthTokenManager(tokens, http, prefs, "device-1"), prefs, http)
    }

    @After
    fun stop() {
        backend.stop(0)
        other.stop(0)
    }

    @Test
    fun `a 307 or 308 to another host is a refusal, and the code goes no further`() = runTest {
        for (status in listOf(307, 308)) {
            redirectStatus = status
            for (route in listOf<suspend () -> Unit>(
                { client.inspect(code, testSignIn()) },
                { client.approve(code, testSignIn()) },
                { client.deny(code, testSignIn()) },
            )) {
                try {
                    route()
                    fail("a redirect was followed ($status)")
                } catch (e: Exception) {
                    assertEquals(status, e.backendError()?.status)
                }
            }
        }
        assertEquals(emptyList<String>(), elsewhere)
    }
}
