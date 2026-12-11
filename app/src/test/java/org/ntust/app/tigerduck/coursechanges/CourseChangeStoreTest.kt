package org.ntust.app.tigerduck.coursechanges

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.util.JvmContext

/** Ported from iOS `CourseChangesTests`' store cases. */
@OptIn(ExperimentalCoroutinesApi::class)
class CourseChangeStoreTest {

    private val prefs = JvmContext().getSharedPreferences("course_changes_test", 0).also { it.edit().clear().commit() }
    private var base = "https://api.example.test/v3"
    private var onboarded = true
    private val requests = mutableListOf<Request>()

    /** What the server answers next: a status, a body and an ETag. */
    private var answer: Triple<Int, String, String?> = Triple(200, FEED, "W/\"1\"")

    /** Run as the server answers, as an endpoint change that comes while a request is out. */
    private var whileAnswering: () -> Unit = {}

    /** The call the server answered last, for a test to see whether it was cancelled. */
    @Volatile private var lastCall: okhttp3.Call? = null

    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            lastCall = chain.call()
            requests += chain.request()
            whileAnswering()
            val (code, body, etag) = answer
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

    private fun store() = CourseChangeStore(prefs, client, { base }, { onboarded })

    @Test
    fun `the store sends its ETag, keeps its copy on a 304 or a 404 and replaces it on a 200`() = runTest {
        val store = store()
        assertTrue(store.refresh())
        assertNull("nothing stored, nothing to match", requests.last().header("If-None-Match"))
        assertEquals("https://api.example.test/v3/calendar/course-changes?kinds=assessment,online", requests.last().url.toString())
        val first = store.current()
        assertEquals(CourseChanges.decode(FEED), first)

        answer = Triple(304, "", null)
        assertTrue(store.refresh())
        assertEquals("W/\"1\"", requests.last().header("If-None-Match"))
        assertEquals(first, store.current())

        answer = Triple(404, """{"detail":"no current term"}""", null)
        assertFalse(store.refresh())
        assertEquals(first, store.current())

        answer = Triple(200, OTHER_FEED, "W/\"2\"")
        assertTrue(store.refresh())
        assertEquals(CourseChanges.decode(OTHER_FEED), store.current())
        assertEquals("a new store reads the copy kept", CourseChanges.decode(OTHER_FEED), store().current())
        store().refresh()
        assertEquals("W/\"2\"", requests.last().header("If-None-Match"))
    }

    /** openspec `course-change-assessments`, "First launch after the update" (ADR 0031). */
    @Test
    fun `a copy an older build asked for without kinds shows until the new kinds replace it, and its ETag is not sent`() = runTest {
        prefs.edit().putString("payload", NOTE_FEED).putString("etag", "W/\"old\"").putString("endpoint", base).commit()
        val store = store()
        assertEquals("the older build's notes still show", CourseChanges.decode(NOTE_FEED), store.current())

        answer = Triple(304, "", null)
        assertTrue(store.refresh())
        assertNull("a copy of other kinds is never revalidated", requests.last().header("If-None-Match"))
        assertEquals("?kinds=assessment,online", "?" + requests.last().url.encodedQuery)

        answer = Triple(200, KINDS_FEED, "W/\"kinds\"")
        assertTrue(store.refresh())
        assertNull(requests.last().header("If-None-Match"))
        assertEquals(CourseChanges.decode(KINDS_FEED), store.current())
        store().refresh()
        assertEquals("the new copy is revalidated", "W/\"kinds\"", requests.last().header("If-None-Match"))
    }

    @Test
    fun `a feed that cannot be read keeps the copy before it`() = runTest {
        val store = store()
        store.refresh()
        answer = Triple(200, "[]", "W/\"3\"")
        assertFalse(store.refresh())
        assertEquals(CourseChanges.decode(FEED), store.current())
        store.refresh()
        assertEquals("the copy's ETag stays", "W/\"1\"", requests.last().header("If-None-Match"))
    }

    @Test
    fun `a stored feed this build cannot read is fetched again`() = runTest {
        store().refresh()
        prefs.edit().putString("payload", "{not json").commit()
        val store = store()
        assertEquals(CourseChanges.EMPTY, store.current())
        store.refresh()
        assertNull(requests.last().header("If-None-Match"))
        assertEquals(CourseChanges.decode(FEED), store.current())
    }

    @Test
    fun `an unreadable stored feed sends no ETag, even when the refresh is the store's first read`() = runTest {
        store().refresh()
        prefs.edit().putString("payload", "{not json").commit()
        val store = store()
        answer = Triple(304, "", null)
        store.refresh()
        assertNull(requests.last().header("If-None-Match"))
    }

    @Test
    fun `another endpoint's feed is not shown, and is fetched again whole`() = runTest {
        store().refresh()
        base = "https://other.example.test/v3"
        val store = store()
        assertEquals(CourseChanges.EMPTY, store.current())
        answer = Triple(200, OTHER_FEED, "W/\"9\"")
        store.refresh()
        assertNull(requests.last().header("If-None-Match"))
        assertEquals("https://other.example.test/v3/calendar/course-changes?kinds=assessment,online", requests.last().url.toString())
        assertEquals(CourseChanges.decode(OTHER_FEED), store.current())
    }

    @Test
    fun `a running store drops its feed when the endpoint moves, before the new one answers`() = runTest {
        val store = store()
        store.refresh()
        base = "https://other.example.test/v3"
        answer = Triple(500, "", null)
        store.refresh()
        assertEquals(CourseChanges.EMPTY, store.current())
    }

    @Test
    fun `a move drops the feed at once and cancels the request still out at the old backend`() = runTest {
        val store = store()
        store.refresh()
        val stalled = java.util.concurrent.CountDownLatch(1)
        val reached = java.util.concurrent.CountDownLatch(1)
        var call: okhttp3.Call? = null
        whileAnswering = {
            reached.countDown()
            stalled.await(5, java.util.concurrent.TimeUnit.SECONDS)
        }
        val out = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { store.refresh() }
        assertTrue(reached.await(5, java.util.concurrent.TimeUnit.SECONDS))
        call = lastCall

        base = "https://other.example.test/v3"
        store.endpointMoved()
        assertEquals("dropped before the old request ends", CourseChanges.EMPTY, store.current())
        assertTrue("the old request is cancelled", call!!.isCanceled())

        stalled.countDown()
        out.await()
        assertEquals(CourseChanges.EMPTY, store.current())
        whileAnswering = {}
        answer = Triple(200, OTHER_FEED, "W/\"9\"")
        store.refresh()
        assertEquals(CourseChanges.decode(OTHER_FEED), store.current())
    }

    @Test
    fun `a feed no server sent replaces the copy, a request out keeps nothing, and its ETag goes`() = runTest {
        val store = store()
        store.refresh()
        val stalled = java.util.concurrent.CountDownLatch(1)
        val reached = java.util.concurrent.CountDownLatch(1)
        whileAnswering = {
            reached.countDown()
            stalled.await(5, java.util.concurrent.TimeUnit.SECONDS)
        }
        answer = Triple(200, OTHER_FEED, "W/\"2\"")
        val out = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { store.refresh() }
        assertTrue(reached.await(5, java.util.concurrent.TimeUnit.SECONDS))

        store.replaceFeed(NOTE_FEED)
        assertEquals(CourseChanges.decode(NOTE_FEED), store.current())
        stalled.countDown()
        out.await()
        assertEquals("the answer to the request out is not kept", CourseChanges.decode(NOTE_FEED), store.current())
        assertEquals("kept on the device", CourseChanges.decode(NOTE_FEED), store().current())

        whileAnswering = {}
        answer = Triple(500, "", null)
        store.refresh()
        assertNull("no ETag of the feed before it", requests.last().header("If-None-Match"))
        assertEquals("a failed refresh keeps it", CourseChanges.decode(NOTE_FEED), store.current())
    }

    @Test
    fun `replacing the feed with none drops it`() = runTest {
        val store = store()
        store.replaceFeed(NOTE_FEED)
        store.replaceFeed(null)
        assertEquals(CourseChanges.EMPTY, store.current())
        assertEquals(CourseChanges.EMPTY, store().current())
        store.refresh()
        assertNull(requests.last().header("If-None-Match"))
        assertEquals("the next refresh asks for the whole term", CourseChanges.decode(FEED), store.current())
    }

    @Test
    fun `an answer from an endpoint that moved while it was out is dropped`() = runTest {
        val store = store()
        whileAnswering = { base = "https://other.example.test/v3" }
        assertFalse(store.refresh())
        assertEquals(CourseChanges.EMPTY, store.current())
        whileAnswering = {}
        store.refresh()
        assertNull("nothing was kept from the old endpoint", requests.last().header("If-None-Match"))
    }

    @Test
    fun `the store asks nothing before onboarding ends`() = runTest {
        onboarded = false
        assertFalse(store().refresh())
        assertTrue(requests.isEmpty())
    }

    /** What publishes to the watch again on a new feed (TigerDuckApp); the launch publish sends the held one. */
    @Test
    fun `a new feed publishes to the watch again, the held copy, a 304 and the same feed do not`() = runTest {
        val store = store()
        var publishes = 0
        backgroundScope.launch { store.onEachNewFeed { publishes++ } }
        runCurrent()
        assertEquals("the copy held at launch", 0, publishes)

        store.refresh()
        runCurrent()
        assertEquals(1, publishes)

        answer = Triple(304, "", null)
        store.refresh()
        runCurrent()
        answer = Triple(200, FEED, "W/\"3\"")
        store.refresh()
        runCurrent()
        assertEquals("a 304, and the same feed under another ETag", 1, publishes)

        answer = Triple(200, OTHER_FEED, "W/\"2\"")
        store.refresh()
        runCurrent()
        assertEquals(2, publishes)
    }

    private companion object {
        val FEED = """
            {"term":"1151","changes":[
              {"id":1,"course_no":"CC900","kind":"cancelled","periods":null,"class_days":["2026-11-05"],
               "updated_at":"2026-10-30T00:00:00Z"}]}
        """.trimIndent()
        val NOTE_FEED = """
            {"term":"1151","changes":[
              {"id":14,"course_no":"CC900","kind":"note","note_zh":"期中考","note_en":"Midterm exam","periods":null,
               "class_days":["2026-11-05"],"updated_at":"2026-10-30T00:00:00Z"}]}
        """.trimIndent()
        val KINDS_FEED = """
            {"term":"1151","changes":[
              {"id":14,"course_no":"CC900","kind":"assessment","note_zh":"期中考","note_en":"Midterm exam","periods":null,
               "class_days":["2026-11-05"],"updated_at":"2026-11-21T00:00:00Z"}]}
        """.trimIndent()
        val OTHER_FEED = """
            {"term":"1151","changes":[
              {"id":2,"course_no":"CC900","kind":"room","room":"T4-502","periods":["3"],"class_days":["2026-11-12"],
               "updated_at":"2026-10-31T00:00:00Z"}]}
        """.trimIndent()
    }
}
