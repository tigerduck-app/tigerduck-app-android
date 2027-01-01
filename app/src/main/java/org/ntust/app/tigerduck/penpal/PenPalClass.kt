package org.ntust.app.tigerduck.penpal

import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.timeline.ClassSlot
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.shared.timeline.CourseMeetings
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject

/** The class a pen pal is in, with how much of it has passed, or else their next one today (iOS PenPalClass.swift). */
data class PenPalClass(val slot: ClassSlot, val semester: String, val progress: Float?) {
    companion object {
        /** Of [courses] on [semester] at [now]; null once the day has none left. */
        fun of(courses: List<Course>, semester: String, now: Instant, changes: CourseChanges, isClassDay: (LocalDate) -> Boolean): PenPalClass? {
            val slot = CourseMeetings.meetingSlots(courses, now.atZone(TaipeiClock.zone).toLocalDate(), changes, isClassDay)
                .firstOrNull { it.endsAt > now } ?: return null
            if (slot.startsAt > now) return PenPalClass(slot, semester, progress = null)
            val length = slot.endsAt.toEpochMilli() - slot.startsAt.toEpochMilli()
            return PenPalClass(slot, semester, (now.toEpochMilli() - slot.startsAt.toEpochMilli()).toFloat() / length)
        }
    }
}

/** Finds each pen pal's [PenPalClass] by the school's calendar and course changes as they are now. */
class PenPalClasses internal constructor(
    private val semester: () -> String,
    private val calendar: () -> AcademicCalendar,
    private val changes: () -> CourseChanges,
) {
    @Inject constructor(cache: DataCache, calendar: AcademicCalendarStore, changes: CourseChangeStore, demo: DemoPenPals) : this(
        semester = cache::currentSemesterCode,
        // The demo's week is no term's, so its pen pals have class on every weekday.
        calendar = { if (demo.isSignedIn()) AcademicCalendar.EMPTY else calendar.current() },
        changes = changes::current,
    )

    /** No holiday the student asked to keep their own classes on counts: a pen pal did not ask. */
    fun of(person: ImportedPerson, now: Instant): PenPalClass? {
        val semester = semester()
        val calendar = calendar()
        return PenPalClass.of(person.courses(semester), semester, now, changes()) { !calendar.isQuietDay(it, emptySet()) }
    }
}
