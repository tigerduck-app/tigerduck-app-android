// Parts of the timetable grid that stand apart from its cells: the weekday header, the period
// labels, the empty slots and the current-time line. TimetableGrid places them.

package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.TimetablePeriod
import org.ntust.app.tigerduck.ui.screen.emptyclassroom.ShrinkingText
import org.ntust.app.tigerduck.util.replaceIosArg

/** The period column's labels, one row each. */
@Composable
internal fun ClassTablePeriodLabels(periods: List<TimetablePeriod>, periodColWidth: Dp, cellHeight: Dp) {
    periods.forEachIndexed { periodIndex, period ->
        ClassTablePeriodLabel(
            period = period,
            cellHeight = cellHeight,
            modifier = Modifier
                .width(periodColWidth)
                .absoluteOffset(x = 0.dp, y = cellHeight * periodIndex),
        )
    }
}

/**
 * An empty slot wherever [roles], by day column of [weekdays] and row, has no course, faded on a
 * holiday of [week]; see [holidayFade].
 */
@Composable
internal fun ClassTableEmptySlots(
    roles: List<List<CellRole>>,
    periodColWidth: Dp,
    dayColWidth: Dp,
    cellHeight: Dp,
    weekdays: List<Int>,
    week: ClassTableWeek?,
) {
    roles.forEachIndexed { dayIndex, day ->
        day.forEachIndexed { periodIndex, role ->
            if (role is CellRole.Empty) {
                ClassTableEmptySlot(
                    modifier = Modifier
                        .width(dayColWidth)
                        .height(cellHeight)
                        .absoluteOffset(x = periodColWidth + dayColWidth * dayIndex, y = cellHeight * periodIndex)
                        .holidayFade(week != null && weekdays[dayIndex] in week.holidays, role)
                )
            }
        }
    }
}

/**
 * The weekday labels over the grid's day columns, [dayLabels] indexed by weekday. Placed the way
 * the cells are, at absolute offsets from the left: a `Row` mirrors in a right-to-left language,
 * and put each label over another day's courses.
 */
@Composable
internal fun ClassTableWeekdayHeader(
    weekdays: List<Int>,
    dayLabels: List<String>,
    periodColWidth: Dp,
    dayColWidth: Dp,
    /** Today's weekday in a week from today, whose label alone takes the accent; null for a plain timetable, whose labels all stay secondary, as iOS's. */
    today: Int? = null,
    /** The term's week, over the period column; null for none. */
    week: Int? = null,
    /** The weekdays on a holiday, whose labels fade grey, today's too; see [ClassTableWeek.holidays]. */
    holidays: Set<Int> = emptySet(),
) {
    val style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = AbsoluteAlignment.TopLeft) {
        if (week != null) ClassTableWeekLabel(week, periodColWidth, style)
        weekdays.forEachIndexed { dayIndex, day ->
            Box(
                modifier = Modifier
                    .width(dayColWidth)
                    .absoluteOffset(x = periodColWidth + dayColWidth * dayIndex),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = dayLabels.getOrElse(day) { "$day" },
                    style = style,
                    color = when {
                        // As iOS: a holiday's label fades even on today.
                        day in holidays -> MaterialTheme.colorScheme.onSurfaceVariant.let { it.copy(alpha = it.alpha * TimetableFade.HOLIDAY) }
                        day == today -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

/**
 * The term's week, such as W8, centered over the period column at the weekday names' size, shrunk
 * to fit a narrow column, and read as a week. As iOS `TimetableHeaderRow`.
 */
@Composable
private fun ClassTableWeekLabel(week: Int, periodColWidth: Dp, style: TextStyle) {
    val description = stringResource(R.string.a11y_class_table_week).replaceIosArg(1, week.toLong())
    Box(modifier = Modifier.width(periodColWidth), contentAlignment = Alignment.Center) {
        ShrinkingText(
            text = "W$week",
            style = style.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
            minScale = 0.35f,
            modifier = Modifier.semantics { contentDescription = description },
        )
    }
}

/**
 * The current-time line over the day columns, with a dot at its leading end, as on iOS: inside a
 * period by the share of it gone, at the top of the next between two; none before the first or
 * after the last.
 */
@Composable
internal fun ClassTableNowLine(
    minute: Int,
    periods: List<org.ntust.app.tigerduck.data.model.TimetablePeriod>,
    cellHeight: Dp,
    x: Dp,
    width: Dp,
) {
    val ranges = periods.map { minuteOf(it.startTime)..minuteOf(it.endTime) }
    val offset = ClassTableThisWeek.nowLineOffset(minute, ranges, cellHeight.value, cellHeight.value) ?: return
    val color = MaterialTheme.colorScheme.primary
    val dot = 7.dp
    val line = 1.5.dp
    Box(
        modifier = Modifier
            .absoluteOffset(x = x - dot / 2, y = offset.dp - dot / 2)
            .width(width + dot / 2)
            .height(dot)
            .testTag(NOW_LINE_TAG)
            .clearAndSetSemantics {},
    ) {
        Box(
            Modifier
                .absoluteOffset(y = (dot - line) / 2)
                .fillMaxWidth()
                .height(line)
                .background(color),
        )
        Box(Modifier.size(dot).background(color, CircleShape))
    }
}

private fun minuteOf(hm: String): Int = hm.split(":").let { (h, m) -> h.toInt() * 60 + m.toInt() }

