package org.ntust.app.tigerduck.clubs

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.ntust.app.tigerduck.clubs.FakeClubServer.Answer
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.activity
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.envelope
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import java.time.LocalDate

/**
 * The club activities the student ignores on this device (ClubIgnoreTests on iOS): kept for the
 * account by activity id and day, under iOS's key, `ignoredClubActivities`, as `{"<id>": "yyyy-MM-dd"}`.
 */
class ClubIgnoresTest {

    private val server = FakeClubServer()
    private val context = JvmContext()
    private val prefs = context.getSharedPreferences("club_activities", 0)
    private var today = LocalDate.of(2026, 11, 5)
    private val series = SignInSeries()

    private fun feed() = ClubActivities(prefs, server.api) { today }

    private val clubs = listOf(SubscribedClub(9001, 0x112233))
    private val week = (0L..6L).mapTo(HashSet()) { LocalDate.of(2026, 11, 5).plusDays(it).toString() }

    private fun fetched(feed: ClubActivities) = runBlocking {
        server.enqueue(
            "activities",
            Answer(body = envelope(listOf(activity(1, 9001, "2026-11-05", "19:00", "21:00"), activity(2, 9001, "2026-11-06", "19:00", "21:00")).joinToString(","))),
        )
        feed.refresh(series.current)
        feed
    }

    private fun shown(feed: ClubActivities, days: Set<String> = week) =
        ClubActivities.occurrences(feed.activities.value, days, clubs, emptyMap(), feed.ignoredNow())

    private fun ignoredIds(feed: ClubActivities, days: Set<String> = week) = shown(feed, days).filter { it.isIgnored }.map { it.id }

    private fun stored(): Map<String, String>? = prefs.getString("ignoredClubActivities", null)?.let { json ->
        JsonParser.parseString(json).asJsonObject.entrySet().associate { (id, day) -> id to day.asString }
    }

    @Test
    fun `an ignored activity is marked for this account, a store opened later still marks it, and undoing clears it`() {
        val feed = fetched(feed())
        val first = shown(feed).first { it.id == 1 }

        feed.setIgnored(true, first, series.current)

        assertEquals(listOf(1), ignoredIds(feed))
        assertEquals(mapOf("1" to "2026-11-05"), stored())
        assertEquals(listOf(1), ignoredIds(feed()))

        feed.setIgnored(false, first, series.current)

        assertEquals(emptyList<Int>(), ignoredIds(feed))
        assertEquals(emptyMap<String, String>(), stored().orEmpty())
    }

    @Test
    fun `an ignored activity whose day has passed is dropped, and then from storage too`() {
        prefs.edit().putString("ignoredClubActivities", """{"1": "2020-01-06", "2": "2026-11-06"}""").apply()

        val reopened = feed()
        assertEquals(mapOf(2 to "2026-11-06"), reopened.ignoredNow())

        reopened.dropPassedIgnores(series.current)
        assertEquals(mapOf("2" to "2026-11-06"), stored())
    }

    @Test
    fun `a store kept open no longer marks an activity once its day has passed, as a reopened one does not`() {
        val feed = fetched(feed())
        feed.setIgnored(true, shown(feed).first { it.id == 1 }, series.current)
        val thursday = setOf("2026-11-05")
        assertEquals(listOf(1), ignoredIds(feed, thursday))

        today = today.plusDays(1)

        assertEquals(emptyList<Int>(), ignoredIds(feed, thursday))
        assertEquals(emptyList<Int>(), ignoredIds(feed(), thursday))
    }

    @Test
    fun `an ignore holds for its activity on its own day only`() {
        prefs.edit().putString("ignoredClubActivities", """{"1": "2026-12-15"}""").apply()
        val feed = fetched(feed())
        assertEquals(emptyList<Int>(), ignoredIds(feed))

        feed.setIgnored(true, shown(feed).first { it.id == 1 }, series.current)

        assertEquals(listOf(1), ignoredIds(feed))
        assertEquals(mapOf("1" to "2026-11-05"), stored())
    }

    @Test
    fun `a sign-out forgets the ignored activities, and an ignore for an ended sign-in is not kept`() {
        val feed = fetched(feed())
        val first = shown(feed).first { it.id == 1 }
        feed.setIgnored(true, first, series.current)

        feed.forgetAccount()

        assertNull(stored())
        assertEquals(emptyMap<Int, String>(), feed.ignoredNow())
        assertEquals(emptyMap<Int, String>(), feed().ignoredNow())
        val ended = series.current.also { series.end() }
        feed.setIgnored(true, first, ended)
        assertNull(stored())
        assertFalse(feed.ignored.value.containsKey(1))
    }

    @Test
    fun `stored ignores the app cannot read are dropped, not a crash`() {
        prefs.edit().putString("ignoredClubActivities", """{"x": "2026-11-06", "3": 4, "5": "2026-11-07"}""").apply()
        assertEquals(mapOf(5 to "2026-11-07"), feed().ignoredNow())

        prefs.edit().putString("ignoredClubActivities", "not json").apply()
        assertEquals(emptyMap<Int, String>(), feed().ignoredNow())
    }
}
