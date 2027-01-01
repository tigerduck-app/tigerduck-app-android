package org.ntust.app.tigerduck.emptyclassroom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Where the finder opens: the period in progress, the next one in a break, and the next teaching
 * day after the last period, at a weekend, on a holiday or outside the term.
 */
class EmptyClassroomScheduleTest {
    private fun time(month: Int, day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, month, day, hour, minute)
    private fun day(month: Int, day: Int) = LocalDate.of(2026, month, day)

    private fun opens(now: LocalDateTime, onDay: LocalDate, period: Int) = assertEquals(
        onDay to period,
        EmptyClassroomSchedule.opening(now, 13),
    )

    @Test
    fun `during a period it opens on that period, and in a break on the next`() {
        opens(time(10, 14, 10, 30), day(10, 14), 2)
        opens(time(10, 14, 10, 5), day(10, 14), 2)
        opens(time(10, 14, 10), day(10, 14), 2)
        opens(time(10, 14, 7), day(10, 14), 0)
        opens(time(10, 14, 21, 30), day(10, 14), 13)
    }

    @Test
    fun `after period D it opens on the next day's first period`() {
        opens(time(10, 14, 22), day(10, 15), 0)
    }

    @Test
    fun `from Friday night it skips the weekend to Monday`() {
        opens(time(10, 16, 23), day(10, 19), 0)
        opens(time(10, 17, 10), day(10, 19), 0)
        opens(time(10, 18, 23), day(10, 19), 0)
    }

    @Test
    fun `a holiday and a break are weekdays like any other, as the site has rooms for them`() {
        opens(time(10, 26, 10, 30), day(10, 26), 2)
        assertEquals(LocalDate.of(2027, 1, 18), EmptyClassroomSchedule.nextWeekday(LocalDate.of(2027, 1, 15), 13))
    }

    @Test
    fun `with no weekday within the days ahead it stays on today`() {
        assertEquals(day(10, 17) to 2, EmptyClassroomSchedule.opening(time(10, 17, 10), 1))
        assertNull(EmptyClassroomSchedule.nextWeekday(day(10, 17), 1))
    }

    @Test
    fun `the periods that have ended, and the one in progress or next`() {
        assertEquals(0, EmptyClassroomSchedule.endedPeriods(time(10, 14, 7)))
        assertEquals(2, EmptyClassroomSchedule.endedPeriods(time(10, 14, 10, 5)))
        assertEquals(14, EmptyClassroomSchedule.endedPeriods(time(10, 14, 22, 30)))
        assertEquals(0, EmptyClassroomSchedule.upcomingPeriod(time(10, 14, 7)))
        assertEquals(2, EmptyClassroomSchedule.upcomingPeriod(time(10, 14, 10, 45)))
        assertNull(EmptyClassroomSchedule.upcomingPeriod(time(10, 14, 22, 30)))
        assertEquals("10:20\u202F–\u200911:10", EmptyClassroomSchedule.timeRangeText(2))
        assertEquals(10, EmptyClassroomSchedule.periodIndex("A"))
        assertNull(EmptyClassroomSchedule.periodIndex("Z"))
    }

}
