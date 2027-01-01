package org.ntust.app.tigerduck.shared.time

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Every date and time on a screen, as iOS `DateText` and `Date+Formatting`: slashes, a 24-hour
 * clock and Western digits in every language, in Taipei time. What a screen reader says of a date
 * is its words instead, `SpokenDates` in the app.
 */
object DateText {
    private val TIME = pattern("HH:mm")
    private val DAY = pattern("M/d")
    private val FULL_DATE = pattern("uuuu/MM/dd")
    private val MONTH = pattern("uuuu/MM")

    /** `20:03`. */
    fun time(at: Instant): String = TIME.format(taipei(at))

    /** `1/2`. */
    fun day(day: LocalDate): String = DAY.format(day)

    /** `2026/01/02`, for a lasting fact or a page about one thing. */
    fun fullDate(day: LocalDate): String = FULL_DATE.format(day)

    /** `2026/01`. */
    fun month(month: YearMonth): String = MONTH.format(month)

    /** `1/2`, and `2025/01/02` in a year other than [today]'s. */
    fun shortDate(day: LocalDate, today: LocalDate): String = if (day.year == today.year) day(day) else fullDate(day)

    /** A list's date: the time today, else [shortDate]. */
    fun listDate(at: Instant, now: Instant): String {
        val day = taipei(at).toLocalDate()
        val today = taipei(now).toLocalDate()
        return if (day == today) time(at) else shortDate(day, today)
    }

    /** `1/2 20:03`, with the year in a year other than [now]'s. */
    fun dateTime(at: Instant, now: Instant): String =
        "${shortDate(taipei(at).toLocalDate(), taipei(now).toLocalDate())} ${time(at)}"

    /** `2026/01/02 20:03`. */
    fun fullDateTime(at: Instant): String = "${fullDate(taipei(at).toLocalDate())} ${time(at)}"

    /** `1/2 (Fri)`, or a single character for the weekday in a language where no two days share it: `1/2 (五)`. */
    fun dayWeekday(day: LocalDate, locale: Locale): String {
        val narrow = DayOfWeek.entries.map { it.getDisplayName(TextStyle.NARROW_STANDALONE, locale) }
        val style = if (narrow.toSet().size == narrow.size) TextStyle.NARROW_STANDALONE else TextStyle.SHORT_STANDALONE
        return "${day(day)} (${day.dayOfWeek.getDisplayName(style, locale)})"
    }

    private fun taipei(at: Instant): LocalDateTime = LocalDateTime.ofInstant(at, TaipeiClock.zone)

    private fun pattern(pattern: String): DateTimeFormatter = DateTimeFormatter.ofPattern(pattern, Locale.ROOT)
}
