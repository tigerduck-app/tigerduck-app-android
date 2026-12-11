package org.ntust.app.tigerduck.academic

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.ServerStatus
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.ntust.app.tigerduck.util.JvmContext
import java.net.ProtocolException

/**
 * The academic calendar's GET, the one call that says whether the backend answers when sync is
 * off: a 5xx is asked again after 1 s, 3 s and 5 s, TigerSync spinning meanwhile, and its
 * reachability is said once, after the last attempt (#882). A 4xx is said at once.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AcademicCalendarStoreRetryTest {

    private lateinit var context: Context
    private lateinit var prefs: AppPreferences
    private val codes = mutableListOf<Int>()
    private val askedAt = mutableListOf<Long>()

    /** What the dot was told as each request went out. */
    private val retryingSeen = mutableListOf<Int?>()
    private val statusSeen = mutableListOf<ServerStatus>()

    @Before
    fun setUp() {
        context = JvmContext()
        prefs = AppPreferences(context)
        ServerStatusTracker.setCloudSyncEnabled(false)
    }

    @After
    fun tearDown() {
        ServerStatusTracker.reset()
        ServerStatusTracker.setCloudSyncEnabled(true)
    }

    /** Answers with each of [answers] in turn, the last one from then on; notes when it was asked. */
    private fun store(now: () -> Long, vararg answers: Int): AcademicCalendarStore {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                askedAt += now()
                retryingSeen += ServerStatusTracker.retrying.value[ServerKind.BACKEND]
                statusSeen += ServerStatusTracker.status(ServerKind.BACKEND)
                val answer = answers.getOrElse(codes.size) { answers.last() }
                codes += answer
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(if (answer < 0) 200 else answer)
                    .message("answer")
                    .body(
                        when (answer) {
                            BROKEN_OFF -> brokenOff()
                            UNREADABLE -> "{ not json".toResponseBody("application/json".toMediaType())
                            else -> CALENDAR.toResponseBody("application/json".toMediaType())
                        },
                    )
                    .build()
            }
            .build()
        return AcademicCalendarStore(context, client, prefs)
    }

    @Test
    fun `a server error is asked again until the backend answers, and only then reported`() = runTest {
        val store = store({ currentTime }, 503, 502, 200)

        assertTrue(store.refresh())

        assertEquals(listOf(0L, 1_000L, 4_000L), askedAt)
        assertEquals("spinning from the first failure on", listOf(null, 1, 1), retryingSeen)
        assertEquals("nothing reported meanwhile", List(3) { ServerStatus.UNKNOWN }, statusSeen)
        assertEquals(ServerStatus.OK, ServerStatusTracker.status(ServerKind.BACKEND))
        assertTrue(ServerStatusTracker.retrying.value.isEmpty())
    }

    /** A 200 whose body breaks off as it is read, as a dropped connection does. */
    private fun brokenOff(): ResponseBody = object : ResponseBody() {
        override fun contentType() = "application/json".toMediaType()
        override fun contentLength() = -1L
        override fun source(): BufferedSource = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long = throw ProtocolException("unexpected end of stream")
            override fun timeout() = Timeout.NONE
            override fun close() = Unit
        }.buffer()
    }

    @Test
    fun `an answer that breaks off is not reported reachable before it is asked again`() = runTest {
        val store = store({ currentTime }, BROKEN_OFF, 200)

        assertTrue(store.refresh())

        assertEquals(listOf(0L, 1_000L), askedAt)
        assertEquals("nothing reported before the retry", listOf(ServerStatus.UNKNOWN, ServerStatus.UNKNOWN), statusSeen)
        assertEquals(ServerStatus.OK, ServerStatusTracker.status(ServerKind.BACKEND))
    }

    @Test
    fun `an answer that cannot be read is reported once, as unreachable, never first as reachable`() = runTest {
        val store = store({ currentTime }, 503, UNREADABLE)
        val reported = mutableListOf<ServerStatus?>()
        val watcher = CoroutineScope(Dispatchers.Unconfined).launch {
            ServerStatusTracker.statuses.collect { reported += it[ServerKind.BACKEND] }
        }

        assertFalse(store.refresh())
        watcher.cancel()

        assertEquals(listOf(0L, 1_000L), askedAt)
        assertEquals(listOf(null, ServerStatus.FAILED), reported)
    }

    @Test
    fun `a backend still failing after the last retry is reported unreachable`() = runTest {
        val store = store({ currentTime }, 503)

        assertFalse(store.refresh())

        assertEquals(listOf(0L, 1_000L, 4_000L, 9_000L), askedAt)
        assertEquals(ServerStatus.FAILED, ServerStatusTracker.status(ServerKind.BACKEND))
    }

    @Test
    fun `a 4xx is an answer, reported at once and not asked again`() = runTest {
        val store = store({ currentTime }, 404)

        assertFalse(store.refresh())

        assertEquals(listOf(0L), askedAt)
        assertEquals(ServerStatus.FAILED, ServerStatusTracker.status(ServerKind.BACKEND))
    }

    private companion object {
        /** Not a status: a 200 whose body breaks off; see [brokenOff]. */
        const val BROKEN_OFF = -1

        /** Not a status: a 200 whose body is no calendar. */
        const val UNREADABLE = -2

        const val CALENDAR = """{"revision":1,"semesters":[],"holidays":[]}"""
    }
}
