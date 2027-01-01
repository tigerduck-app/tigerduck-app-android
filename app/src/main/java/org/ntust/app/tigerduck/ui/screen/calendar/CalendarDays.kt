package org.ntust.app.tigerduck.ui.screen.calendar

import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.data.model.CalendarEvent
import org.ntust.app.tigerduck.data.model.EventSource
import org.ntust.app.tigerduck.util.replaceIosArg
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import java.util.Locale

/** The day [this] falls on in Taipei, the zone every calendar day is read in. */
internal fun Date.taipeiDate(): LocalDate = toInstant().atZone(AppConstants.TAIPEI_ZONE).toLocalDate()

/**
 * [events] filed under their Taipei date, so the month grid reads a cell's
 * events by key. Each cell used to scan every event, building two
 * `Calendar`s per event, on every recomposition of every pager page.
 */
internal fun groupByTaipeiDay(events: List<CalendarEvent>): Map<LocalDate, List<CalendarEvent>> =
    events.groupBy { it.date.taipeiDate() }

/** Dots one month cell can show before they run out of room. */
private const val MAX_DOTS = 3

/**
 * The sources a day's dots show, one dot per source: Moodle, school and exam
 * first, then holidays and term boundaries, at most [MAX_DOTS]. The order of
 * the iPhone's month view, which is also [EventSource]'s declaration order.
 */
internal fun dotSources(events: List<CalendarEvent>): List<EventSource> =
    events.map { it.source }.distinct().sorted().take(MAX_DOTS)

/**
 * What TalkBack reads for a day cell: [template] (`a11y_calendar_day`, "%1$@, %2$lld events")
 * filled with [date] in [locale]'s full form and [eventCount], as the iPhone labels the cell.
 * The full date because the cell shows only its number; the count because the dots are
 * colour alone.
 */
internal fun dayCellDescription(template: String, date: LocalDate, eventCount: Int, locale: Locale): String =
    template
        .replaceIosArg(1, DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale).format(date))
        .replaceIosArg(2, eventCount.toLong())
