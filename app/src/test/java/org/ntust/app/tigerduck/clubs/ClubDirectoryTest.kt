package org.ntust.app.tigerduck.clubs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.clubs.FakeClubServer.Answer
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.club
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.envelope
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.ntust.app.tigerduck.util.JvmContext
import java.time.Instant

/** The club list the subscribe screen shows (ClubCacheTests and ClubScreensTests on iOS). */
class ClubDirectoryTest {

    private val server = FakeClubServer()
    private val context = JvmContext()
    private var now = Instant.parse("2026-11-05T04:00:00Z")

    private var chinese = true
    private val languageChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private fun directory() =
        ClubDirectory(context.getSharedPreferences("club_directory", 0), server.api, { chinese }, languageChanged, CoroutineScope(Dispatchers.Unconfined)) { now }

    private fun card(id: Int, name: String, en: String? = null, attribute: String? = null) = ClubCard(id, name, en, attribute, null)

    @Test
    fun `clubs list by attribute in the school's order, then by name, then by id`() {
        val clubs = listOf(
            card(1, "乙測試社", attribute = "體育性"),
            card(2, "甲測試社", attribute = "體育性"),
            card(3, "測試學會", attribute = "學藝性"),
            card(4, "測試自治會", attribute = "自治性"),
            card(5, "測試無類社", attribute = "其他"),
            card(6, "測試無類社", attribute = null),
            card(7, "測試服務社", attribute = "服務性"),
            card(8, "測試聯誼社", attribute = "聯誼性"),
            card(9, "測試藝術社", attribute = "藝術性"),
        )

        val listed = ClubDirectory.listed(clubs.shuffled(java.util.Random(7)), chinese = true).map { it.id }

        assertEquals(3, listed[0])
        assertEquals(9, listed[1])
        assertEquals(setOf(1, 2), listed.subList(2, 4).toSet())
        assertEquals(listOf(8, 7, 4, 5, 6), listed.subList(4, 9))
    }

    @Test
    fun `in English the clubs sort by their English names, case aside`() {
        val clubs = listOf(card(1, "測試甲", "beta Club", "學藝性"), card(2, "測試乙", "Alpha Club", "學藝性"), card(3, "測試丙", null, "學藝性"))
        assertEquals(listOf(2, 1, 3), ClubDirectory.listed(clubs, chinese = false).map { it.id })
    }

    @Test
    fun `search matches every word in the Chinese or the English name, case and width aside`() {
        val clubs = listOf(card(1, "測試棋藝社", "Test Chess Club"), card(2, "測試吉他社", "Test Guitar Club"), card(3, "登山社", null))

        assertEquals(listOf(1), ClubDirectory.matching("棋藝", clubs).map { it.id })
        assertEquals(listOf(1), ClubDirectory.matching("chess  test", clubs).map { it.id })
        assertEquals(listOf(2), ClubDirectory.matching("ＧＵＩＴＡＲ", clubs).map { it.id })
        assertEquals(listOf(1, 2), ClubDirectory.matching("測試 club", clubs).map { it.id })
        assertEquals(emptyList<Int>(), ClubDirectory.matching("chess guitar", clubs).map { it.id })
        assertEquals(clubs, ClubDirectory.matching("  ", clubs))
    }

    @Test
    fun `a search also takes a club's keywords, then the keywords its words abbreviate`() {
        val clubs = listOf(card(1, "開源技術開發研究社", null), card(2, "資工系學會", null), card(3, "吉他社", "Guitar Club"))
        val keywords = mapOf(1 to listOf("Google Developer Groups on Campus"), 2 to listOf("資訊工程", "CSIE"))
        fun found(query: String) = ClubDirectory.matching(query, clubs, keywords).map { it.id }

        for (query in listOf("google", "goe", "gdg", "GDGoC", "googleoc", "ｇｄｇ", "開源 gdg", "開源　ｇｄｇ")) assertEquals(query, listOf(1), found(query))
        assertEquals(listOf(2), found("資訊工程"))
        for (query in listOf("csie", "ＣＳＩＥ")) assertEquals(query, listOf(2), found(query))
        // The one that holds it first, whatever the list's order.
        assertEquals(listOf(2, 1), found("cs"))
        // Only a keyword is abbreviated, and only in its order.
        for (query in listOf("gdx", "cog", "gub")) assertEquals(query, emptyList<Int>(), found(query))
    }

    @Test
    fun `the keyword table the app ships can be read, with each club once and no empty keyword`() {
        val json = java.io.File("../name-abbr/club-search-keywords.json").readText()
        val rows = org.json.JSONArray(json)
        val table = ClubSearchKeywords.read(json)

        assertEquals(rows.length(), table.size)
        assertTrue(table.values.flatten().none { it.isBlank() })
        assertEquals(listOf(139), ClubDirectory.matching("gdgoc", listOf(card(139, "開源技術開發研究社", null)), table).map { it.id })
    }

    @Test
    fun `a directory stored by a clock since set back is fetched again`() {
        assertEquals(false, ClubDirectory.isFresh(now.toEpochMilli() + 60_000, 600, now))
        assertEquals(true, ClubDirectory.isFresh(now.toEpochMilli(), 600, now))
    }

    @Test
    fun `the stored directory is fetched again only once it is older than its max-age`() = runBlocking {
        server.enqueue("clubs", Answer(body = envelope(club(9001, "測試棋藝社")), headers = mapOf("Cache-Control" to "max-age=600")))
        val first = directory()
        first.refresh()
        assertEquals(listOf(9001), first.state.value.clubs.map { it.id })

        now = now.plusSeconds(599)
        val reopened = directory()
        assertEquals(listOf(9001), reopened.state.value.clubs.map { it.id })
        reopened.refresh()
        assertEquals(1, server.requests("clubs").size)

        now = now.plusSeconds(1)
        server.enqueue("clubs", Answer(body = envelope(club(9002, "測試吉他社")), headers = mapOf("Cache-Control" to "max-age=600")))
        reopened.refresh()
        assertEquals(2, server.requests("clubs").size)
        assertEquals(listOf(9002), reopened.state.value.clubs.map { it.id })
    }

    @Test
    fun `a failed fetch keeps the stored clubs and says why, and a 503 at night says it is the maintenance`() = runBlocking {
        server.enqueue("clubs", Answer(body = envelope(club(9001, "測試棋藝社")), headers = mapOf("Cache-Control" to "max-age=0")))
        val clubs = directory()
        clubs.refresh()

        now = Instant.parse("2026-11-05T18:30:00Z") // 02:30 in Taipei
        server.enqueue("clubs", Answer(code = 503, body = "<html></html>"))
        clubs.refresh()
        assertEquals(listOf(9001), clubs.state.value.clubs.map { it.id })
        assertTrue(clubs.state.value.underMaintenance)
        assertTrue(clubs.state.value.failure is ClubsUnavailableException)

        now = Instant.parse("2026-11-05T04:00:00Z") // 12:00 in Taipei
        server.enqueue("clubs", Answer(code = 503, body = "<html></html>"))
        clubs.refresh()
        assertFalse(clubs.state.value.underMaintenance)

        server.enqueue("clubs", Answer(body = envelope(club(9001, "測試棋藝社"))))
        clubs.refresh()
        assertNull(clubs.state.value.failure)
    }

    @Test
    fun `a stored lifetime past a day, or below zero, reads as stale, and the directory is fetched again`() = runBlocking {
        for (stored in listOf(Long.MAX_VALUE, -1L)) {
            context.getSharedPreferences("club_directory", 0).edit()
                .putString("payload", envelope(club(9001, "測試棋藝社")))
                .putLong("stored_at", now.toEpochMilli())
                .putLong("max_age", stored)
                .apply()
            server.enqueue("clubs", Answer(body = envelope(club(9002, "測試吉他社")), headers = mapOf("Cache-Control" to "max-age=600")))
            val clubs = directory()

            val failure = runCatching { clubs.refresh() }.exceptionOrNull()

            assertNull("max_age $stored", failure)
            assertEquals("max_age $stored", listOf(9002), clubs.state.value.clubs.map { it.id })
        }
        assertEquals(2, server.requests("clubs").size)
    }

    @Test
    fun `a directory that cannot be read keeps the stored one`() = runBlocking {
        server.enqueue("clubs", Answer(body = envelope(club(9001, "測試棋藝社")), headers = mapOf("Cache-Control" to "max-age=0")))
        val clubs = directory()
        clubs.refresh()
        server.enqueue("clubs", Answer(body = "<html>not json</html>"))
        clubs.refresh()
        assertEquals(listOf(9001), directory().state.value.clubs.map { it.id })
    }

    @Test
    fun `a language change sorts the stored clubs again with no fetch, and the failure and the maintenance stay`() = runBlocking {
        // Same Chinese name, so Chinese order falls to the id; English names reverse it.
        val stored = envelope(club(9001, "測試社", "Zeta Club") + "," + club(9002, "測試社", "Alpha Club"))
        context.getSharedPreferences("club_directory", 0).edit()
            .putString("payload", stored).putLong("stored_at", now.toEpochMilli()).putLong("max_age", 0L).apply()
        val clubs = directory()
        now = Instant.parse("2026-11-05T18:30:00Z") // 02:30 in Taipei
        server.enqueue("clubs", Answer(code = 503, body = "<html></html>"))
        clubs.refresh()
        assertEquals(listOf(9001, 9002), clubs.state.value.clubs.map { it.id })
        val failure = clubs.state.value.failure

        chinese = false
        languageChanged.tryEmit(Unit)

        assertEquals(listOf(9002, 9001), clubs.state.value.clubs.map { it.id })
        assertTrue(clubs.state.value.underMaintenance)
        assertSame(failure, clubs.state.value.failure)
        assertEquals(1, server.requests("clubs").size)
    }

    @Test
    fun `the demo's directory shows in memory alone, asks for nothing, and the stored one shows again after`() = runBlocking {
        server.enqueue("clubs", Answer(body = envelope(club(9001, "測試棋藝社")), headers = mapOf("Cache-Control" to "max-age=0")))
        val clubs = directory()
        clubs.refresh()

        clubs.show(listOf(card(990001, "測試示範社", "Demo Club", "學藝性")))
        assertEquals(listOf(990001), clubs.state.value.clubs.map { it.id })
        clubs.refresh()
        assertEquals("fresh, so nothing is asked", 1, server.requests("clubs").size)
        assertEquals("the stored answer stays on the device", listOf(9001), directory().state.value.clubs.map { it.id })

        clubs.showStored()
        assertEquals(listOf(9001), clubs.state.value.clubs.map { it.id })
        server.enqueue("clubs", Answer(body = envelope(club(9002, "測試吉他社")), headers = mapOf("Cache-Control" to "max-age=0")))
        clubs.refresh()
        assertEquals("stale again, as stored", listOf(9002), clubs.state.value.clubs.map { it.id })
    }

    @Test
    fun `a fetch out as the demo's directory shows keeps nothing`() = runBlocking {
        val reached = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val stalling = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            reached.countDown()
            release.await(5, java.util.concurrent.TimeUnit.SECONDS)
            server.client.newCall(chain.request()).execute()
        }.build()
        val api = ClubApiClient(stalling, ClubApiClient.BASE_URL.toHttpUrl())
        server.enqueue("clubs", Answer(body = envelope(club(9001, "測試棋藝社")), headers = mapOf("Cache-Control" to "max-age=600")))
        val prefs = context.getSharedPreferences("club_directory", 0)
        val clubs = ClubDirectory(prefs, api, { chinese }, languageChanged, CoroutineScope(Dispatchers.Unconfined)) { now }
        val out = kotlinx.coroutines.CoroutineScope(Dispatchers.IO).async { clubs.refresh() }
        assertTrue(reached.await(5, java.util.concurrent.TimeUnit.SECONDS))

        clubs.show(listOf(card(990001, "測試示範社")))
        release.countDown()
        out.await()
        assertEquals(listOf(990001), clubs.state.value.clubs.map { it.id })
        assertNull(clubs.state.value.failure)
        assertEquals("nothing written to the device", emptyList<Int>(), directory().state.value.clubs.map { it.id })
    }
}
