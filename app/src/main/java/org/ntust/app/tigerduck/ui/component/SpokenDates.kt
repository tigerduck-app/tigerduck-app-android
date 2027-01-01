package org.ntust.app.tigerduck.ui.component

import android.text.format.DateFormat
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import org.ntust.app.tigerduck.shared.time.DateText
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAccessor
import java.util.Locale

/**
 * What TalkBack says for a date [DateText] draws, as it would read the slashes out: the same parts
 * in words, in the locale's own order, as iOS `Date+Formatting`'s spoken strings.
 */
internal object SpokenDates {
    /** "January 2, 2026". */
    fun date(day: LocalDate, locale: Locale): String = words(day, "yMMMMd", locale)

    /** "Friday, January 2". */
    fun day(day: LocalDate, locale: Locale): String = words(day, "EEEEMMMMd", locale)

    /** "January 2026". */
    fun month(month: YearMonth, locale: Locale): String = words(month, "yMMMM", locale)

    /** [DateText.shortDate]: "January 2", with the year in another one. */
    fun shortDate(day: LocalDate, today: LocalDate, locale: Locale): String =
        if (day.year == today.year) words(day, "MMMMd", locale) else date(day, locale)

    /** [DateText.listDate]: the time today, else [shortDate]. */
    fun listDate(at: Instant, now: Instant, locale: Locale): String {
        val day = taipeiDay(at)
        val today = taipeiDay(now)
        return if (day == today) DateText.time(at) else shortDate(day, today, locale)
    }

    /** [DateText.dateTime]. */
    fun dateTime(at: Instant, now: Instant, locale: Locale): String =
        "${shortDate(taipeiDay(at), taipeiDay(now), locale)} ${DateText.time(at)}"

    /** [DateText.fullDateTime]. */
    fun fullDateTime(at: Instant, locale: Locale): String = "${date(taipeiDay(at), locale)} ${DateText.time(at)}"

    private fun taipeiDay(at: Instant): LocalDate = at.atZone(TaipeiClock.zone).toLocalDate()

    private fun words(date: TemporalAccessor, skeleton: String, locale: Locale): String =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(date)
}

/** Read as [words] instead of the text drawn, alone or within a row read as one. */
internal fun Modifier.spokenAs(words: String): Modifier = clearAndSetSemantics { text = AnnotatedString(words) }
