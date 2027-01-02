package org.ntust.app.tigerduck.ui.screen.classtable

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.academic.Holiday
import org.ntust.app.tigerduck.academic.SemesterTerm
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.changes
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.row
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.slots
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import java.time.Instant
import java.time.LocalDate

/**
 * The class table as a week from today once the course-changes feed has answered (tigerduck-app
 * `CourseChangesTests`, `ClassTableViewModel.columnDate` and `TimetableGridView.nowLineOffset`).
 */
class ClassTableThisWeekTest {

    @Test
    fun `the class table runs a week from today`() {
        val wednesday = LocalDate.of(2026, 11, 4)

        assertEquals(
            listOf("2026-11-09", "2026-11-10", "2026-11-04", "2026-11-05", "2026-11-06", "2026-11-07", "2026-11-08"),
            (1..7).map { ClassTableThisWeek.columnDate(it, wednesday).toString() },
        )
    }

    @Test
    fun `today is Taipei's day`() {
        // 2026-11-04 01:30 in Taipei, still Tuesday in UTC.
        val now = Instant.parse("2026-11-03T17:30:00Z")

        assertEquals(LocalDate.of(2026, 11, 4), ClassTableThisWeek.columnDate(3, now))
        assertEquals(LocalDate.of(2026, 11, 10), ClassTableThisWeek.columnDate(2, now))
    }

    @Test
    fun `the time line crosses a period by its share and sits in the gap between two`() {
        val periods = listOf(490..540, 550..600, 800..850)
        fun offset(minute: Int) = ClassTableThisWeek.nowLineOffset(minute, periods, rowPitch = 55f, cellHeight = 52f)

        assertNull(offset(489))
        assertEquals(0f, offset(490)!!, 0.001f)
        assertEquals(26f, offset(515)!!, 0.001f)
        assertEquals(52f, offset(540)!!, 0.001f)
        assertEquals(53.5f, offset(545)!!, 0.001f)
        assertEquals(108.5f, offset(700)!!, 0.001f)
        assertEquals(136f, offset(825)!!, 0.001f)
        assertNull(offset(851))
        assertNull("no rows, no line", ClassTableThisWeek.nowLineOffset(600, emptyList(), rowPitch = 55f, cellHeight = 52f))
    }

    @Test
    fun `a period with no length puts the line at its top`() {
        assertEquals(0f, ClassTableThisWeek.nowLineOffset(600, listOf(600..600), rowPitch = 55f, cellHeight = 52f)!!, 0.001f)
    }

    @Test
    fun `the week from today shows only for the current term once the feed has answered`() {
        assertTrue(ClassTableThisWeek.showsThisWeek(feedTerm = "1151", tableSemester = "1151", currentSemester = "1151"))
        assertFalse("before the first answer", ClassTableThisWeek.showsThisWeek(feedTerm = "", tableSemester = "1151", currentSemester = "1151"))
        assertFalse("another term", ClassTableThisWeek.showsThisWeek(feedTerm = "1151", tableSemester = "1142", currentSemester = "1151"))
        assertTrue(
            "the feed's term is not compared with the table's",
            ClassTableThisWeek.showsThisWeek(feedTerm = "1142", tableSemester = "1151", currentSemester = "1151"),
        )
    }

    private val calendar = AcademicCalendar(1L, listOf(SemesterTerm("1151", LocalDate.of(2026, 9, 16), LocalDate.of(2027, 1, 15))), emptyList())

    private fun answered(term: String) = CourseChanges.decode("""{"term":"$term","changes":[]}""")

    @Test
    fun `the week from today carries the term's week, with today's mark`() {
        val friday = LocalDate.of(2026, 11, 6)
        val week = ClassTableThisWeek.weekOf(friday, answered("1151"), tableSemester = "1151", currentSemester = "1151", calendar, emptySet(), ownTable = true)

        assertEquals(friday, week?.today)
        assertEquals(8, week?.termWeek)
        assertNull("before the first answer", ClassTableThisWeek.weekOf(friday, CourseChanges.EMPTY, "1151", "1151", calendar, emptySet(), ownTable = true))
        assertNull("another term", ClassTableThisWeek.weekOf(friday, answered("1151"), "1142", "1151", calendar, emptySet(), ownTable = true))
    }

    @Test
    fun `a day outside the term, or a term the calendar lacks, shows today's mark with no week`() {
        val summer = ClassTableThisWeek.weekOf(LocalDate.of(2027, 1, 20), answered("1151"), "1151", "1151", calendar, emptySet(), ownTable = true)
        assertEquals(LocalDate.of(2027, 1, 20), summer?.today)
        assertNull(summer?.termWeek)
        val unknown = ClassTableThisWeek.weekOf(LocalDate.of(2026, 11, 6), answered("1151"), "1151", "1151", AcademicCalendar.EMPTY, emptySet(), ownTable = true)
        assertNull(unknown?.termWeek)
    }

    // tigerduck-app#1231: a school holiday fades its day whole on this week's class table.

    private fun day(text: String): LocalDate = LocalDate.parse(text)

    @Test
    fun `a holiday drops the cancellation and keeps the note`() {
        val changes = changes(
            row(1, "cancelled", periods = listOf("3")),
            row(2, "note", periods = listOf("3"), values = mapOf("note_zh" to "帶筆電", "note_en" to "Bring a laptop")),
        )
        val meeting = slots(changes).first { it.periods == listOf("3") }
        assertTrue(meeting.isCancelled)
        val shown = meeting.withoutCancellation()!!
        assertFalse(shown.isCancelled)
        assertEquals(listOf("Bring a laptop"), shown.notes.map { it.noteEn })

        val cancelledOnly = changes(row(1, "cancelled", periods = listOf("3")))
        assertNull(slots(cancelledOnly).first { it.periods == listOf("3") }.withoutCancellation())
    }

    /** 115-1, with 校慶 on Thursday 2026-12-17. */
    private val founding = AcademicCalendar(
        revision = 1L,
        terms = listOf(SemesterTerm("1151", day("2026-09-07"), day("2027-01-15"))),
        holidays = listOf(Holiday(9, "校慶", "Founding Day", day("2026-12-17"), day("2026-12-17"))),
    )

    @Test
    fun `a holiday this week fades its weekday unless the user keeps its classes on their own table`() {
        val tuesday = day("2026-12-15")
        val weekdays = (1..5).toList()
        val own = ClassTableCalendarFile.term("1151", ownTable = true, founding, optedIn = emptySet())
        val kept = ClassTableCalendarFile.term("1151", ownTable = true, founding, optedIn = setOf(9))
        val theirs = ClassTableCalendarFile.term("1151", ownTable = false, founding, optedIn = setOf(9))

        assertEquals(setOf(4), ClassTableThisWeek.holidayWeekdays(weekdays, tuesday, own))
        assertEquals(emptySet<Int>(), ClassTableThisWeek.holidayWeekdays(weekdays, tuesday, kept))
        assertEquals(setOf(4), ClassTableThisWeek.holidayWeekdays(weekdays, tuesday, theirs))
        assertEquals(emptySet<Int>(), ClassTableThisWeek.holidayWeekdays(weekdays, day("2026-12-18"), own))
        assertEquals(emptySet<Int>(), ClassTableThisWeek.holidayWeekdays(weekdays, tuesday, null))

        val long = AcademicCalendar(
            revision = 2L,
            terms = founding.terms,
            holidays = listOf(Holiday(10, "連假", "Long weekend", day("2026-12-18"), day("2026-12-21"))),
        )
        val weekend = ClassTableCalendarFile.term("1151", ownTable = true, long, optedIn = emptySet())
        assertEquals(setOf(5, 6, 7, 1), ClassTableThisWeek.holidayWeekdays((1..7).toList(), tuesday, weekend))
        assertEquals(setOf(6, 7, 1), ClassTableThisWeek.holidayWeekdays((1..7).toList(), day("2026-12-19"), weekend))
    }

    @Test
    fun `a day outside the term is no holiday`() {
        val winter = ClassTableCalendarFile.term("1151", ownTable = true, founding, optedIn = emptySet())
        assertEquals(emptySet<Int>(), ClassTableThisWeek.holidayWeekdays((1..7).toList(), day("2027-01-20"), winter))
    }

    @Test
    fun `the week from today carries its holidays, the user's choices on their own table alone`() {
        val tuesday = day("2026-12-15")
        fun holidays(optedIn: Set<Int>, ownTable: Boolean) =
            ClassTableThisWeek.weekOf(tuesday, answered("1151"), "1151", "1151", founding, optedIn, ownTable)?.holidays

        assertEquals(setOf(4), holidays(emptySet(), ownTable = true))
        assertEquals(emptySet<Int>(), holidays(setOf(9), ownTable = true))
        assertEquals("someone else's table ignores the user's choice", setOf(4), holidays(setOf(9), ownTable = false))
    }

    @Test
    fun `a block on a holiday shows its changes but the cancellation`() {
        val thursday = CourseChangeFixture.thursday
        val afternoon = CellRole.SoloStart(CourseChangeFixture.course(), spanCount = 2)
        val cancelled = changes(row(1, "cancelled", periods = listOf("7", "8")))
        val noted = changes(
            row(1, "cancelled", periods = listOf("7", "8")),
            row(2, "note", periods = listOf("7"), values = mapOf("note_zh" to "帶筆電", "note_en" to "Bring a laptop")),
        )

        val workday = ClassTableWeek(thursday, cancelled).marks(afternoon, 4, listOf("7", "8"))
        assertTrue(workday.change!!.isCancelled)
        assertFalse(workday.holiday)
        val holiday = ClassTableWeek(thursday, cancelled, holidays = setOf(4)).marks(afternoon, 4, listOf("7", "8"))
        assertNull(holiday.change)
        assertTrue("the slot carries its day's fade with it", holiday.holiday)
        assertTrue(ClassTableWeek(thursday, cancelled, holidays = setOf(4)).marks(CellRole.Empty, 4, listOf("7")).holiday)
        val held = ClassTableWeek(thursday, noted, holidays = setOf(4)).marks(afternoon, 4, listOf("7", "8")).change!!
        assertFalse(held.isCancelled)
        assertEquals(listOf("Bring a laptop"), held.notes.map { it.noteEn })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the line marks the minute while its switch is on, and none while it is off`() = runTest(UnconfinedTestDispatcher()) {
        val ticks = MutableStateFlow(ClassTableSelection.DayTime(weekday = 4, minuteOfDay = 600))
        val marks = MutableStateFlow(true)
        val seen = mutableListOf<Int?>()
        backgroundScope.launch { ClassTableThisWeek.nowMinutes(ticks, marks).distinctUntilChanged().collect { seen += it } }

        ticks.value = ticks.value.copy(minuteOfDay = 601)
        marks.value = false
        ticks.value = ticks.value.copy(minuteOfDay = 602)
        marks.value = true

        assertEquals(listOf(600, 601, null, 602), seen)
    }
}
