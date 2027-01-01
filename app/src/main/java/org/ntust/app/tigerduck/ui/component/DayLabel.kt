package org.ntust.app.tigerduck.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.shared.time.DateText
import java.time.LocalDate

/**
 * [day] with its weekday, led by today's or tomorrow's name: `Today 10/14 (Wed)`. What TalkBack
 * says for it when [spoken]. As iOS `dayLabel`.
 */
@Composable
internal fun dayLabel(day: LocalDate, today: LocalDate, spoken: Boolean = false): String {
    val locale = LocalConfiguration.current.locales[0]
    val date = if (spoken) SpokenDates.day(day, locale) else DateText.dayWeekday(day, locale)
    return when (day) {
        today -> "${stringResource(R.string.calendar_today)} $date"
        today.plusDays(1) -> "${stringResource(R.string.widget_tomorrow)} $date"
        else -> date
    }
}
