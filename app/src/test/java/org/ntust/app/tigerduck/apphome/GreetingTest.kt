package org.ntust.app.tigerduck.apphome

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The portal's greetings on Home, as the iPhone's `Greeting` (`AppHomeTests`): which rules match a
 * moment, the day a window began, and the draw among them, checked against every answer of the
 * portal's own preview (`GreetingVectors.json`, copied from the iPhone's tests unchanged).
 */
class GreetingTest {

    private val vectors = JSONObject(
        requireNotNull(javaClass.getResource("/apphome/GreetingVectors.json")) { "missing GreetingVectors.json" }.readText(),
    )

    private val rules: List<GreetingRule> = GreetingRule.list(vectors.getJSONArray("rules"))

    private fun moment(date: String, time: String): Greeting.Moment {
        val (hour, minute) = time.split(":").map(String::toInt)
        return Greeting.Moment(date, hour * 60 + minute)
    }

    private fun rule(
        start: String = "00:00",
        end: String = "00:00",
        weight: Long = 1,
        zh: String = "你好",
        id: Long = 1,
    ) = GreetingRule(id, start, end, emptyList(), null, null, weight, zh, "Hello")

    private fun home(vararg rules: GreetingRule) = AppHome(emptyList(), rules.toList(), "{}", 0L)

    @Test
    fun `each rule's window day and the drawn rule match the portal's answers`() {
        val cases = vectors.getJSONArray("cases")
        assertEquals("every rule of the file reads", vectors.getJSONArray("rules").length(), rules.size)
        assertTrue(cases.length() > 100)
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val at = moment(case.getString("date"), case.getString("time"))
            val days = case.getJSONArray("days").let { days -> (0 until days.length()).map { days.opt(it) as? String } }
            val drawn = case.opt("rule").let { if (it == JSONObject.NULL) null else (it as Number).toLong() }
            val device = case.getString("device")
            val name = "${case.getString("date")} ${case.getString("time")} $device"

            assertEquals(name, days, rules.map { Greeting.windowDay(it, at) })
            assertEquals(name, drawn, Greeting.draw(rules, at, device)?.id)
        }
    }

    @Test
    fun `a moment is read on Taipei's clock, whose day begins at 16 00 UTC`() {
        assertEquals(Greeting.Moment("2026-12-01", 23 * 60 + 59), Greeting.Moment.at(Instant.ofEpochSecond(1_796_140_740)))
        assertEquals(Greeting.Moment("2026-12-02", 0), Greeting.Moment.at(Instant.ofEpochSecond(1_796_140_800)))
    }

    @Test
    fun `Chinese and Cantonese show the Chinese text, English the English text, other languages neither`() {
        listOf("zh-Hant", "zh-Hans", "zh-TW", "yue-Hant", "zh-Hant-TW", "yue-HK").forEach {
            assertEquals(it, Greeting.Language.ZH, Greeting.language(it))
        }
        listOf("en", "en-GB", "en-US").forEach { assertEquals(it, Greeting.Language.EN, Greeting.language(it)) }
        listOf("ja", "ko", "fr", "").forEach { assertNull(it, Greeting.language(it)) }
    }

    @Test
    fun `a matching rule shows its text in the app's language, and no answer or another language keeps the built-in greeting`() {
        val at = moment("2026-12-02", "12:00")
        val home = home(rule())

        assertEquals("你好", Greeting.text(at, home, "d", Greeting.Language.ZH))
        assertEquals("Hello", Greeting.text(at, home, "d", Greeting.Language.EN))
        assertNull(Greeting.text(at, home, "d", null))
        assertNull(Greeting.text(at, null, "d", Greeting.Language.ZH))
    }

    @Test
    fun `a rule with an unreadable time never matches, and an empty text keeps the built-in greeting`() {
        val at = moment("2026-12-02", "12:00")
        assertNull(Greeting.windowDay(rule(start = "noon", end = "13:00"), at))
        assertNull(Greeting.windowDay(rule(start = "", end = ""), at))
        assertNull(Greeting.windowDay(rule(start = "25:00", end = "25:00"), at))
        assertNull(Greeting.windowDay(rule(start = "１２:00", end = "13:00"), at))

        val home = home(rule(zh = ""))
        assertNull(Greeting.text(at, home, "d", Greeting.Language.ZH))
        assertEquals("Hello", Greeting.text(at, home, "d", Greeting.Language.EN))
    }

    @Test
    fun `a time reads as the iPhone reads it`() {
        val at = moment("2026-12-02", "12:00")
        // Empty parts are dropped and a sign is read, as Swift's split and Int do.
        assertEquals("2026-12-02", Greeting.windowDay(rule(start = "11::30", end = "12:30:"), at))
        assertEquals("2026-12-02", Greeting.windowDay(rule(start = "+11:30", end = "13:-10"), at))
        assertNull(Greeting.windowDay(rule(start = "99999999999999999:00", end = "13:00"), at))
    }

    @Test
    fun `a rule whose weight the portal would refuse is never drawn`() {
        for (weight in listOf(-5L, 0L, 101L, Long.MAX_VALUE)) {
            assertNull("$weight", Greeting.draw(listOf(rule(weight = weight)), moment("2026-12-02", "12:00"), "d"))
        }
        // Beside one the portal takes, only that one is drawn.
        val rules = listOf(rule(weight = Long.MAX_VALUE, id = 1), rule(weight = 1, id = 2))
        assertEquals(2L, Greeting.draw(rules, moment("2026-12-02", "12:00"), "d")?.id)
    }

    @Test
    fun `the hash is 32-bit FNV-1a over the text's characters, as the iPhone's`() {
        assertEquals(0x811C9DC5u, Greeting.fnv1a(""))
        assertEquals(0xE40C292Cu, Greeting.fnv1a("a"))
        assertEquals(0xBF9CF968u, Greeting.fnv1a("foobar"))
    }

    @Test
    fun `an unreadable rule is left out, not the answer, and unknown fields are ignored`() {
        val answer = JSONObject(
            """{"icon_order": ["Naihu"], "greetings": [
              {"id": 1, "start": "06:00", "end": "11:00", "weekdays": [], "date_from": null, "date_to": null,
               "weight": 10, "text_zh": "早", "text_en": "Morning", "tone": "warm"},
              {"id": 2, "start": "06:00", "end": "11:00", "weekdays": [1], "weight": 5, "text_zh": "早", "text_en": "Morning"},
              {"id": "3", "start": "06:00", "end": "11:00", "weekdays": [], "weight": 5, "text_zh": "早", "text_en": "Morning"},
              {"id": 4, "start": 6, "end": "11:00", "weekdays": [], "weight": 5, "text_zh": "早", "text_en": "Morning"},
              {"id": 5, "start": "06:00", "end": "11:00", "weekdays": ["Mon"], "weight": 5, "text_zh": "早", "text_en": "Morning"},
              {"id": 6, "start": "06:00", "end": "11:00", "weekdays": [], "date_from": 20261201, "weight": 5, "text_zh": "早", "text_en": "Morning"},
              {"id": 7, "start": "06:00", "end": "11:00", "weight": 5, "text_zh": "早", "text_en": "Morning"},
              {"id": 8, "start": "06:00", "end": "11:00", "weekdays": [], "weight": 5, "text_en": "Morning"},
              "junk",
              {"id": 9, "start": "06:00", "end": "11:00", "weekdays": [6, 7], "date_from": "2026-12-01", "date_to": "2026-12-31",
               "weight": 7, "text_zh": "週末", "text_en": "Weekend"}
            ]}""",
        ).toString()

        val home = AppHome.decode(answer, fetchedAtMs = 5L)

        assertEquals(listOf("Naihu"), home.iconOrder)
        assertEquals(listOf(1L, 2L, 9L), home.greetings.map { it.id })
        assertEquals(
            GreetingRule(9, "06:00", "11:00", listOf(6L, 7L), "2026-12-01", "2026-12-31", 7, "週末", "Weekend"),
            home.greetings.last(),
        )
        assertEquals(listOf(1L), home.greetings[1].weekdays)
        assertNull(home.greetings[1].dateFrom)
    }

    @Test
    fun `an answer without greetings still reads its icon order`() {
        for (greetings in listOf("", """, "greetings": null""", """, "greetings": {"id": 1}""")) {
            val home = AppHome.decode("""{"icon_order": ["Naihu"]$greetings}""", fetchedAtMs = 5L)

            assertEquals(greetings, listOf("Naihu"), home.iconOrder)
            assertTrue(greetings, home.greetings.isEmpty())
        }
    }

    @Test
    fun `the vectors' rules decode as the portal sends them`() {
        val first = GreetingRule.decode(vectors.getJSONArray("rules").getJSONObject(4))

        assertEquals(GreetingRule(5, "00:00", "00:00", emptyList(), "2026-12-24", "2026-12-25", 1, "zh5", "en5"), first)
        assertNull(GreetingRule.decode(JSONArray("[1]").optJSONObject(0)))
    }
}
