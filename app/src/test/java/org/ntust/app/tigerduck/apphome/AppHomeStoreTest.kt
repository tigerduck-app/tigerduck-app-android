package org.ntust.app.tigerduck.apphome

import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.ntust.app.tigerduck.update.MinimumVersion
import org.ntust.app.tigerduck.util.JvmContext
import java.io.IOException

/**
 * `GET /v4/app-home` (docs/api-v4.md, MOCK-SPEC 3.4-3.5), as the iPhone's `AppHomeFetch`
 * (`AppHomeTests`): revalidated with the stored ETag, a 304 counted as a fetch, the whole answer
 * kept and used for 7 days from its last fetch.
 */
class AppHomeStoreTest {

    private val prefs = JvmContext().getSharedPreferences("app_home_test", 0)
    private var base = "https://api.example.test/v4"
    private var now = 1_796_169_600_000L
    private val requests = mutableListOf<Request>()

    /** What the server answers next: a status, a body and an ETag, or null for a failure. */
    private var answer: Triple<Int, String, String?>? = Triple(200, ANSWER, "W/\"1\"")

    /** Run as the server answers, as an endpoint change that comes while a request is out. */
    private var whileAnswering: () -> Unit = {}

    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            requests += chain.request()
            whileAnswering()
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

    private fun store(version: String = "4.1.1", channel: String = "play") =
        AppHomeStore(prefs, client, { base }, version, { now }, MinimumVersion(channel, version, "https://api.example.test/v4"))

    @Test
    fun `it asks without an account for this app and version, at the backend's base`() = runTest {
        assertTrue(store().refresh())

        val sent = requests.single()
        assertEquals("GET", sent.method)
        assertEquals("https://api.example.test/v4/app-home?platform=android&app_version=4.1.1", sent.url.toString())
        assertNull(sent.header("Authorization"))
        assertNull("nothing stored, nothing to match", sent.header("If-None-Match"))
    }

    @Test
    fun `the whole answer is kept with its ETag, and a new store reads it`() = runTest {
        store().refresh()

        val kept = store().fresh()
        assertNotNull(kept)
        assertEquals(listOf("TigerDuckChristmas", "NotInThisBuild", "TigerDuck"), kept!!.iconOrder)
        assertEquals("the greetings too, for the Home greeting to come", ANSWER, kept.body)
        assertEquals(now, kept.fetchedAtMs)
    }

    @Test
    fun `every refresh revalidates, a 304 keeps the answer and counts as a fetch, and a change replaces it`() = runTest {
        val store = store()
        store.refresh()
        val fetched = now

        now += SIX_DAYS
        answer = Triple(304, "", null)
        assertTrue(store.refresh())
        assertEquals("W/\"1\"", requests.last().header("If-None-Match"))
        assertEquals(listOf("TigerDuckChristmas", "NotInThisBuild", "TigerDuck"), store.fresh()?.iconOrder)
        assertEquals(fetched + SIX_DAYS, store.fresh()?.fetchedAtMs)

        now += SIX_DAYS
        assertNotNull("the 304 started its seven days again", store.fresh())

        answer = Triple(200, CHANGED, "W/\"2\"")
        assertTrue(store.refresh())
        assertEquals("W/\"1\"", requests.last().header("If-None-Match"))
        assertEquals(listOf("Naihu"), store.fresh()?.iconOrder)
        store().refresh()
        assertEquals("W/\"2\"", requests.last().header("If-None-Match"))
    }

    @Test
    fun `a kept answer and a 304 each move the revision Home reads the greeting again on, and nothing else does`() = runTest {
        val store = store()
        val start = store.revision.value

        store.refresh()
        assertEquals(start + 1, store.revision.value)
        assertEquals("the greeting rules read", listOf(1L), store.fresh()?.greetings?.map { it.id })

        answer = Triple(304, "", null)
        store.refresh()
        assertEquals(start + 2, store.revision.value)

        answer = Triple(503, "", null)
        store.refresh()
        answer = null
        store.refresh()
        assertEquals(start + 2, store.revision.value)
    }

    @Test
    fun `an answer not fetched for seven days is not used`() = runTest {
        val store = store()
        store.refresh()

        now += SEVEN_DAYS - 1
        assertNotNull(store.fresh())

        now += 1
        assertNull(store.fresh())

        answer = null
        assertFalse("a failure is no fetch", store.refresh())
        answer = Triple(500, """{"error":"internal_error"}""", null)
        assertFalse(store.refresh())
        assertNull(store.fresh())
        assertEquals("the stale answer's ETag still revalidates it", "W/\"1\"", requests.last().header("If-None-Match"))

        answer = Triple(304, "", null)
        assertTrue(store.refresh())
        assertNotNull("a 304 makes it fresh again", store.fresh())
    }

    @Test
    fun `a failed or unreadable answer keeps the one before it`() = runTest {
        val store = store()
        store.refresh()

        answer = Triple(503, "", null)
        assertFalse(store.refresh())
        answer = Triple(200, "[]", "W/\"3\"")
        assertFalse(store.refresh())
        answer = Triple(200, """{"greetings":[]}""", "W/\"4\"")
        assertFalse("an answer with no icon order is not one", store.refresh())

        assertEquals(listOf("TigerDuckChristmas", "NotInThisBuild", "TigerDuck"), store.fresh()?.iconOrder)
        answer = Triple(304, "", null)
        store.refresh()
        assertEquals("the answer's ETag stays", "W/\"1\"", requests.last().header("If-None-Match"))
    }

    @Test
    fun `a stored answer this build cannot read is fetched again whole`() = runTest {
        store().refresh()
        prefs.edit().putString("payload", "{not json").commit()
        val store = store()

        assertNull(store.fresh())
        answer = Triple(304, "", null)
        store.refresh()
        assertNull(requests.last().header("If-None-Match"))
    }

    @Test
    fun `another endpoint's answer is not used, nor its ETag sent, and an answer for the old one is not kept`() = runTest {
        store().refresh()
        base = "https://other.example.test/v4"
        val store = store()

        assertNull(store.fresh())
        answer = Triple(200, CHANGED, "W/\"other\"")
        store.refresh()
        assertNull(requests.last().header("If-None-Match"))
        assertEquals(listOf("Naihu"), store.fresh()?.iconOrder)

        whileAnswering = { base = "https://third.example.test/v4" }
        answer = Triple(200, ANSWER, "W/\"late\"")
        assertFalse(store.refresh())
        assertNull("the answer came from a backend no longer the one", store.fresh())
    }

    /** #611: told without an account, on Play and F-Droid each by its own minimum. */
    @Test
    fun `an answer whose minimum is above the running version says so, and one lowered or gone takes it back`() = runTest {
        val store = store()
        assertFalse(store.belowMinimum.value)
        answer = Triple(200, minimums("4.2.0", "4.1.1"), "W/\"min\"")
        store.refresh()
        assertTrue(store.belowMinimum.value)
        store("4.1.1-fdroid", "fdroid").let {
            it.refresh()
            assertFalse("F-Droid's is its own", it.belowMinimum.value)
        }

        answer = Triple(200, minimums("4.1.1", "4.1.1"), "W/\"lower\"")
        store.refresh()
        assertFalse(store.belowMinimum.value)
        answer = Triple(200, minimums("4.2.0", "4.1.1"), "W/\"min\"")
        store.refresh()
        answer = Triple(200, ANSWER, "W/\"1\"")
        store.refresh()
        assertFalse("a backend that names none", store.belowMinimum.value)
    }

    @Test
    fun `a failure, an error or a page in the way of the answer changes nothing, whichever way it stood`() = runTest {
        val inTheWay = listOf(
            null,
            Triple(503, "", null),
            Triple(410, """{"error":"api_retired"}""", null),
            Triple(200, "<html>Sign in to the Wi-Fi</html>", null),
            Triple(200, """{"minimum_versions":{"play":"9.0"}}""", null),
        )
        val served = store()
        for (it in inTheWay) {
            answer = it
            served.refresh()
            assertFalse("$it", served.belowMinimum.value)
        }

        val refused = store()
        answer = Triple(200, minimums("4.2.0", null), "W/\"min\"")
        refused.refresh()
        for (it in inTheWay) {
            answer = it
            refused.refresh()
            assertTrue("$it", refused.belowMinimum.value)
        }
    }

    @Test
    fun `a stored answer says nothing until the backend confirms it, and never of a newer build`() = runTest {
        answer = Triple(200, minimums("4.2.0", null), "W/\"min\"")
        store().refresh()

        answer = null
        val offline = store()
        offline.refresh()
        assertFalse("the next launch, offline", offline.belowMinimum.value)

        answer = Triple(304, "", null)
        offline.refresh()
        assertTrue("the backend says it still holds", offline.belowMinimum.value)

        val updated = store("4.2.0")
        updated.refresh()
        assertFalse("the update meets it", updated.belowMinimum.value)
    }

    /** The clock decides how long a greeting shows, and must not decide this. */
    @Test
    fun `a clock far off, or one that jumps, changes nothing`() = runTest {
        for (clock in listOf(0L, Long.MAX_VALUE / 2)) {
            now = clock
            answer = Triple(200, minimums("4.2.0", null), "W/\"min\"")
            val store = store()
            store.refresh()
            assertTrue("refused at $clock", store.belowMinimum.value)

            now = Long.MAX_VALUE / 2 - clock
            assertTrue("still refused once the clock moved from $clock", store.belowMinimum.value)
            answer = Triple(304, "", null)
            store.refresh()
            assertTrue("and confirmed there", store.belowMinimum.value)

            answer = Triple(200, minimums("4.1.1", null), "W/\"met\"")
            store.refresh()
            assertFalse("met at $now", store.belowMinimum.value)
        }
    }

    @Test
    fun `a self-hosted backend's minimum is not followed, and moving to one takes the official one's back`() = runTest {
        answer = Triple(200, minimums("4.2.0", null), "W/\"min\"")
        val store = store()
        store.refresh()
        assertTrue(store.belowMinimum.value)

        base = "https://duck.example.test/v4"
        store.refresh()
        assertFalse(store.belowMinimum.value)
    }

    @Test
    fun `minimums this build cannot read cost nothing else of the answer`() = runTest {
        val store = store()
        for (field in listOf("null", "[]", "\"9.0\"", "{\"play\":9}", "{\"play\":null}", "{\"play\":{}}")) {
            answer = Triple(200, """{"icon_order":["Naihu"],"minimum_versions":$field}""", null)
            assertTrue(field, store.refresh())
            assertFalse(field, store.belowMinimum.value)
            assertEquals(listOf("Naihu"), store.fresh()?.iconOrder)
        }
    }

    /** The calendar's GET tells the status dot whether the backend is up; this one does not. */
    @Test
    fun `it tells the server status nothing`() = runTest {
        ServerStatusTracker.reset()
        val before = ServerStatusTracker.statuses.value

        answer = null
        store().refresh()
        answer = Triple(500, "", null)
        store().refresh()
        answer = Triple(200, ANSWER, "W/\"1\"")
        store().refresh()

        assertEquals(before, ServerStatusTracker.statuses.value)
    }

    private companion object {
        const val SEVEN_DAYS = 7L * 24 * 60 * 60 * 1000
        const val SIX_DAYS = 6L * 24 * 60 * 60 * 1000

        val ANSWER = """
            {"greetings":[{"id":1,"start":"00:00","end":"00:00","weekdays":[],"date_from":null,"date_to":null,
            "weight":1,"text_zh":"你好","text_en":"Hello"}],
            "icon_order":["TigerDuckChristmas","NotInThisBuild","TigerDuck"],"fetched_at":"2026-12-02T00:00:00Z"}
        """.trimIndent()

        /** An answer with [play]'s and [fdroid]'s minimums, as the backend is asked to give them (#611). */
        fun minimums(play: String?, fdroid: String?): String {
            fun json(version: String?) = version?.let { "\"$it\"" } ?: "null"
            return """{"greetings":[],"icon_order":[],"minimum_versions":{"apple":null,"play":${json(play)},"fdroid":${json(fdroid)}}}"""
        }

        const val CHANGED = """{"greetings":[],"icon_order":["Naihu"],"fetched_at":"2026-12-02T00:02:00Z"}"""
    }
}
