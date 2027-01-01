package org.ntust.app.tigerduck.shared.time

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/** The formats every date is written in, as iOS `DateTextTests` and `TimeStringTests`. */
class DateTextTest {
    private val now = Instant.parse("2026-12-31T04:00:00Z")

    @Test
    fun `a list has the time today, the day this year and the full date in another, by Taipei's day`() {
        assertEquals("09:41", DateText.listDate(Instant.parse("2026-12-31T01:41:00Z"), now))
        assertEquals("00:05", DateText.listDate(Instant.parse("2026-12-30T16:05:00Z"), now))
        assertEquals("12/30", DateText.listDate(Instant.parse("2026-12-30T15:59:00Z"), now))
        assertEquals("2025/12/30", DateText.listDate(Instant.parse("2025-12-30T04:00:00Z"), now))
        assertEquals("next year in Taipei already", "2027/01/01", DateText.listDate(Instant.parse("2026-12-31T16:00:00Z"), now))
    }

    @Test
    fun `a moment is its day and time, seconds dropped, with the year in another one`() {
        val due = Instant.parse("2026-12-30T15:59:59Z")
        assertEquals("12/30 23:59", DateText.dateTime(due, now))
        assertEquals("2026/12/30 23:59", DateText.dateTime(due, now = Instant.parse("2026-12-31T16:00:00Z")))
        assertEquals("2026/12/30 23:59", DateText.fullDateTime(due))
    }

    @Test
    fun `a day, its full date and its month`() {
        val day = LocalDate.parse("2026-01-02")
        assertEquals("1/2", DateText.day(day))
        assertEquals("2026/01/02", DateText.fullDate(day))
        assertEquals("2026/01", DateText.month(YearMonth.from(day)))
    }

    @Test
    fun `the weekday is one character only where no two days share it, and the digits are Western`() {
        val day = LocalDate.parse("2026-12-30")
        assertEquals("12/30 (三)", DateText.dayWeekday(day, Locale.forLanguageTag("zh-Hant-TW")))
        assertEquals("12/30 (Wed)", DateText.dayWeekday(day, Locale.ENGLISH))
        assertEquals("12/30", DateText.dayWeekday(day, Locale.forLanguageTag("ar-EG")).substringBefore(" ("))
    }

    @Test
    fun `a range has thin spaces round its dash, the first one no-break`() {
        assertEquals("09:10 – 12:10", TimeRange.text("09:10", "12:10"))
        assertEquals("09:10", TimeRange.partial("09:10", null))
        assertEquals("–12:10", TimeRange.partial(null, "12:10"))
        assertNull(TimeRange.partial(null, null))
    }
}
