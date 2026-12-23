package org.ntust.app.tigerduck.network

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ReachabilityProbeTest {
    private val asked = mutableListOf<String>()

    private fun answered(base: String = "https://backend.test/v4", code: Int?): Boolean {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            asked += chain.request().url.toString()
            code ?: throw IOException("no network")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
                .header("Location", "https://portal.test/").body("".toResponseBody()).build()
        }.build()
        return runBlocking { ReachabilityProbe(client) { base }.answered() }
    }

    @Test
    fun `any answer under the backend's certificate proves the network`() {
        assertTrue(answered(code = 200))
        assertTrue(answered(code = 503))
        assertEquals(listOf("https://backend.test/health", "https://backend.test/health"), asked)
    }

    @Test
    fun `no answer, or a portal's to a plain HTTP backend, does not`() {
        assertFalse(answered(code = null))
        assertFalse(answered("http://10.0.2.2:40000/v4", code = 302))
        assertTrue(answered("http://10.0.2.2:40000/v4", code = 200))
    }
}
