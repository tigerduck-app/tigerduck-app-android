// What the class table can say about a course once you know which cell the
// user tapped, and what "now" is.
//
// All of it derives from a course plus a weekday, a period, or a wall-clock
// minute — no state, no I/O — so it is here rather than on the ViewModel,
// where reaching any of it meant standing up Hilt.

package org.ntust.app.tigerduck.ui.screen.classtable

import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.academic.QuietDays
import org.ntust.app.tigerduck.shared.time.TimeRange
import org.ntust.app.tigerduck.shared.timeline.ClassSlot
import org.ntust.app.tigerduck.shared.timeline.ClassTimeline
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.shared.timeline.CourseMeetings
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.contiguousPeriodRuns
import org.ntust.app.tigerduck.shared.parseHm
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import java.time.LocalDate
import java.time.LocalTime
import java.util.Calendar
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.ntust.app.tigerduck.shared.clock.AppClock

object ClassTableSelection {

    /**
     * Whether a course picked now is someone else's, which its detail shows read-only: one picked
     * from the class table while it shows someone else's. One picked from the live term, as Home
     * and the today strip pick it, is the user's own whatever the class table shows, as iOS opens
     * it from Home.
     */
    fun isSomeoneElses(showingSomeoneElse: Boolean, fromLiveTerm: Boolean): Boolean =
        showingSomeoneElse && !fromLiveTerm

    /**
     * The course the detail shows for [selected], as it is now, so a rename made from the detail
     * shows at once: the copy in the term it was picked from. That is [courses], the grid's term,
     * unless it was picked [fromAnotherTerm], the live term the today strip shows while the grid
     * is on another, whose copy is in [liveCourses]; one course number can be in both. A course
     * no longer listed keeps the copy that was picked.
     */
    fun detailCourse(
        selected: Course?,
        courses: List<Course>,
        liveCourses: List<Course>,
        fromAnotherTerm: Boolean,
    ): Course? {
        selected ?: return null
        val term = if (fromAnotherTerm) liveCourses else courses
        return term.firstOrNull { it.courseNo == selected.courseNo } ?: selected
    }

    /** Whether the detail offers a rename: only where the term [detailCourse] reads lists the course, as an older term's or one looked up is in no list to rename. */
    fun renames(selected: Course?, courses: List<Course>, liveCourses: List<Course>, fromAnotherTerm: Boolean): Boolean =
        (if (fromAnotherTerm) liveCourses else courses).any { it.courseNo == selected?.courseNo }

    /**
     * The course a rename of [courseNo] is measured against and synced for: the copy of the term
     * it was opened from, the live term's for a course picked from the today strip
     * ([fromAnotherTerm]), else the grid term's; failing that, the other term's copy.
     */
    fun renameTarget(
        courseNo: String,
        courses: List<Course>,
        liveCourses: List<Course>,
        fromAnotherTerm: Boolean,
    ): Course? {
        val (first, second) = if (fromAnotherTerm) liveCourses to courses else courses to liveCourses
        return first.firstOrNull { it.courseNo == courseNo } ?: second.firstOrNull { it.courseNo == courseNo }
    }

    /** [courses] with [courseNo]'s own name set to [name], or cleared with null. */
    fun renamed(courses: List<Course>, courseNo: String, name: String?): List<Course> =
        courses.map { if (it.courseNo == courseNo) it.copy(customCourseName = name) else it }

    /** The detail's title: the user's own name for the course, else its [fullName], else its name. */
    fun detailTitle(course: Course, fullName: String?): String =
        course.customCourseName ?: fullName ?: course.displayName

    /** Weekday (Mon=1 … Sun=7) paired with minutes since midnight. */
    data class DayTime(val weekday: Int, val minuteOfDay: Int)

    /**
     * Read a [DayTime] off a calendar. Monday-first, because that is how
     * course schedules are keyed; `Calendar` is Sunday-first.
     */
    fun dayTimeFrom(calendar: Calendar): DayTime {
        return DayTime(
            weekday = AppConstants.weekdayIndex(calendar.get(Calendar.DAY_OF_WEEK)),
            minuteOfDay = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE),
        )
    }

    /**
     * [DayTime] now, and again at each minute boundary of the app's clock, or when the debug clock
     * is set. Each time [restarts] emits it says the time at once and waits afresh: a phone's
     * deep sleep is not counted by the wait, so the screen restarts it on coming back. The time
     * is the tick's own, so a tick the system ran late still says the right minute.
     */
    fun dayTimes(
        restarts: Flow<*>,
        nowMillis: () -> Long = AppClock::nowMillis,
        isFrozen: () -> Boolean = AppClock::isFrozen,
    ): Flow<DayTime> = TaipeiClock.minuteTicksRestartedBy(restarts, nowMillis, isFrozen).map {
        dayTimeFrom(Calendar.getInstance(TaipeiClock.timeZone).apply { timeInMillis = it.toInstant().toEpochMilli() })
    }

    /**
     * Taipei's day on the app's clock, and again each time it changes, as [dayTimes] ticks and
     * restarts: at midnight, and at a move of the debug clock to another date. A [DayTime] holds
     * no date, so one moved to the same weekday and minute in another term says nothing new;
     * what depends on the date, as the term, reads this.
     */
    fun days(
        restarts: Flow<*>,
        nowMillis: () -> Long = AppClock::nowMillis,
        isFrozen: () -> Boolean = AppClock::isFrozen,
    ): Flow<LocalDate> = TaipeiClock.minuteTicksRestartedBy(restarts, nowMillis, isFrozen).map { it.toLocalDate() }.distinctUntilChanged()

    /**
     * Today's courses in the order they are taught.
     *
     * Sorted by the chronological index of each course's *first* period today
     * rather than by period id, because period ids are not lexicographically
     * ordered — "10" sorts before "2", and the lunch and evening periods are
     * lettered. As iOS does, only the periods with a time count: a course
     * meeting today only in periods the school gave no time (an id this build
     * does not know) is no class today and is left out, and such a period in
     * a course that also has a timed one does not move it.
     */
    fun coursesOn(courses: List<Course>, weekday: Int): List<Course> = courses
        .mapNotNull { course ->
            timedPeriodsInOrder(course.schedule[weekday].orEmpty()).firstOrNull()
                ?.let { course to AppConstants.Periods.chronologicalOrder.indexOf(it) }
        }
        .sortedBy { it.second }
        .map { it.first }

    /** [periods] that have a time, in the order they are taught. */
    private fun timedPeriodsInOrder(periods: List<String>): List<String> =
        periods.filter { it in AppConstants.PeriodTimes.mapping }
            .sortedBy { AppConstants.Periods.chronologicalOrder.indexOf(it) }

    /**
     * The today carousel's courses: [coursesOn] for [today], or none on a
     * quiet day, which hides the carousel as a day without classes does. The
     * timetable is filled weeks before 開學, and no class meets on a holiday
     * the user has not opted back into. By the times the school changed them
     * to: a class moved to the evening comes after the afternoon's (#1060).
     */
    fun todayCourses(courses: List<Course>, today: LocalDate, quietDays: QuietDays, changes: CourseChanges = CourseChanges.EMPTY): List<Course> {
        if (today in quietDays) return emptyList()
        val listed = coursesOn(courses, today.dayOfWeek.value)
        if (listed.none { changes.changes(it.courseNo, today).isNotEmpty() }) return listed
        return listed.sortedBy { course -> ClassTimeline.meetings(listOf(course), today, changes).firstOrNull()?.start ?: LocalTime.MAX }
    }

    /**
     * `09:10 – 12:00` for the tapped day, spanning the course's first to last
     * period on it that has a time, as iOS does: a period the school gave no
     * time is left out of the range rather than hiding it. Null when the course
     * does not meet that day, or meets only in periods with no time.
     */
    fun timeRange(course: Course, weekday: Int): String? =
        course.schedule[weekday]?.let(::timeRange)

    /** `10:20 – 12:10` from the first of [periods] to the last, in the order they are taught, those with a time. */
    fun timeRange(periods: List<String>): String? {
        val timed = timedPeriodsInOrder(periods)
        val first = AppConstants.PeriodTimes.mapping[timed.firstOrNull() ?: return null] ?: return null
        val last = AppConstants.PeriodTimes.mapping[timed.last()] ?: return null
        return TimeRange.text(first.first, last.second)
    }

    /**
     * The run of [course]'s periods on [weekday], consecutive in [order], that [periodId] falls
     * in, or else the first after it: a 衝堂 pick names the cluster's first period, where the
     * course may start later. The grid passes the rows it draws, which leave out a period no
     * course takes, so two blocks either side of it are one cell and open together. As iOS
     * `SDCourse.block`. Null when the course has no such run that day.
     */
    fun block(
        course: Course,
        weekday: Int,
        periodId: String,
        order: List<String> = AppConstants.Periods.chronologicalOrder,
    ): List<String>? {
        val own = course.schedule[weekday].orEmpty().toSet()
        val runs = mutableListOf<MutableList<String>>()
        order.forEachIndexed { index, row ->
            if (row !in own) return@forEachIndexed
            if (index > 0 && order[index - 1] in own && runs.isNotEmpty()) runs.last() += row
            else runs += mutableListOf(row)
        }
        val start = order.indexOf(periodId)
        return runs.firstOrNull { periodId in it }
            ?: runs.firstOrNull { order.indexOf(it.first()) > start }
    }

    /**
     * The course detail's time: the [block] it was opened on, so a course meeting twice a day
     * shows the times of the one tapped; the whole day's without one.
     */
    fun detailTimeRange(course: Course, weekday: Int, block: List<String>?): String? =
        block?.let(::timeRange) ?: timeRange(course, weekday)

    /**
     * The block of [course] on [weekday] a today-carousel card stands for at [minuteOfDay]: the
     * first not yet over (a class is over from its end minute), or the last once all are. A course meeting twice a day shows the
     * afternoon block's times and room once the morning one ends. Null when it does not meet.
     *
     * This keeps its own pass over the timetable rather than reading `ClassTimeline`: it has no
     * date to ask with. A block whose period has no time is never over, so it shows only when the
     * course has no timed block, and never ahead of one: the timeline drops it, as the card does on a
     * changed day. [isFinishedAt] still never calls such a period finished.
     */
    fun carouselBlock(course: Course, weekday: Int, minuteOfDay: Int): List<String>? {
        val runs = contiguousPeriodRuns(course.schedule[weekday].orEmpty())
        val timed = runs.mapNotNull { run ->
            AppConstants.PeriodTimes.mapping[run.last()]?.second?.let(::parseHm)?.let { run to it }
        }
        // A block with no time is not over, but it must not hold the card in front of a timed class.
        if (timed.isEmpty()) return runs.firstOrNull()
        return (timed.firstOrNull { (_, end) -> minuteOfDay < end } ?: timed.last()).first
    }

    /**
     * The classes of [courses] running at [minuteOfDay] on [today] as the school changed them, at
     * most one a course: a cancelled class is not running, and a moved one has its own room and
     * times. A class is over from its end minute (start <= now < end), which `ClassTimeline`
     * holds; [minuteOfDay] is Taipei's, within the day. As iOS `ongoingCourses(at:changes:)`.
     */
    fun ongoingClasses(courses: List<Course>, today: LocalDate, minuteOfDay: Int, changes: CourseChanges): List<ClassSlot> =
        ClassTimeline.ongoing(courses, today.atStartOfDay(TaipeiClock.zone).plusMinutes(minuteOfDay.toLong()).toInstant(), changes)
            .distinctBy { it.course.courseNo }

    /**
     * A today-strip card: the block of the course it stands for, the block as the school changed it
     * when a change touches it, and whether the course's classes today are over.
     */
    data class TodayCard(val periods: List<String>?, val meeting: ClassSlot?, val isFinished: Boolean)

    /**
     * The today-strip card of [course] at [minuteOfDay] on [today]: [carouselBlock] and
     * [isFinishedAt] by the changed times, so a class moved later is not over at its timetable end.
     * The block is merged back whole, as the class table shows it, so a changed day reads
     * `CourseMeetings.meeting` rather than `ClassTimeline`, whose classes are the pieces a
     * cancelled or moved period splits a meeting into.
     */
    fun todayCard(course: Course, today: LocalDate, minuteOfDay: Int, changes: CourseChanges): TodayCard {
        val weekday = today.dayOfWeek.value
        if (changes.changes(course.courseNo, today).isEmpty()) {
            return TodayCard(
                carouselBlock(course, weekday, minuteOfDay),
                null,
                isFinishedAt(course, DayTime(weekday, minuteOfDay)),
            )
        }
        // By their changed starts: a meeting moved to the evening comes after the afternoon's.
        val meetings = contiguousPeriodRuns(course.schedule[weekday].orEmpty())
            .mapNotNull { CourseMeetings.meeting(course, it, today, changes) }
            .sortedBy { it.start }
        val meeting = meetings.firstOrNull { minuteOfDay < minuteOf(it.end) } ?: meetings.lastOrNull()
        return TodayCard(
            meeting?.periods,
            meeting?.takeIf { it.changes.isNotEmpty() },
            meetings.maxOfOrNull { minuteOf(it.end) }?.let { minuteOfDay >= it } ?: false,
        )
    }

    private fun minuteOf(time: LocalTime): Int = time.hour * 60 + time.minute

    /**
     * The room for the tapped slot, narrowing as far as the caller can say.
     *
     * A course legitimately meets in different rooms on different days, so
     * tapping a Wednesday cell must not show Monday's room. With no weekday
     * the best available answer is the de-duplicated union across the week;
     * with a weekday but no period, the day's room.
     */
    fun classroom(course: Course, weekday: Int?, periodId: String?): String = when {
        weekday == null -> Course.dedupRooms(course.classroom)
        periodId == null -> course.classroom(weekday)
        else -> course.classroom(weekday, periodId)
    }

    /**
     * True once the course's last period today has ended, from its end minute.
     *
     * False whenever that cannot be established — the course does not meet
     * today, or none of its periods today has a time; a period with no time
     * is not the last one. Used to grey out finished
     * classes, so guessing "finished" would hide a class that is still on.
     * Timetable only, with no date to read `ClassTimeline` with, and it reads
     * the last period, not the changed end; [todayCard] covers a changed day.
     */
    fun isFinishedAt(course: Course, dayTime: DayTime): Boolean {
        val lastPeriodId = timedPeriodsInOrder(course.schedule[dayTime.weekday].orEmpty()).lastOrNull() ?: return false
        val endMinutes = parseHm(
            AppConstants.PeriodTimes.mapping[lastPeriodId]?.second ?: return false
        ) ?: return false
        return dayTime.minuteOfDay >= endMinutes
    }
}
