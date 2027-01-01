package org.ntust.app.tigerduck.penpal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.shared.timeline.CourseChange
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** The class a pen pal is in or has next today (iOS PenPalClass.swift). */
class PenPalClassTest {

    /** A Monday. */
    private val monday = LocalDate.of(2026, 10, 12)

    private fun course(no: String, vararg periods: String) = Course(
        courseNo = no, courseName = no, scheduleJson = "{\"1\":[" + periods.joinToString(",") { "\"$it\"" } + "]}",
    )

    /** 3 and 4 run 10:20 to 12:10, and 6 from 13:20 to 14:10. */
    private val courses = listOf(course("LATE", "6"), course("EARLY", "3", "4"))

    private fun at(time: String, day: LocalDate = monday): Instant = day.atTime(LocalTime.parse(time)).atZone(TaipeiClock.zone).toInstant()

    private fun shown(at: Instant, changes: CourseChanges = CourseChanges.EMPTY, classDay: Boolean = true) =
        PenPalClass.of(courses, "1151", at, changes) { classDay }

    @Test
    fun `before a class it is the next one, with no progress`() {
        val next = shown(at("08:00"))!!

        assertEquals("EARLY", next.slot.course.courseNo)
        assertEquals(LocalTime.of(10, 20), next.slot.start)
        assertEquals("1151", next.semester)
        assertNull(next.progress)
    }

    @Test
    fun `during a class it is that one, with how much has passed`() {
        assertEquals(0f, shown(at("10:20"))!!.progress!!, 0f)
        val middle = shown(at("11:15"))!!
        assertEquals("EARLY", middle.slot.course.courseNo)
        assertEquals(0.5f, middle.progress!!, 0.001f)
    }

    @Test
    fun `as a class ends it is the next one, and none after the day's last`() {
        assertEquals("LATE", shown(at("12:10"))?.slot?.course?.courseNo)
        assertNull(shown(at("14:10")))
        assertNull(shown(at("08:00", monday.plusDays(1))))
    }

    @Test
    fun `a day without class has none, and a cancelled one is passed over`() {
        assertNull(shown(at("08:00"), classDay = false))

        val cancelled = CourseChanges.of(listOf(monday to CANCELLED))
        assertEquals("LATE", shown(at("08:00"), cancelled)?.slot?.course?.courseNo)
    }

    private companion object {
        val CANCELLED = CourseChange(
            id = 1, courseNo = "EARLY", kind = CourseChange.Kind.CANCELLED, periods = null, room = null, start = null, end = null,
            noteZh = null, noteEn = null,
        )
    }
}
