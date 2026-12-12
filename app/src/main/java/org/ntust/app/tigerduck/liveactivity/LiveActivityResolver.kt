package org.ntust.app.tigerduck.liveactivity

import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.AppLink
import org.ntust.app.tigerduck.shared.timeline.ClassSlot
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.shared.timeline.ClassTimeline
import org.ntust.app.tigerduck.shared.timeline.CourseMeetings
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.Course
import java.util.Date

/**
 * The first moment [targetMs] is within [leadSec] of the clock as [LiveActivityResolver]
 * counts it: whole seconds left, rounded down, at most the lead, which holds from
 * `target - (lead + 1)s + 1ms` on. The resolver decides by it and lists it as a turning
 * point, so the two cannot drift apart.
 */
internal fun leadOpensAt(targetMs: Long, leadSec: Long): Long = targetMs - (leadSec + 1) * 1000 + 1

/**
 * Picks the single scenario that should drive the Live Update right now, or
 * null if nothing qualifies under current preferences.
 *
 * Priority mirrors iOS's `LiveActivityScenarioResolver`. The assignment
 * comes first, a product decision, so a due-soon warning still shows during
 * class; turning the assignment scenario off gives class-first behaviour.
 * 1. assignmentUrgent — earliest uncompleted assignment due within
 *    `assignmentLeadTime`. Ignored and marked-done ones are the caller's to
 *    leave out; see [org.ntust.app.tigerduck.data.OutstandingAssignments].
 * 2. inClass         — current course for today
 * 3. classPreparing  — next course within `classPreparingLeadTime`
 *
 * Today's classes are the timetable's as the school's course changes leave
 * them ([ClassTimeline]), as iOS's `CourseTimelineResolver`
 * builds its timeline from them: a cancelled class is passed over like a
 * skipped one, and the rest run at their changed times in their changed
 * rooms, online ones in `online`'s, and a class with an assessment says so,
 * as iOS's Live Activity starts do.
 */
class LiveActivityResolver {

    fun resolve(
        courses: List<Course>,
        assignments: List<Assignment>,
        skippedDates: Map<String, List<String>>,
        preferences: LiveActivityPreferences,
        accentHex: Int,
        now: Date = Date(),
        changes: CourseChanges = CourseChanges.EMPTY,
        /** `course_change_online` in the app's language, the room of a class held online. */
        online: String,
    ): LiveActivitySnapshot? {
        val snapshot = pick(courses, assignments, skippedDates, preferences, accentHex, now, changes, online) ?: return null
        // When it began (LiveActivitySnapshot.began): the latest turning point the pick itself
        // changes at, asked a millisecond either side, so the two cannot disagree.
        val scenarioAt = { ms: Long ->
            pick(courses, assignments, skippedDates, preferences, accentHex, Date(ms), changes, online)?.scenario
        }
        val began = turningPoints(courses, assignments, skippedDates, preferences, now, changes)
            .filter { it <= now.time }
            .sortedDescending()
            .firstOrNull { scenarioAt(it - 1) != scenarioAt(it) }
        return snapshot.copy(began = began?.let(::Date))
    }

    /** What the Live Update shows at [now], by the priority above; [resolve] adds when it began. */
    private fun pick(
        courses: List<Course>,
        assignments: List<Assignment>,
        skippedDates: Map<String, List<String>>,
        preferences: LiveActivityPreferences,
        accentHex: Int,
        now: Date,
        changes: CourseChanges,
        online: String,
    ): LiveActivitySnapshot? {
        if (!preferences.isEnabled) return null

        val meeting = unskippedToday(courses, now, skippedDates)
        // Whether or not the in-class scenario is on: a deadline shown now
        // says whether a class is going on under it.
        val current = ClassTimeline.ongoing(meeting, now.toInstant(), changes).firstOrNull()?.let(::Slot)

        if (preferences.showAssignment) {
            // One with no due date has nothing to count down to.
            val urgent = assignments
                .asSequence()
                .filter { !it.isCompleted }
                .mapNotNull { a -> a.studentDueDate?.takeIf { it.after(now) }?.let { a to it } }
                .filter { (_, due) -> now.time >= leadOpensAt(due.time, preferences.assignmentLeadTimeSec) }
                .minByOrNull { (_, due) -> due }
            if (urgent != null) return assignmentSnapshot(urgent.first, urgent.second, accentHex, duringClass = current != null)
        }

        if (preferences.showInClass && current != null) {
            return inClassSnapshot(current, now, accentHex, online)
        }

        if (preferences.showClassPreparing) {
            // Today alone: a class tomorrow is not one to get ready for.
            val upcoming = ClassTimeline.next(meeting, now.toInstant(), changes, daysAhead = 0)?.let(::Slot)
            if (upcoming != null && now.time >= leadOpensAt(upcoming.start.time, preferences.classPreparingLeadTimeSec)) {
                return classPreparingSnapshot(upcoming, accentHex, online)
            }
        }

        return null
    }

    /**
     * Every moment today [pick] can change at, whether or not it does: midnight, which
     * starts today's classes; each class's preparing window opening, its start and its end;
     * and each deadline's lead window opening and the deadline itself, each opening where
     * [pick] decides it ([leadOpensAt]). A progress bar's tick is none of them.
     */
    private fun turningPoints(
        courses: List<Course>,
        assignments: List<Assignment>,
        skippedDates: Map<String, List<String>>,
        preferences: LiveActivityPreferences,
        now: Date,
        changes: CourseChanges,
    ): List<Long> {
        val today = now.toInstant().atZone(AppConstants.TAIPEI_ZONE).toLocalDate()
        val midnight = today.atStartOfDay(AppConstants.TAIPEI_ZONE).toInstant().toEpochMilli()
        val classes = classesToday(courses, now, skippedDates, changes).flatMap {
            listOf(leadOpensAt(it.start.time, preferences.classPreparingLeadTimeSec), it.start.time, it.end.time)
        }
        val deadlines = assignments.mapNotNull { it.studentDueDate?.time }
            .flatMap { listOf(leadOpensAt(it, preferences.assignmentLeadTimeSec), it) }
        return listOf(midnight) + classes + deadlines
    }

    /**
     * Today's class slots whose end is still after [now], sorted by start.
     * Used by the boundary scheduler so it can wake the manager at the
     * preparing-window crossing / class-start / class-end of the next slot.
     * Skipped and cancelled slots are excluded (mirroring [resolve]) so no
     * alarm is armed for a class that does not meet — the wakeup would
     * resolve to nothing and just burn battery.
     */
    fun todaySlotsAfter(
        courses: List<Course>,
        now: Date,
        skippedDates: Map<String, List<String>> = emptyMap(),
        changes: CourseChanges = CourseChanges.EMPTY,
    ): List<Slot> =
        classesToday(courses, now, skippedDates, changes)
            .filter { it.end.after(now) }

    /** One class today: a timetable block, or the piece of one a course change split off. */
    class Slot internal constructor(private val slot: ClassSlot) {
        val course: Course get() = slot.course

        /** This class's periods, not every period of the course that day. */
        val periods: List<String> get() = slot.periods

        /** Its changed start and end, when the school moved them. */
        val start: Date get() = Date.from(slot.startsAt)
        val end: Date get() = Date.from(slot.endsAt)

        /**
         * Its room, the changed one included, [online] for a class held
         * online: a course meeting twice a day can switch rooms in between.
         */
        fun classroom(online: String): String = slot.room(online)

        /** Whether the class has an assessment, which its title marks. */
        val isAssessment: Boolean get() = slot.assessment != null
    }

    /**
     * Today's classes that meet, by start: none the user skipped or the
     * school cancelled. Each piece of a meeting ends at its own end, as iOS
     * ends a class's activity ([CourseMeetings.hasEnded], #905); one a change
     * dropped is not built at all, so the meeting's other pieces carry on
     * (#904).
     */
    private fun classesToday(
        courses: List<Course>,
        now: Date,
        skippedDates: Map<String, List<String>>,
        changes: CourseChanges,
    ): List<Slot> {
        val today = now.toInstant().atZone(AppConstants.TAIPEI_ZONE).toLocalDate()
        return ClassTimeline.meetings(unskippedToday(courses, now, skippedDates), today, changes)
            .filter { !it.isCancelled }
            .map(::Slot)
    }

    /**
     * The courses not skipped today. The timeline doesn't know skipped dates, so they are left
     * out here; LiveActivityManager hands over no courses on a day classes do not meet.
     */
    private fun unskippedToday(
        courses: List<Course>,
        now: Date,
        skippedDates: Map<String, List<String>>,
    ): List<Course> {
        val today = now.toInstant().atZone(AppConstants.TAIPEI_ZONE).toLocalDate()
        val skipped = CourseMeetings.skipsFrom(skippedDates)
        return courses.filterNot { skipped(it, today) }
    }

    private fun inClassSnapshot(slot: Slot, now: Date, accentHex: Int, online: String): LiveActivitySnapshot {
        val total = (slot.end.time - slot.start.time).coerceAtLeast(1L)
        val elapsed = (now.time - slot.start.time).coerceAtLeast(0L)
        val progress = (elapsed.toDouble() / total.toDouble()).coerceIn(0.0, 1.0)
        return LiveActivitySnapshot(
            scenario = LiveActivityScenario.IN_CLASS,
            title = slot.course.displayName,
            subtitle = formatTimeRange(slot.start, slot.end),
            locationText = slot.classroom(online).ifBlank { null },
            instructor = slot.course.instructor.ifBlank { null },
            countdownTarget = slot.end,
            progress = progress,
            accentHex = accentHex,
            sourceId = "class-${slot.course.courseNo}-${slot.periods.firstOrNull()}",
            link = AppLink.ClassTable,
            duringClass = true,
            assessment = slot.isAssessment,
        )
    }

    private fun classPreparingSnapshot(slot: Slot, accentHex: Int, online: String): LiveActivitySnapshot =
        LiveActivitySnapshot(
            scenario = LiveActivityScenario.CLASS_PREPARING,
            title = slot.course.displayName,
            subtitle = formatTimeRange(slot.start, slot.end),
            locationText = slot.classroom(online).ifBlank { null },
            instructor = slot.course.instructor.ifBlank { null },
            countdownTarget = slot.start,
            progress = null,
            accentHex = accentHex,
            sourceId = "prep-${slot.course.courseNo}-${slot.periods.firstOrNull()}",
            link = AppLink.ClassTable,
            assessment = slot.isAssessment,
        )

    private fun assignmentSnapshot(a: Assignment, due: Date, accentHex: Int, duringClass: Boolean): LiveActivitySnapshot =
        LiveActivitySnapshot(
            scenario = LiveActivityScenario.ASSIGNMENT_URGENT,
            title = a.title,
            subtitle = a.courseName,
            locationText = null,
            instructor = null,
            countdownTarget = due,
            progress = null,
            accentHex = accentHex,
            sourceId = "assignment-${a.assignmentId}",
            link = AppLink.assignment(a.assignmentId),
            duringClass = duringClass,
        )

    private fun formatTimeRange(start: Date, end: Date): String {
        val startTime = start.toInstant().atZone(AppConstants.TAIPEI_ZONE).toLocalTime()
        val endTime = end.toInstant().atZone(AppConstants.TAIPEI_ZONE).toLocalTime()
        return "%02d:%02d–%02d:%02d".format(
            startTime.hour, startTime.minute, endTime.hour, endTime.minute,
        )
    }
}
