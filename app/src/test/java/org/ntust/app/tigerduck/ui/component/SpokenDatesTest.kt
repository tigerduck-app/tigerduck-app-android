package org.ntust.app.tigerduck.ui.component

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/** What TalkBack says for the dates `DateText` draws: no slashes, and the year where the drawn one has it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SpokenDatesTest {
    private val now = Instant.parse("2026-12-31T04:00:00Z")
    private val day = LocalDate.parse("2026-12-30")

    @Test
    fun `a day, its weekday and its month are words in the locale's order`() {
        assertEquals("December 30, 2026", SpokenDates.date(day, Locale.US))
        assertEquals("Wednesday, December 30", SpokenDates.day(day, Locale.US))
        assertEquals("December 2026", SpokenDates.month(YearMonth.from(day), Locale.US))
        assertEquals("2026年12月30日", SpokenDates.date(day, Locale.TAIWAN))
    }

    @Test
    fun `a list says the time today, and a moment says its year only in another one`() {
        assertEquals("09:41", SpokenDates.listDate(Instant.parse("2026-12-31T01:41:00Z"), now, Locale.US))
        assertEquals("December 30", SpokenDates.listDate(Instant.parse("2026-12-30T01:41:00Z"), now, Locale.US))
        assertEquals("December 30, 2025 09:41", SpokenDates.dateTime(Instant.parse("2025-12-30T01:41:00Z"), now, Locale.US))
        assertEquals("December 30, 2026 09:41", SpokenDates.fullDateTime(Instant.parse("2026-12-30T01:41:00Z"), Locale.US))
    }
}
