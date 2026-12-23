package org.ntust.app.tigerduck.ui.screen.home.snow

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.apphome.AppHomeStore
import org.ntust.app.tigerduck.util.JvmContext
import java.io.IOException

/**
 * Home snows while the portal's Snow switch is on (`snow` in `GET /v4/app-home`) and the stored
 * answer is fresh, the 7 days the greetings use, as the iPhone's `HomeSnow`; the switch reaches the
 * phone at the next refresh Home already makes.
 */
class HomeSnowGateTest {

    private val prefs = JvmContext().getSharedPreferences("app_home_snow_test", 0)
    private var now = 1_797_811_200_000L

    /** What the server answers next: a status, a body and an ETag, or null for a failure. */
    private var answer: Triple<Int, String, String?>? = Triple(200, answerWith(snow = "true"), "W/\"1\"")

    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val (code, body, etag) = answer ?: throw IOException("offline")
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("answer")
                .apply { if (etag != null) header("ETag", etag) }
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private val store = AppHomeStore(prefs, client, { "https://api.example.test/v4" }, "4.2.0", { now })
    private val forced = MutableStateFlow(false)
    private val gate = HomeSnowViewModel(store::fresh, store.revision, forced)

    @Test
    fun `it snows while the portal says so and the answer is fresh`() = runTest {
        assertFalse("nothing fetched yet", gate.snowing())

        assertTrue(store.refresh())
        assertTrue(gate.snowing())

        now += SEVEN_DAYS - 1
        assertTrue(gate.snowing())
        now += 1
        assertFalse("seven days without a fetch: the answer is no longer used", gate.snowing())

        answer = null
        store.refresh()
        assertFalse("a failure is no fetch", gate.snowing())
        answer = Triple(304, "", null)
        assertTrue(store.refresh())
        assertTrue("a 304 makes it fresh again", gate.snowing())
    }

    @Test
    fun `no snow while the switch is off, or from a backend before it`() = runTest {
        answer = Triple(200, answerWith(snow = "false"), "W/\"2\"")
        store.refresh()
        assertFalse(gate.snowing())

        answer = Triple(200, answerWith(snow = null), "W/\"3\"")
        store.refresh()
        assertFalse(gate.snowing())
    }

    @Test
    fun `the switch turned on or off reaches the phone at the next refresh, and moves the revision`() = runTest {
        store.refresh()
        assertTrue(gate.snowing())
        val revision = gate.revision.value

        answer = Triple(200, answerWith(snow = "false"), "W/\"2\"")
        store.refresh()
        assertFalse(gate.snowing())
        assertEquals(revision + 1, gate.revision.value)

        answer = Triple(200, answerWith(snow = "true"), "W/\"3\"")
        store.refresh()
        assertTrue(gate.snowing())
    }

    @Test
    fun `the debug override snows whatever the portal says`() = runTest {
        answer = Triple(200, answerWith(snow = "false"), "W/\"2\"")
        store.refresh()

        forced.value = true
        assertTrue(gate.snowing())
        forced.value = false
        assertFalse(gate.snowing())
    }

    private companion object {
        const val SEVEN_DAYS = 7L * 24 * 60 * 60 * 1000

        fun answerWith(snow: String?) =
            """{"greetings":[],"icon_order":["TigerDuck"]${snow?.let { ""","snow":$it""" }.orEmpty()}}"""
    }
}
