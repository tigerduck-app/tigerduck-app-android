package org.ntust.app.tigerduck.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.academic.Holiday
import org.ntust.app.tigerduck.academic.QuietDays
import org.ntust.app.tigerduck.academic.SemesterTerm
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.changes
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.row
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.thursday
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import java.time.LocalDate
import java.time.LocalDateTime

/** What an assistant is told of the class table, as iOS `ClassAnswerTests`. Thursday 2026-11-05 is the fixture's day. */
class ClassAnswersTest {
    private val term = AcademicCalendar(
        revision = 1L,
        terms = listOf(SemesterTerm("1151", LocalDate.parse("2026-09-07"), LocalDate.parse("2026-12-25"))),
        holidays = listOf(Holiday(1, "校慶", "Anniversary", LocalDate.parse("2026-11-06"), LocalDate.parse("2026-11-06"))),
    )
    private val courses = listOf(
        Course.fromSchedule("CC901", "Morning", classroom = "T1-101", schedule = mapOf(4 to listOf("1", "2"))),
        Course.fromSchedule("CC902", "Late", classroom = "T2-202", schedule = mapOf(4 to listOf("3"), 5 to listOf("1"))),
        Course.fromSchedule("CC903", "Monday", schedule = mapOf(1 to listOf("2"))),
    )

    private fun answers(changes: CourseChanges = CourseChanges.EMPTY, courses: List<Course> = this.courses) =
        ClassAnswers(courses, changes, QuietDays(term, emptySet()))

    private fun at(time: String) = LocalDateTime.parse(time).atZone(TaipeiClock.zone).toInstant()

    private val morning = ClassMeeting("Morning", "T1-101", "2026-11-05", "08:10", "10:00")
    private val late = ClassMeeting("Late", "T2-202", "2026-11-05", "10:20", "11:10")

    @Test
    fun `the class going on and the one after it, with their rooms and times`() {
        assertEquals(NowAndNextClass(null, morning), answers().nowAndNext(at("2026-11-05T07:00")))
        assertEquals(NowAndNextClass(morning, late), answers().nowAndNext(at("2026-11-05T09:00")))
        assertEquals("one ending now is over", NowAndNextClass(null, late), answers().nowAndNext(at("2026-11-05T10:00")))
    }

    @Test
    fun `after the day's last class the next is past the holiday and the weekend, and past the term none`() {
        val monday = ClassMeeting("Monday", "", "2026-11-09", "09:10", "10:00")
        assertEquals(NowAndNextClass(null, monday), answers().nowAndNext(at("2026-11-05T12:00")))
        assertEquals(NowAndNextClass(null, null), answers().nowAndNext(at("2026-12-25T23:00")))
    }

    @Test
    fun `a day's classes, and none on a holiday, outside the term or on a free day`() {
        assertEquals(ClassesOfDay("2026-11-05", listOf(morning, late)), answers().on(thursday))
        for (day in listOf("2026-11-06", "2027-01-07", "2026-11-07")) {
            assertEquals(ClassesOfDay(day, emptyList()), answers().on(LocalDate.parse(day)))
        }
    }

    @Test
    fun `a cancelled class is no class, and one moved is in its new room`() {
        val changed = answers(
            changes(
                row(1, "cancelled", periods = listOf("1", "2"), courseNo = "CC901"),
                row(2, "room", periods = listOf("3"), values = mapOf("room" to "T9-909"), courseNo = "CC902"),
            ),
        )
        val moved = late.copy(room = "T9-909")
        assertEquals(listOf(moved), changed.on(thursday).classes)
        assertNull(changed.nowAndNext(at("2026-11-05T09:00")).current)
        assertEquals(moved, changed.nowAndNext(at("2026-11-05T09:00")).next)
    }

    @Test
    fun `a class that began while another still runs is next, with its real start`() {
        val overlap = listOf(
            Course.fromSchedule("CC901", "Long", schedule = mapOf(4 to listOf("3", "4"))),
            Course.fromSchedule("CC902", "Inside", schedule = mapOf(4 to listOf("4"))),
        )
        val now = answers(courses = overlap).nowAndNext(at("2026-11-05T11:30"))
        assertEquals("Long" to "Inside", now.current?.courseName to now.next?.courseName)
        assertEquals("11:20", now.next?.startTime)
    }

    @Test
    fun `the day asked is today when left out, and one that is no date is refused`() {
        for (none in listOf(null, "", " ")) assertEquals(thursday, dayAsked(none, today = thursday))
        assertEquals(LocalDate.parse("2026-11-09"), dayAsked(" 2026-11-09 ", today = thursday))
        for (bad in listOf("tomorrow", "11/09", "2026-02-30")) assertNull(bad, dayAsked(bad, today = thursday))
    }
}
