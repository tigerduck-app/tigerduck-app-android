package org.ntust.app.tigerduck.shared.timeline

import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.PeriodTimes
import org.ntust.app.tigerduck.shared.blockClassroom
import org.ntust.app.tigerduck.shared.contiguousPeriodRuns
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.shared.timeline.CourseChange.Kind
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale

/**
 * One class of a course on one day as the school changed it: a fragment of a timetable meeting,
 * or a whole meeting merged back for the class table and the course detail. [start] and [end]
 * already hold a changed time. Ported from iOS `CourseTimeSlot`.
 */
data class ClassSlot(
    /** `courseNo_yyyyMMdd_firstPeriod`; the course number may itself hold underscores. */
    val id: String,
    val course: Course,
    val date: LocalDate,
    val periods: List<String>,
    val start: LocalTime,
    val end: LocalTime,
    /** The school's changes to this class. */
    val changes: List<CourseChange> = emptyList(),
    /** The timetable's time, kept only when a change moved it. */
    val originalStart: LocalTime? = null,
    val originalEnd: LocalTime? = null,
    /**
     * Whether a time between merged meetings moved, which [start] and [end] cannot show: with
     * period 5 hidden, periods 4 and 6 are one block, and period 4 may end early.
     */
    val innerTimesChanged: Boolean = false,
) {
    /** 1 = Monday … 7 = Sunday, as course schedules are keyed. */
    val weekday: Int get() = date.dayOfWeek.value

    // Kept once made: the slider asks for these per class on every frame of a drag.
    val startsAt: Instant by lazy(LazyThreadSafetyMode.PUBLICATION) {
        date.atTime(start).atZone(TaipeiClock.zone).toInstant()
    }

    val endsAt: Instant by lazy(LazyThreadSafetyMode.PUBLICATION) {
        date.atTime(end).atZone(TaipeiClock.zone).toInstant()
    }

    val isCancelled: Boolean get() = changes.any { it.kind == Kind.CANCELLED }

    /**
     * The note the school gave the class's cancellation, in [locale]'s language (錄影授課 for a
     * lecture replaced by a recording); null for a class held, or cancelled without one.
     */
    fun cancelledNote(locale: Locale): String? = CourseChange.cancelledNote(changes, locale)

    /** [cancelled] (停課) and the note of the class's cancellation after it, as [CourseChange.cancelledText] writes them. */
    fun cancelledText(cancelled: String, locale: Locale): String = CourseChange.cancelledText(cancelled, cancelledNote(locale))

    /**
     * Whether [now] is within this class: from its start minute, and over from its end minute
     * (`start <= now < end`). A cancelled class is judged by its times too; callers that skip it say so.
     */
    fun isOn(now: Instant): Boolean = startsAt <= now && now < endsAt

    val notes: List<CourseChange> get() = changes.filter { it.kind == Kind.NOTE }

    /** The class's assessment, which marks its course name; none for a cancelled class, as on iOS. */
    val assessment: CourseChange? get() = if (isCancelled) null else changes.firstOrNull { it.kind == Kind.ASSESSMENT }

    /** The changes that hold the class online, in period order: not one a newer room change overrides. */
    val onlineChanges: List<CourseChange>
        get() = periods.mapNotNull { period -> placeChange(changes, period)?.takeIf { it.kind == Kind.ONLINE } }.distinct()

    /** The change that holds the class online, which shows in place of its room. */
    val online: CourseChange? get() = onlineChanges.firstOrNull()

    /** Whether the school moved the class to another room or online. */
    val hasChangedRoom: Boolean get() = changes.any { it.kind == Kind.ROOM || it.kind == Kind.ONLINE }

    val hasChangedTime: Boolean get() = originalStart != null || originalEnd != null || innerTimesChanged

    /**
     * The places the school moved this class to, in period order and each once: a moved room, or
     * [online] for a period held online, which a null [online] leaves out. Empty when none moved.
     */
    fun movedRooms(online: String?): List<String> =
        periods.mapNotNull { period -> placeChange(changes, period)?.let { if (it.kind == Kind.ONLINE) online else it.room } }.distinct()

    /**
     * The changed room, [online] for a class held online, else the timetable's room for these
     * periods. A merged meeting moved to other rooms over different periods names each, in period
     * order, where iOS names only the first.
     */
    fun room(online: String): String = movedRooms(online).joinToString(", ").ifEmpty { course.blockClassroom(weekday, periods) }
}

/** The change that says where [period] is held, a room or online: the first, as the feed's newest wins. */
internal fun placeChange(changes: List<CourseChange>, period: String): CourseChange? =
    changes.firstOrNull { (it.kind == Kind.ROOM || it.kind == Kind.ONLINE) && it.covers(period) }

/** A day with changes and its changed meetings. Ported from iOS `CourseTimeSlot.upcomingChanges`. */
data class ChangedDay(val day: LocalDate, val meetings: List<ClassSlot>)

/**
 * A course's meetings on a day under the school's changes, and the classes they split into.
 *
 * A meeting is one run of consecutive timetable periods. A new start or end moves the meeting as a
 * whole; a cancellation, a room or an online class covers only its own periods, so a meeting splits
 * into fragments where those differ. The time surfaces (Home, widgets, Live Activity) run on
 * fragments, so part of a meeting can be cancelled while the rest still meets; the class table and
 * the course detail show the merged meeting, cancelled only when every period is. Ported from iOS
 * `CourseTimeSlot`.
 */
object CourseMeetings {
    /** No class skipped by the user. */
    val NO_SKIPS: (Course, LocalDate) -> Boolean = { _, _ -> false }

    /**
     * The skip rule for the user's [skippedDates]: course number to the days (`yyyy-MM-dd`, as
     * [LocalDate.toString] writes them) it is skipped on. One rule for every screen that asks, so
     * the Live Activity, the reminders and the slider cannot disagree about a skipped course.
     */
    fun skipsFrom(skippedDates: Map<String, List<String>>): (Course, LocalDate) -> Boolean =
        { course, date -> skippedDates[course.courseNo]?.contains(date.toString()) == true }

    /** Every class of [courses] on [date], fragments included, by start. */
    fun buildSlots(courses: List<Course>, date: LocalDate, changes: CourseChanges): List<ClassSlot> =
        courses
            .flatMap { course -> meetings(course, date, changes).flatMap { it.slots() } }
            .sortedBy { it.start }

    /** The classes that meet on [date]: none on a day classes do not meet, and none skipped or cancelled. */
    fun meetingSlots(
        courses: List<Course>,
        date: LocalDate,
        changes: CourseChanges,
        isClassDay: (LocalDate) -> Boolean,
        skipped: (Course, LocalDate) -> Boolean = NO_SKIPS,
    ): List<ClassSlot> {
        if (!isClassDay(date)) return emptyList()
        return buildSlots(courses, date, changes).filter { !it.isCancelled && !skipped(it.course, date) }
    }

    /**
     * The meetings overlapping [periods] on [date] as one slot, fragments merged back. A cancellation
     * of some of its periods leaves it standing; a room or note over any applies to all of it.
     */
    fun meeting(course: Course, periods: List<String>, date: LocalDate, changes: CourseChanges): ClassSlot? =
        merged(meetings(course, date, changes).filter { meeting -> meeting.periods.any { it in periods } })

    /** Each meeting on [date] with a change, merged as the class table shows it. */
    fun changedMeetings(course: Course, date: LocalDate, changes: CourseChanges): List<ClassSlot> =
        meetings(course, date, changes)
            .mapNotNull { merged(listOf(it)) }
            .filter { it.changes.isNotEmpty() }

    /**
     * The classes of each meeting with more than a note on [date] (moved, cancelled, given a room,
     * held online or assessed), as the day's slots show them. As iOS's, since the widgets mark an
     * assessment.
     */
    fun changedClasses(course: Course, date: LocalDate, changes: CourseChanges): List<ClassSlot> =
        classesOfMeetings(course, date, changes) { it != Kind.NOTE }

    /**
     * [changedClasses] but for a meeting only assessed: the classes of each meeting that no longer
     * runs as the timetable has it, as the watch takes them, which marks no assessment. A class a
     * change left empty is not among them, which the meeting's other changes still say.
     */
    fun changedTimetableClasses(course: Course, date: LocalDate, changes: CourseChanges): List<ClassSlot> =
        classesOfMeetings(course, date, changes) { it != Kind.NOTE && it != Kind.ASSESSMENT }

    private fun classesOfMeetings(course: Course, date: LocalDate, changes: CourseChanges, kind: (Kind) -> Boolean) =
        meetings(course, date, changes)
            .filter { meeting -> meeting.changes.any { kind(it.kind) } }
            .flatMap { it.slots() }

    /** The feed's days on or after [from] with a changed meeting of [course], earliest first. */
    fun upcomingChanges(course: Course, from: LocalDate, changes: CourseChanges): List<ChangedDay> =
        changes.days(course.courseNo)
            .filter { it >= from }
            .map { ChangedDay(it, changedMeetings(course, it, changes)) }
            .filter { it.meetings.isNotEmpty() }

    /**
     * Whether the class [slotId] names is skipped by the user or cancelled. Only the id's own period
     * is checked, as iOS does.
     */
    fun isSkipped(
        slotId: String,
        courses: List<Course>,
        changes: CourseChanges,
        skipped: (Course, LocalDate) -> Boolean = NO_SKIPS,
    ): Boolean {
        val id = SlotId.parse(slotId) ?: return false
        return courses.any { it.courseNo == id.courseNo && skipped(it, id.day) } ||
            changes.isCancelled(id.courseNo, id.day, id.period)
    }

    /**
     * Whether the class [slotId] names is over at [now] by its changed times: its own piece when one
     * still has that id (#905), or else every piece of its meeting that is not cancelled, as a change
     * can drop the piece an activity began with (#904).
     */
    fun hasEnded(slotId: String, courses: List<Course>, now: Instant, changes: CourseChanges): Boolean {
        val id = SlotId.parse(slotId) ?: return false
        return courses.filter { it.courseNo == id.courseNo }.any { course ->
            val meeting = meetings(course, id.day, changes).firstOrNull { id.period in it.periods } ?: return@any false
            val running = meeting.slots().filter { !it.isCancelled }
            val own = running.firstOrNull { it.id == slotId }
            if (own != null) own.endsAt <= now else running.all { it.endsAt <= now }
        }
    }

    private class Meeting(
        val course: Course,
        val date: LocalDate,
        val periods: List<String>,
        val start: LocalTime,
        val end: LocalTime,
        val timetableStart: LocalTime,
        val timetableEnd: LocalTime,
        val changes: List<CourseChange>,
        /** The feed's changes of the course that day, newest first, which [merged] keeps the order of. */
        val dayChanges: List<CourseChange>,
    ) {
        fun isCancelled(period: String): Boolean = changes.any { it.kind == Kind.CANCELLED && it.covers(period) }

        /** Where [period] is held, as a key: a moved room and online differ, as on iOS. */
        fun place(period: String): Pair<Kind, String?>? = placeChange(changes, period)?.let { it.kind to it.room }

        /** Its fragments, or the meeting whole when its new times leave none. */
        fun slots(): List<ClassSlot> = fragments().ifEmpty { listOfNotNull(merged(listOf(this))) }

        /**
         * Runs of periods alike in cancellation and place. Inner boundaries keep the timetable times,
         * clamped into the meeting; a run left empty is dropped, and the outer surviving ones meet
         * the meeting's own start and end. Notes and assessments never split.
         */
        fun fragments(): List<ClassSlot> {
            val runs = mutableListOf<MutableList<String>>()
            for (period in periods) {
                val last = runs.lastOrNull()?.last()
                if (last != null && isCancelled(last) == isCancelled(period) && place(last) == place(period)) {
                    runs.last() += period
                } else {
                    runs += mutableListOf(period)
                }
            }
            val pieces = runs.mapIndexedNotNull { index, run ->
                val ownStart = periodTime(run.first(), end = false) ?: return@mapIndexedNotNull null
                val ownEnd = periodTime(run.last(), end = true) ?: return@mapIndexedNotNull null
                val pieceStart = if (index == 0) start else minOf(maxOf(ownStart, start), end)
                val pieceEnd = if (index == runs.lastIndex) end else minOf(maxOf(ownEnd, start), end)
                if (pieceStart < pieceEnd) Piece(run, pieceStart, pieceEnd, ownStart, ownEnd) else null
            }
            return pieces.mapIndexed { index, piece ->
                val fragmentStart = if (index == 0) start else piece.start
                val fragmentEnd = if (index == pieces.lastIndex) end else piece.end
                ClassSlot(
                    id = slotId(course, date, piece.periods.first()),
                    course = course,
                    date = date,
                    periods = piece.periods,
                    start = fragmentStart,
                    end = fragmentEnd,
                    changes = changes.filter { change ->
                        change.kind == Kind.START || change.kind == Kind.END || piece.periods.any(change::covers)
                    },
                    originalStart = piece.ownStart.takeIf { it != fragmentStart },
                    originalEnd = piece.ownEnd.takeIf { it != fragmentEnd },
                )
            }
        }
    }

    private class Piece(
        val periods: List<String>,
        val start: LocalTime,
        val end: LocalTime,
        val ownStart: LocalTime,
        val ownEnd: LocalTime,
    )

    private fun meetings(course: Course, date: LocalDate, changes: CourseChanges): List<Meeting> {
        val dayChanges = changes.changes(course.courseNo, date)
        return contiguousPeriodRuns(course.schedule[date.dayOfWeek.value].orEmpty()).mapNotNull { run ->
            val timetableStart = periodTime(run.first(), end = false) ?: return@mapNotNull null
            val timetableEnd = periodTime(run.last(), end = true) ?: return@mapNotNull null
            var applied = dayChanges.filter { change -> run.any(change::covers) }
            var start = changedTime(Kind.START, applied) ?: timetableStart
            var end = changedTime(Kind.END, applied) ?: timetableEnd
            // A new start past the end, or a new end before the start, is a feed error; the meeting
            // keeps its times and its other changes.
            if (end <= start) {
                start = timetableStart
                end = timetableEnd
                applied = applied.filter { it.kind != Kind.START && it.kind != Kind.END }
            }
            // An assessment or online class over only cancelled periods marks none of the held ones,
            // and an online class holds none where a newer room change wins.
            val held = run.filter { period -> applied.none { it.kind == Kind.CANCELLED && it.covers(period) } }
            val places = held.mapNotNull { placeChange(applied, it) }
            applied = applied.filter {
                when (it.kind) {
                    Kind.ASSESSMENT -> held.any(it::covers)
                    Kind.ONLINE -> places.any { place -> place === it }
                    else -> true
                }
            }
            Meeting(course, date, run, start, end, timetableStart, timetableEnd, applied, dayChanges)
        }
    }

    /**
     * The meetings as one slot: their own start and end, and cancelled only when every period is.
     * A moved end between two of them marks the slot's time as changed though its own ends held.
     */
    private fun merged(meetings: List<Meeting>): ClassSlot? {
        val first = meetings.firstOrNull() ?: return null
        val last = meetings.last()
        val isCancelled = meetings.all { meeting -> meeting.periods.all(meeting::isCancelled) }
        val kept = mutableListOf<CourseChange>()
        for (change in meetings.flatMap { it.changes }) {
            if ((isCancelled || change.kind != Kind.CANCELLED) && kept.none { it.id == change.id }) kept += change
        }
        // Newest first again, as each meeting's own are: of a room and an online class over one
        // period, the one the feed has last wins on a block over two meetings too.
        kept.sortBy { change -> first.dayChanges.indexOfFirst { it.id == change.id } }
        return ClassSlot(
            id = slotId(first.course, first.date, first.periods.first()),
            course = first.course,
            date = first.date,
            periods = meetings.flatMap { it.periods },
            start = first.start,
            end = last.end,
            changes = kept,
            originalStart = first.timetableStart.takeIf { it != first.start },
            originalEnd = last.timetableEnd.takeIf { it != last.end },
            innerTimesChanged = meetings.dropLast(1).any { it.end != it.timetableEnd } ||
                meetings.drop(1).any { it.start != it.timetableStart },
        )
    }

    private fun periodTime(period: String, end: Boolean): LocalTime? {
        val times = PeriodTimes.mapping[period] ?: return null
        return time(if (end) times.second else times.first)
    }

    /** The first change of [kind]'s time; one this build cannot read leaves the timetable's. */
    private fun changedTime(kind: Kind, changes: List<CourseChange>): LocalTime? {
        val change = changes.firstOrNull { it.kind == kind } ?: return null
        return time((if (kind == Kind.START) change.start else change.end) ?: return null)
    }

    private fun time(text: String): LocalTime? {
        val parts = text.split(":").mapNotNull { it.toIntOrNull() }
        if (parts.size != 2) return null
        return runCatching { LocalTime.of(parts[0], parts[1]) }.getOrNull()
    }

    private val dayKey: DateTimeFormatter =
        DateTimeFormatter.ofPattern("uuuuMMdd", Locale.US).withResolverStyle(ResolverStyle.STRICT)

    private fun slotId(course: Course, date: LocalDate, firstPeriod: String): String =
        "${course.courseNo}_${date.format(dayKey)}_$firstPeriod"

    /** A slot id read from the right, as its course number may hold underscores. */
    private class SlotId(val courseNo: String, val day: LocalDate, val period: String) {
        companion object {
            fun parse(id: String): SlotId? {
                val parts = id.split("_")
                if (parts.size < 3) return null
                val day = try {
                    LocalDate.parse(parts[parts.size - 2], dayKey)
                } catch (_: DateTimeParseException) {
                    return null
                }
                return SlotId(parts.dropLast(2).joinToString("_"), day, parts.last())
            }
        }
    }
}
