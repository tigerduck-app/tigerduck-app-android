package org.ntust.app.tigerduck.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import org.ntust.app.tigerduck.shared.TodayClassEntry
import org.ntust.app.tigerduck.shared.TodayClassStatus
import org.ntust.app.tigerduck.wear.R
import org.ntust.app.tigerduck.wear.data.WatchSnapshot
import org.ntust.app.tigerduck.wear.ui.theme.LocalScreenPadding
import org.ntust.app.tigerduck.wear.ui.theme.WatchCardStyle
import org.ntust.app.tigerduck.wear.ui.theme.courseCardColors
import org.ntust.app.tigerduck.wear.ui.theme.wearCourseColor

@Composable
fun TodayScreen(
    snapshot: WatchSnapshot,
    onRowClick: (String) -> Unit,
) {
    val pad = LocalScreenPadding.current
    // Tick once a minute so a class transitioning to Ended (and losing its
    // Ongoing highlight) refreshes without the user navigating away.
    val (today, minuteOfDay) = currentTaipeiTick()
    val entries = snapshot.todaysClasses(today, minuteOfDay)
    val cardStyle = WatchCardStyle.fromVisualPreset(snapshot.visualPreset)
    val listState = rememberScalingLazyListState()

    ScreenScaffold(scrollState = listState) {
        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = pad),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                ListHeader { Text(stringResource(R.string.watch_today)) }
            }
            if (entries.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.widget_no_classes_today),
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            } else {
                items(entries, key = { it.course.courseNo + it.firstPeriodId }) { entry ->
                    TodayRow(entry = entry, style = cardStyle, onClick = { onRowClick(entry.course.courseNo) })
                }
            }
        }
    }
}

@Composable
private fun TodayRow(entry: TodayClassEntry, style: WatchCardStyle, onClick: () -> Unit) {
    val courseColor = wearCourseColor(entry.course)
    val ended = entry.status == TodayClassStatus.Ended
    // A TAT row that's over steps back with a paler pastel instead, its text still dark.
    val baseAlpha = if (ended && style == WatchCardStyle.Tint) 0.4f else 1f
    // iOS WatchVisualStylePolicy (TigerDuck preset) tints every row's
    // background with the course's own color so back-to-back rows stay
    // distinguishable; the ongoing row simply lifts the alpha to mark it
    // active, instead of swapping in a single shared accent.
    val bgAlpha = when (entry.status) {
        TodayClassStatus.Ongoing -> 0.22f
        TodayClassStatus.Upcoming -> 0.12f
        TodayClassStatus.Ended -> 0.08f
    }
    val colors = courseCardColors(style, courseColor, tintAlpha = bgAlpha, muted = ended)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.fill)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .alpha(baseAlpha),
    ) {
        if (entry.status == TodayClassStatus.Ongoing) {
            Spacer(
                Modifier
                    .width(3.dp)
                    .height(28.dp)
                    .background(colors.emphasis)
            )
            Spacer(Modifier.width(6.dp))
        }
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(text = entry.course.displayName, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                color = colors.secondaryText,
                text = todayLine(entry.classroom, entry.startMinute, entry.endMinute),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A Today row's line under the name: the class's [classroom], then its range, "TR-313 · 10:20–12:10"; the range alone with no room. */
internal fun todayLine(classroom: String, startMinute: Int, endMinute: Int): String =
    dotLine(classroom, rangeText(startMinute, endMinute))
