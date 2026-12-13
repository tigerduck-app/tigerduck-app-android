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
            exchange.requestBody.readBytes()
            exchange.responseHeaders.add("Location", "http://api.tigerduck.app:${production.address.port}${exchange.requestURI}")
            exchange.sendResponseHeaders(307, -1)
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

    private fun update() = runTest {
        val context = JvmContext()
        val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:${development.address.port}/v3" }
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-redirect-test", Context.MODE_PRIVATE))
        tokens.clear()
        tokens.save("access-1", "refresh-1", expiresAt = Long.MAX_VALUE)
        val manager = AuthTokenManager(tokens, client, prefs, "device-1")
        runCatching { PushApiClient(client, prefs, manager).updateCredentials(TOKEN, manager.session.signIns.current) }
    }

    @Test
    fun `with a local Moodle a redirect carries no Moodle token on to production`() {
        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of("https://192.168.1.20:8443", TOKEN, "local-private"))

        update()

        assertEquals(emptyList<String>(), atProduction)
    }

    @Test
    fun `with NTUST's Moodle the update follows a redirect as it always did`() {
        update()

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
