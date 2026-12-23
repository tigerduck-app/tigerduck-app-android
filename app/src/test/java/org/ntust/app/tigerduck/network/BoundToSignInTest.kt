package org.ntust.app.tigerduck.network

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.shared.account.SignInSeries
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * [boundTo] over the session manager's guard and a shared cookie jar, against a local server: a walk
 * of several requests stays its own sign-in's, where each request alone would take the one it
 * starts under.
 */
class BoundToSignInTest {

    private val series = SignInSeries()
    private val scope = CoroutineScope(SupervisorJob())
    private val guard = AccountSessionGuard(AccountSession(series, scope))
    private val jar = SignInCookieJar()
    private val reached = CopyOnWriteArrayList<String>()

    /** Runs as each request arrives, before its answer. */
    @Volatile private var onRequest: (path: String) -> Unit = {}
    private lateinit var server: HttpServer

    private val shared = OkHttpClient.Builder()
        .apply { interceptors().add(0, guard.markCall) }
        .addNetworkInterceptor(guard.guardExchange)
        .cookieJar(jar)
        .build()

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val path = exchange.requestURI.path
                reached += path
                onRequest(path)
                exchange.responseHeaders.add("Set-Cookie", "session=departing; Path=/")
                if (path == "/redirect") exchange.responseHeaders.add("Location", "/landing")
                exchange.sendResponseHeaders(if (path == "/redirect") 302 else 200, -1)
                exchange.close()
            }
            start()
        }
    }

    @After
    fun stop() {
        server.stop(0)
        scope.cancel()
    }

    private fun request(path: String) = Request.Builder().url("http://127.0.0.1:${server.address.port}$path").build()

    private fun signOutAndIn() {
        series.end()
        series.open()
    }

    @Test
    fun `a request after the sign-in ended is not sent under the next one`() {
        val walk = shared.boundTo(series.current)
        walk.newCall(request("/one")).execute().close()
        signOutAndIn()

        assertTrue(runCatching { walk.newCall(request("/two")).execute().close() }.isFailure)

        assertEquals(listOf("/one"), reached)
    }

    @Test
    fun `a redirect and its cookies are held to the walk's sign-in too`() {
        val walk = shared.boundTo(series.current)
        onRequest = { signOutAndIn() }

        assertTrue(runCatching { walk.newCall(request("/redirect")).execute().close() }.isFailure)

        assertEquals(listOf("/redirect"), reached)
        assertTrue(jar.loadForRequest(request("/").url).isEmpty())
    }
}
