package org.ntust.app.tigerduck.emptyclassroom

import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.shared.time.TimeRange
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Period and day math for the finder: the 14 periods by index (0 is period 1, 13 is D), and
 * which day and period it opens on.
 */
object EmptyClassroomSchedule {
    val periodIds: List<String> = AppConstants.Periods.chronologicalOrder

    /** Today and the 13 days after it. */
    const val DAY_COUNT = 14

    /** Each period's start and end, in minutes after midnight. */
    private val periodMinutes: List<Pair<Int, Int>> = periodIds.map { id ->
        val (start, end) = AppConstants.PeriodTimes.mapping.getValue(id)
        minutes(start) to minutes(end)
    }

    fun timeRange(period: Int): Pair<String, String>? =
        periodIds.getOrNull(period)?.let { AppConstants.PeriodTimes.mapping[it] }

    fun startTime(period: Int): String = timeRange(period)?.first.orEmpty()

    fun endTime(period: Int): String = timeRange(period)?.second.orEmpty()

    /** "08:10–09:00". */
    fun timeRangeText(period: Int): String =
        timeRange(period)?.let { TimeRange.text(it.first, it.second) }.orEmpty()

    fun periodIndex(periodId: String): Int? = periodIds.indexOf(periodId).takeIf { it >= 0 }

    /** The periods the span from [start] to [end] overlaps, by index. As iOS `EmptyClassroomSchedule.periods(from:to:)`. */
    fun periods(start: LocalTime, end: LocalTime): List<Int> {
        val from = start.hour * 60 + start.minute
        val to = end.hour * 60 + end.minute
        return periodMinutes.indices.filter { periodMinutes[it].first < to && periodMinutes[it].second > from }
    }

    /** The period in progress at [time], or during a break the next one; null after the last. */
    fun upcomingPeriod(time: LocalDateTime): Int? {
        val minute = time.hour * 60 + time.minute
        return periodMinutes.indexOfFirst { it.second > minute }.takeIf { it >= 0 }
    }

    /** How many of the day's periods have ended at [time]. */
    fun endedPeriods(time: LocalDateTime): Int {
        val minute = time.hour * 60 + time.minute
        return periodMinutes.count { it.second <= minute }
    }

    /**
     * The day and period the finder opens on: the current period, or the next one during a break;
     * after the last period and at a weekend, the first period of the next weekday within [horizon]
     * days.
     */
    fun opening(now: LocalDateTime, horizon: Int): Pair<LocalDate, Int> {
        val today = now.toLocalDate()
        val upcoming = upcomingPeriod(now)
        if (!isWeekend(today) && upcoming != null) return today to upcoming
        nextWeekday(today, horizon)?.let { return it to 0 }
        return today to (upcoming ?: 0)
    }

    fun nextWeekday(after: LocalDate, horizon: Int): LocalDate? =
        (1..horizon).asSequence().map { after.plusDays(it.toLong()) }.firstOrNull { !isWeekend(it) }

    /**
     * The booking system shows no rooms at a weekend, and the weekly timetable on every other day,
     * holidays and breaks included: a room it shows free is free then, and one it shows taken may be
     * free too (tigerduck-app#478).
     */
    fun isWeekend(day: LocalDate): Boolean =
        day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY

    private fun minutes(time: String): Int {
        val (hours, minutes) = time.split(":").map(String::toInt)
        return hours * 60 + minutes
    }
}
