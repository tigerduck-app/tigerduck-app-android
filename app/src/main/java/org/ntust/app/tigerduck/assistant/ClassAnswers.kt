package org.ntust.app.tigerduck.assistant

import androidx.appfunctions.AppFunctionSerializable
import org.ntust.app.tigerduck.academic.QuietDays
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.shared.timeline.ClassSlot
import org.ntust.app.tigerduck.shared.timeline.ClassTimeline
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.widget.CourseBlock
import java.time.Instant
import java.time.LocalDate

/** One class meeting of the student's timetable, with the school's changes to it applied. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class ClassMeeting(
    /** The name of the course. */
    val courseName: String,
    /** The room it meets in, such as TR-313, or "online" for a class held online. Empty when the school gives none. */
    val room: String,
    /** The date it meets on, as yyyy-MM-dd. */
    val date: String,
    /** When it starts, in Taipei time, as HH:mm. */
    val startTime: String,
    /** When it ends, in Taipei time, as HH:mm. */
    val endTime: String,
)

/** The student's class going on now and the one after it. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class NowAndNextClass(
    /** The class going on now, or null when none is. */
    val current: ClassMeeting?,
    /** The next class to start, today or within the next 7 days, or null when there is none. */
    val next: ClassMeeting?,
)

/** The student's classes on one day. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class ClassesOfDay(
    /** The day, as yyyy-MM-dd. */
    val date: String,
    /** The classes that meet that day, by start time. Empty on a holiday, outside the term, or on a day with no class. */
    val classes: List<ClassMeeting>,
)

/**
 * The answers about the student's own class table that an assistant gets, as iOS `ClassAnswer`:
 * from the timetable this phone holds, by the widgets' rules. A cancelled class is no class, a moved one
 * is at its new time and in its new room, and a day in [quietDays] has none.
 */
internal class ClassAnswers(
    private val courses: List<Course>,
    private val changes: CourseChanges,
    private val quietDays: QuietDays,
) {
    fun nowAndNext(now: Instant): NowAndNextClass {
        val today = now.atZone(TaipeiClock.zone).toLocalDate()
        val ahead = (0L..DAYS_AHEAD).asSequence().flatMap { meetings(today.plusDays(it)) }
        return NowAndNextClass(
            current = meetings(today).firstOrNull { it.isOn(now) }?.let(::answer),
            next = ahead.firstOrNull { it.startsAt > now }?.let(::answer),
        )
    }

    fun on(date: LocalDate) = ClassesOfDay(date.toString(), meetings(date).map(::answer))

    private fun meetings(date: LocalDate): List<ClassSlot> =
        if (date in quietDays) emptyList() else ClassTimeline.meetings(courses, date, changes).filterNot { it.isCancelled }

    private fun answer(slot: ClassSlot) = ClassMeeting(
        courseName = slot.course.displayName,
        room = CourseBlock.of(slot).classroom(online = "online"),
        date = slot.date.toString(),
        startTime = slot.start.toString(),
        endTime = slot.end.toString(),
    )

    private companion object {
        const val DAYS_AHEAD = 7L
    }
}
