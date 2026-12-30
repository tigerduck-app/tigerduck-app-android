package org.ntust.app.tigerduck.academic

import android.content.Context
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.data.model.EventSource
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.network.CalendarService
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.util.JvmContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

/**
 * The school's calendar from the backend, as the iPhone reads it (tigerduck-app#1322), and from
 * the school's own file while the backend asks for a session the app has not.
 */
class SchoolEventsTest {

    private class Answer(val code: Int, val body: String, val etag: String? = null)

    private val asked = mutableListOf<Request>()
    private var backend: (Request) -> Answer = { Answer(500, "") }
    private val prefs = AppPreferences(JvmContext()).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v4" }

    /** Every host: the backend's by [backend], and the calendar page with no file on it. */
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        asked += request
        val answer = if (request.url.host == "127.0.0.1") backend(request) else Answer(200, "<html></html>")
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(answer.code).message("")
            .apply { answer.etag?.let { header("ETag", it) } }
            .body(answer.body.toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    private val tokens = V3TokenStore(JvmContext().getSharedPreferences("v3-tokens-school-events", Context.MODE_PRIVATE))
    private val manager = AuthTokenManager(tokens, client, prefs, "device-1")
    private val signIn get() = manager.session.signIns.current

    @Before
    fun setUp() {
        // Never the real backend, even past this one.
        assertTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        tokens.save("access", "refresh", Long.MAX_VALUE)
    }

    private fun events(usesSession: Boolean = true) = SchoolEventsClient(client, prefs, manager, usesSession)

    private fun toBackend() = asked.filter { it.url.encodedPath.endsWith("/calendar/school-events") }

    private fun day(date: String) = Date.from(LocalDate.parse(date).atStartOfDay(ZoneId.of("UTC+8")).toInstant())

    @Test
    fun `the events come as one row per day, in Taipei days, on the session`() = runTest {
        backend = { Answer(200, TWO) }

        val rows = events().events(signIn)!!

        assertTrue(rows.all { it.sourceRaw == EventSource.SCHOOL.raw && it.isAllDay })
        assertEquals(listOf("開學", "期中考試", "期中考試", "期中考試"), rows.map { it.title })
        assertEquals(listOf("opening", "midterm-2026-11-02", "midterm-2026-11-03", "midterm-2026-11-04"), rows.map { it.eventId })
        assertEquals(listOf("2026-09-07", "2026-11-02", "2026-11-03", "2026-11-04").map(::day), rows.map { it.date })
        assertEquals("/v4/calendar/school-events", asked.single().url.encodedPath)
        assertEquals("Bearer access", asked.single().header("Authorization"))
    }

    @Test
    fun `an answer that still holds gives the same events again`() = runTest {
        backend = { if (it.header("If-None-Match") == "W/1") Answer(304, "") else Answer(200, TWO, etag = "W/1") }
        val events = events()

        assertEquals(events.events(signIn), events.events(signIn))
        assertEquals(listOf(null, "W/1"), asked.map { it.header("If-None-Match") })
    }

    @Test
    fun `without a session it is asked for without one, and a refusal leaves it to the school's own file`() = runTest {
        backend = { Answer(200, TWO) }
        assertEquals(4, events(usesSession = false).events(signIn)!!.size)
        assertNull(asked.single().header("Authorization"))

        backend = { Answer(401, """{"error": "not_signed_in"}""") }
        assertNull(events(usesSession = false).events(signIn))
        asked.clear()
        assertTrue(CalendarService(client, "https://school.example/calendar", events(usesSession = false)).schoolEvents(signIn).isEmpty())
        assertEquals("the school's page is read then", "school.example", asked.last().url.host)
    }

    @Test
    fun `any other failure, and an empty calendar, give nothing to replace the kept events with`() = runTest {
        for (answer in listOf(
            Answer(404, """{"error": "school_events_not_found"}"""), Answer(200, "<html>Service Unavailable</html>"),
            Answer(503, ""), Answer(200, """{"academic_year": 115, "events": []}"""),
        )) {
            asked.clear()
            backend = { answer }
            assertTrue(CalendarService(client, "https://school.example/calendar", events()).schoolEvents(signIn).isEmpty())
            assertEquals("the school's page is not read", toBackend(), asked)
        }
    }

    private companion object {
        const val TWO = """{"academic_year": 115, "events": [
            {"id": "opening", "title": "開學", "start": "2026-09-07", "end": "2026-09-07"},
            {"id": "midterm", "title": "期中考試", "start": "2026-11-02", "end": "2026-11-04"},
            {"id": "broken", "title": "壞掉", "start": "someday", "end": "2026-11-04"}
        ]}"""
    }
}
