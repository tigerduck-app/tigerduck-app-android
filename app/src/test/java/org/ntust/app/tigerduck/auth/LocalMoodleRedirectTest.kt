package org.ntust.app.tigerduck.auth

import android.content.Context
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.ntust.app.tigerduck.push.PushApiClient
import org.ntust.app.tigerduck.push.PushApiException
import org.ntust.app.tigerduck.util.JvmContext
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * While a local Moodle is in use the credentials update follows no redirect: a development backend
 * answering 307 must not carry the Moodle token in the PATCH body on to production. Two servers on
 * the loopback stand in for the development backend and for production, which a client that names
 * `api.tigerduck.app` reaches through its own DNS: nothing here leaves the machine.
 */
class LocalMoodleRedirectTest {

    private val loopback = InetAddress.getLoopbackAddress()
    private val atProduction = CopyOnWriteArrayList<String>()
    private val atDevelopment = CopyOnWriteArrayList<String>()

    /** What the development backend answers the update with. */
    @Volatile
    private var redirect = 307

    private val production = HttpServer.create(InetSocketAddress(loopback, 0), 0).apply {
        createContext("/") { exchange ->
            atProduction += exchange.requestBody.readBytes().decodeToString()
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        start()
    }

    private val development = HttpServer.create(InetSocketAddress(loopback, 0), 0).apply {
        createContext("/") { exchange ->
            atDevelopment += "${exchange.requestMethod} ${exchange.requestURI.path} ${exchange.requestBody.readBytes().decodeToString()}"
            exchange.responseHeaders.add("Location", "http://api.tigerduck.app:${production.address.port}${exchange.requestURI}")
            exchange.sendResponseHeaders(redirect, -1)
            exchange.close()
        }
        start()
    }

    /** Every name, `api.tigerduck.app` among them, on the loopback. */
    private val client = OkHttpClient.Builder().dns(Dns { listOf(loopback) }).build()

    @After
    fun tearDown() {
        MoodleSite.setLocalMoodle(null)
        production.stop(0)
        development.stop(0)
    }

    /** The update's failure, or null once it went through. */
    private fun update(): Throwable? = runTestAnswer {
        val context = JvmContext()
        val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:${development.address.port}/v3" }
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-redirect-test", Context.MODE_PRIVATE))
        tokens.clear()
        tokens.save("access-1", "refresh-1", expiresAt = Long.MAX_VALUE)
        val manager = AuthTokenManager(tokens, client, prefs, "device-1")
        runCatching { PushApiClient(client, prefs, manager).updateCredentials(TOKEN, manager.session.signIns.current) }.exceptionOrNull()
    }

    private fun <T> runTestAnswer(body: suspend () -> T): T {
        var answer: Result<T>? = null
        runTest { answer = runCatching { body() } }
        return answer!!.getOrThrow()
    }

    @Test
    fun `with a local Moodle a 307 or a 308 fails the update, and carries no Moodle token on to production`() {
        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of("https://192.168.1.20:8443", TOKEN, "local-private"))

        listOf(307, 308).forEach { status ->
            redirect = status
            atDevelopment.clear()

            val failure = update()

            assertEquals("$status", status, (failure as? PushApiException)?.statusCode)
            assertTrue("$status: ${atDevelopment.toList()}", atDevelopment.single().startsWith("PATCH ") && TOKEN in atDevelopment.single())
            assertEquals("$status", emptyList<String>(), atProduction)
        }
    }

    @Test
    fun `with NTUST's Moodle the update follows a redirect as it always did`() {
        assertEquals(null, update())

        assertTrue(atDevelopment.toString(), atDevelopment.single().startsWith("PATCH "))
        assertTrue(atProduction.toString(), atProduction.single().contains(TOKEN))
    }

    @Test
    fun `production is TigerDuck's host however it is spelled`() {
        listOf("https://api.tigerduck.app./v3", "https://API.TigerDuck.app/v4").forEach {
            assertTrue(it, MoodleTokenWithheldException.isProduction(it))
        }
    }

    private companion object {
        const val TOKEN = "local-made-up"
    }
}
