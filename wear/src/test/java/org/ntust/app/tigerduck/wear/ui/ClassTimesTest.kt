package org.ntust.app.tigerduck.wear.ui

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.NextClassResolver
import org.ntust.app.tigerduck.shared.NextClassResult
import org.ntust.app.tigerduck.wear.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/** How Now & Next and the complication give a class's times, as the iPhone's watch does. */
@RunWith(RobolectricTestRunner::class)
class ClassTimesTest {

    private val context: Application get() = RuntimeEnvironment.getApplication()

    @Test
    fun `a class's times read as its full range`() {
        assertEquals("08:10\u202F–\u200909:00", rangeText(8 * 60 + 10, 9 * 60))
        assertEquals("10:20\u202F–\u200912:10", rangeText(10 * 60 + 20, 12 * 60 + 10))
    }

    @Test
    @Config(qualifiers = "en")
    fun `a screen reader hears the range in words in English`() {
        assertEquals("10:20 to 12:10", spokenRange(context, 10 * 60 + 20, 12 * 60 + 10))
    }

    @Test
    @Config(qualifiers = "zh-rTW")
    fun `a screen reader hears the range in words in Traditional Chinese`() {
        assertEquals("10:20 至 12:10", spokenRange(context, 10 * 60 + 20, 12 * 60 + 10))
    }

    @Test
    fun `a class next today is headed Next, never Today, then Tomorrow, then its weekday`() {
        assertEquals(R.string.watch_next, nextHeadlineRes(daysAhead = 0, weekday = 1))
        assertEquals(R.string.widget_tomorrow, nextHeadlineRes(daysAhead = 1, weekday = 2))
        assertEquals(R.string.weekday_thu_caption, nextHeadlineRes(daysAhead = 3, weekday = 4))
        assertEquals(R.string.weekday_mon_caption, nextHeadlineRes(daysAhead = 7, weekday = 1))
    }

    @Test
    fun `the page's title says what its first card is`() {
        val course = Course.fromSchedule("DB", "Databases", schedule = mapOf(1 to listOf("3", "4")))
        fun title(day: Int, hour: Int) = pageTitleRes(NextClassResolver.resolve(listOf(course), LocalDate.of(2026, 11, day), hour * 60))
        assertEquals(R.string.watch_now, title(day = 2, hour = 11))
        assertEquals(R.string.watch_next, title(day = 2, hour = 9))
        assertEquals(R.string.widget_tomorrow, title(day = 1, hour = 9))
        assertEquals(R.string.watch_now_next_title, pageTitleRes(NextClassResult.Empty))
    }
}
