package org.ntust.app.tigerduck.ui.screen.coursemoodle

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.OffsetDateTime

/** The dates of Moodle's pages, with no leading zero in this year's (tigerduck-app#1289). */
class MoodleDatesTest {
    private fun at(time: String) = OffsetDateTime.parse(time).toEpochSecond()

    private val now = at("2026-12-25T10:00:00+08:00") * 1000

    @Test
    fun `this year's month and day have no leading zero`() {
        val march = at("2026-03-05T09:07:00+08:00")
        assertEquals("3/5", MoodleDates.listDate(march, now))
        assertEquals("3/5", MoodleDates.date(march, now))
        assertEquals("3/5 09:07", MoodleDates.postDate(march, now))
        assertEquals("3/5 09:07", MoodleDates.minute(march))
    }

    @Test
    fun `an earlier year's date is whole, and today's in a list is its time`() {
        val before = at("2025-03-05T09:07:00+08:00")
        assertEquals("2025/03/05", MoodleDates.listDate(before, now))
        assertEquals("2025/03/05", MoodleDates.date(before, now))
        assertEquals("2025/03/05 09:07", MoodleDates.postDate(before, now))
        assertEquals("08:05", MoodleDates.listDate(at("2026-12-25T08:05:00+08:00"), now))
    }
}
