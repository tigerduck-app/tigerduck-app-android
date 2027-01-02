package org.ntust.app.tigerduck.ui.screen.classtable

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.shared.timeline.ClassSlot
import org.ntust.app.tigerduck.shared.timeline.CourseChange
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.shared.timeline.CourseMeetings
import org.ntust.app.tigerduck.shared.Course
import java.time.Instant
import java.time.LocalDate

/**
 * The class table as a week from today, the mode in which it shows the school's course changes.
 * Ported from iOS `ClassTableViewModel.showsThisWeek` and `columnDate`, and
 * `TimetableGridView.nowLineOffset`.
 */
object ClassTableThisWeek {
    /**
     * The current term's table runs as a week from today once the changes feed has answered;
     * other terms, and every term before then, stay a plain timetable. The feed's term is not
     * compared with the table's, as on iOS.
     */
    fun showsThisWeek(feedTerm: String, tableSemester: String, currentSemester: String): Boolean =
        feedTerm.isNotEmpty() && tableSemester == currentSemester

    /**
     * The week from [today] while [showsThisWeek] holds, with the term's week from [calendar] and
     * its [holidayWeekdays], under the holidays the user still has class on ([optedIn]) on their
     * own table ([ownTable]) alone; null for a plain timetable.
     */
    fun weekOf(
        today: LocalDate,
        changes: CourseChanges,
        tableSemester: String,
        currentSemester: String,
        calendar: AcademicCalendar,
        optedIn: Set<Int>,
        ownTable: Boolean,
    ): ClassTableWeek? = if (showsThisWeek(changes.term, tableSemester, currentSemester)) {
        val term = ClassTableCalendarFile.term(currentSemester, ownTable, calendar, optedIn)
        ClassTableWeek(today, changes, calendar.week(of = tableSemester, on = today), holidayWeekdays(1..7, today, term))
    } else {
        null
    }

    /**
     * The weekdays among [weekdays] whose date in the week from [today] ([columnDate]) falls on a
     * holiday that takes its classes under [term]'s choices: the user's own on their table, none on
     * someone else's. None when the academic calendar lacks the term. As iOS
     * `ClassTableToday.holidayWeekdays` (tigerduck-app#1231).
     */
    fun holidayWeekdays(weekdays: Iterable<Int>, today: LocalDate, term: ClassTableCalendarFile.Term?): Set<Int> {
        term ?: return emptySet()
        return weekdays.filterTo(HashSet()) { term.quietDays.suppressesClasses(columnDate(it, today)) }
    }

    /**
     * [weekOf] for the table [shown] draws from the latest of [days], Taipei's date on the app's
     * clock ([ClassTableSelection.days]), which a debug clock moved a whole week on still changes.
     * Again as the feed, the table, the day, the minute ([ticks]), the academic calendar or the
     * user's holiday choices change, as iOS reads the choices again each minute and as they change.
     */
    fun weeks(
        changes: Flow<CourseChanges>,
        shown: Flow<ShownClassTable>,
        days: Flow<LocalDate>,
        ticks: Flow<*>,
        calendar: AcademicCalendarStore,
        currentSemester: () -> String,
    ): Flow<ClassTableWeek?> = combine(
        changes, shown, combine(days, ticks) { day, _ -> day }, calendar.calendar, calendar.changes.onStart { emit(Unit) },
    ) { feed, table, today, academic, _ ->
        weekOf(today, feed, table.semester, currentSemester(), academic, calendar.optedInHolidayIds, ownTable = !table.isSomeoneElses)
    }

    /** The minute the current-time line marks, at each of [ticks], while "Mark current time" is on ([marks]); null for no line. */
    fun nowMinutes(ticks: Flow<ClassTableSelection.DayTime>, marks: Flow<Boolean>): Flow<Int?> =
        combine(ticks, marks) { tick, on -> tick.minuteOfDay.takeIf { on } }

    /**
     * The date the [weekday] column (1 = Monday … 7 = Sunday) shows. The week runs from [today], so
     * on a Wednesday the Monday and Tuesday columns are next week's.
     */
    fun columnDate(weekday: Int, today: LocalDate): LocalDate =
        today.plusDays(((weekday - today.dayOfWeek.value + 7) % 7).toLong())

    /** [columnDate] for the Taipei day of [now]. */
    fun columnDate(weekday: Int, now: Instant): LocalDate =
        columnDate(weekday, now.atZone(AppConstants.TAIPEI_ZONE).toLocalDate())

    /**
     * Where the current-time line crosses the rows, from the top of the first one, row `i` starting
     * at `i * rowPitch`: inside a period by the share of it gone, between two shown periods in the
     * middle of their gap. Null before the first period and after the last. [periods] are the
     * shown rows' start and end, in minutes of the day.
     */
    fun nowLineOffset(minute: Int, periods: List<IntRange>, rowPitch: Float, cellHeight: Float): Float? {
        for ((index, period) in periods.withIndex()) {
            val top = index * rowPitch
            if (minute < period.first) return if (index == 0) null else top - (rowPitch - cellHeight) / 2
            if (minute <= period.last) {
                return top + cellHeight * (minute - period.first) / maxOf(1, period.last - period.first)
            }
        }
        return null
    }
}

/** The tag of the class table's current-time line. */
internal const val NOW_LINE_TAG = "class-table-now-line"

/**
 * The week from [today] the class table shows, with the school's [changes] its blocks show and
 * [termWeek], the term's week its header shows, null outside the term. As the iPhone's
 * `showsThisWeek` mode.
 */
data class ClassTableWeek(
    val today: LocalDate,
    val changes: CourseChanges,
    val termWeek: Int? = null,
    /**
     * The weekdays on a holiday that takes their classes, drawn faded whole with no cancellation;
     * see [ClassTableThisWeek.holidayWeekdays].
     */
    val holidays: Set<Int> = emptySet(),
) {
    val todayWeekday: Int get() = today.dayOfWeek.value

    /** The date the [weekday] column stands for. */
    fun date(weekday: Int): LocalDate = ClassTableThisWeek.columnDate(weekday, today)

    /** The block of [course]'s [periods] on [weekday]'s date as the school changed it; null when it changed nothing. */
    fun meeting(course: Course, weekday: Int, periods: List<String>): ClassSlot? =
        CourseMeetings.meeting(course, periods, date(weekday), changes)?.takeIf { it.changes.isNotEmpty() }

    /**
     * What the slot of [role] on [weekday] shows of the school's changes, [periods] being the
     * table's periods from the slot's own. A solo block shows its changed meeting; a 衝堂 cluster,
     * whose lanes follow the timetable's spans, keeps the weekly look but for its courses'
     * assessments, as on iOS. A slot on one of the [holidays] says so, and its block shows no
     * cancellation.
     */
    fun marks(role: CellRole, weekday: Int, periods: List<String>): SlotMarks {
        val holiday = weekday in holidays
        // A block's meetings whole, as one over hidden period 5 is two.
        fun assessed(course: Course, offset: Int, span: Int): Boolean =
            periods.drop(offset).take(span).let { it.isNotEmpty() && meeting(course, weekday, it)?.assessment != null }
        return when (role) {
            is CellRole.SoloStart -> SlotMarks(
                change = meeting(role.course, weekday, periods.take(role.spanCount)).let { if (holiday) it?.withoutCancellation() else it },
                holiday = holiday,
            )
            is CellRole.ConflictStart -> SlotMarks(
                assessed = listOf(Triple(role.courseA, role.offsetA, role.spanA), Triple(role.courseB, role.offsetB, role.spanB))
                    .filter { (course, offset, span) -> assessed(course, offset, span) }
                    .mapTo(HashSet()) { (course, offset) -> course.courseNo to offset },
                holiday = holiday,
            )
            is CellRole.MultiConflictStart -> SlotMarks(
                assessed = role.members.filter { assessed(it.course, it.offset, it.span) }.mapTo(HashSet()) { it.course.courseNo to it.offset },
                holiday = holiday,
            )
            CellRole.Empty, CellRole.Skip -> SlotMarks(holiday = holiday)
        }
    }
}

/**
 * This block without the school's cancellation, as a holiday's day shows it; null when the
 * cancellation was its only change. As iOS `CourseTimeSlot.withoutCancellation`.
 */
internal fun ClassSlot.withoutCancellation(): ClassSlot? =
    copy(changes = changes.filter { it.kind != CourseChange.Kind.CANCELLED }).takeIf { it.changes.isNotEmpty() }

/**
 * A class table slot's course changes: a solo block's changed meeting, or the blocks of a 衝堂
 * cluster with an assessment, by course number and the row the block starts at in the cluster, as
 * a course can meet twice in one. [holiday] is whether its day is a holiday, which fades the slot
 * ([holidayFade]); kept with the rest, so a block leaving in a switch fades as its own table
 * decided, with its own marks.
 */
data class SlotMarks(
    val change: ClassSlot? = null,
    val assessed: Set<Pair<String, Int>> = emptySet(),
    val holiday: Boolean = false,
)
