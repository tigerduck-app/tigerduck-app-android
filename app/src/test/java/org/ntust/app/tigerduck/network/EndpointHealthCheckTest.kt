package org.ntust.app.tigerduck.network

import android.app.Application
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/** What an address must answer to be saved as the API endpoint. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class EndpointHealthCheckTest {

    private val health = """{"status":"ok"}"""
    private val version = """{"version":"4.20.0","api_base_path":"/v3","api_v4_base_path":"/v4"}"""

    /** Answers each path with its body, and any other with a 404. */
    private fun probe(vararg answers: Pair<String, String>, base: String = "http://192.168.1.5:40100/v4") = runBlocking {
        val bodies = mapOf(*answers)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val body = bodies[chain.request().url.encodedPath]
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("")
                .code(if (body == null) 404 else 200).body(body.orEmpty().toResponseBody("application/json".toMediaType())).build()
        }.build()
        EndpointHealthCheck(client).probe(base)
    }

    @Test
    fun `a backend answers health and names its v4 base path`() {
        assertEquals(EndpointHealthCheck.Result.Ok, probe("/health" to health, "/version" to version))
        assertEquals(
            "behind a path prefix",
            EndpointHealthCheck.Result.Ok,
            probe("/tigerduck/health" to health, "/tigerduck/version" to version, base = "https://example.com/tigerduck/v4"),
        )
    }

    /** As the backend's own portal, one port away: healthy, and its web page for every other path. */
    @Test
    fun `another service that is healthy is no backend`() {
        assertEquals(EndpointHealthCheck.Result.NotTigerDuck, probe("/health" to health, "/version" to "<!doctype html><html></html>"))
        assertEquals(EndpointHealthCheck.Result.NotTigerDuck, probe("/health" to health))
    }

    @Test
    fun `a backend too old for v4 is refused`() {
        for (old in listOf("""{"version":"3.10.1","api_base_path":"/v3"}""", """{"api_v4_base_path":""}""", """{"api_v4_base_path":null}""")) {
            assertEquals(old, EndpointHealthCheck.Result.NotTigerDuck, probe("/health" to health, "/version" to old))
        }
    }

    /** Settings waits for the whole check, so a slow health leaves version what is left of the wait. */
    @Test
    fun `both requests share one wait`() {
        val waits = mutableListOf<Long>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            waits += chain.call().timeout().timeoutNanos()
            Thread.sleep(50)
            val body = if (chain.request().url.encodedPath == "/health") health else version
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("").code(200)
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()

        assertEquals(EndpointHealthCheck.Result.Ok, runBlocking { EndpointHealthCheck(client).probe("http://192.168.1.5:40100/v4") })
        assertEquals(2, waits.size)
        assertTrue("$waits", waits[1] <= waits[0] - 50_000_000L)
    }

    @Test
    fun `an unhealthy backend is refused, and no answer is unreachable`() {
        assertEquals(EndpointHealthCheck.Result.NotTigerDuck, probe("/health" to """{"status":"down"}""", "/version" to version))
        val silent = OkHttpClient.Builder().addInterceptor { throw IOException("refused") }.build()
        assertTrue(runBlocking { EndpointHealthCheck(silent).probe("http://192.168.1.5/v4") } is EndpointHealthCheck.Result.Unreachable)
    }
}
