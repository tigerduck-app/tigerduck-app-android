package org.ntust.app.tigerduck.wear.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.NextClassResult
import org.ntust.app.tigerduck.shared.WatchClassChange
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.wear.R
import org.ntust.app.tigerduck.wear.data.WatchSnapshot
import org.ntust.app.tigerduck.wear.ui.theme.LocalScreenPadding
import org.ntust.app.tigerduck.wear.ui.theme.WatchCardStyle
import org.ntust.app.tigerduck.wear.ui.theme.courseCardColors
import org.ntust.app.tigerduck.wear.ui.theme.wearCourseColor
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@Composable
fun NowNextScreen(snapshot: WatchSnapshot) {
    val pad = LocalScreenPadding.current
    val listState = rememberScalingLazyListState()
    ScreenScaffold(scrollState = listState) {
        if (snapshot.syncedAtMs == null) {
            EmptyStateMessage(
                text = stringResource(R.string.watch_open_phone_to_sync),
                openPhoneOnTap = true
            )
            return@ScreenScaffold
        }
        if (snapshot.courses.isEmpty()) {
            EmptyStateMessage(
                text = if (snapshot.loggedIn) stringResource(R.string.watch_no_courses_synced)
                else stringResource(R.string.watch_open_phone_to_sync)
            )
            return@ScreenScaffold
        }

        val (today, minuteOfDay) = currentTaipeiTick()
        val result = snapshot.nextClass(today, minuteOfDay)
        val cardStyle = WatchCardStyle.fromVisualPreset(snapshot.visualPreset)

        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = pad),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item { ListHeader { Text(stringResource(pageTitleRes(result))) } }
            when (result) {
                is NextClassResult.Ongoing -> {
                    item {
                        ClassCard(
                            course = result.course, startMinute = result.startMinute, endMinute = result.endMinute,
                            classroom = result.classroom, change = result.change, style = cardStyle, countdownOn = today,
                        )
                    }
                    result.nextToday?.let { next ->
                        item { NextCard(next, cardStyle, caption = stringResource(nextHeadlineRes(daysAhead = 0, next.weekday))) }
                    }
                }

                is NextClassResult.NextToday -> item { NextCard(result, cardStyle) }

                is NextClassResult.NextFuture -> item {
                    ClassCard(
                        course = result.course, startMinute = result.startMinute, endMinute = result.endMinute,
                        classroom = result.classroom, change = result.change, style = cardStyle,
                    )
                }

                NextClassResult.Empty -> item {
                    Text(stringResource(R.string.watch_no_upcoming_classes))
                }
            }
            item { StaleBanner(snapshot.syncedAtMs) }
        }
    }
}

/** The page's title says what its first card is, as the iPhone's: the class on now, else when the next one is. */
@StringRes
internal fun pageTitleRes(result: NextClassResult): Int = when (result) {
    is NextClassResult.Ongoing -> R.string.watch_now
    is NextClassResult.NextToday -> nextHeadlineRes(daysAhead = 0, result.weekday)
    is NextClassResult.NextFuture -> nextHeadlineRes(result.daysAhead, result.weekday)
    NextClassResult.Empty -> R.string.watch_now_next_title
}

/** A class next today: alone, as the title says, or under the one going on with its [caption]. */
@Composable
private fun NextCard(next: NextClassResult.NextToday, style: WatchCardStyle, caption: String? = null) = ClassCard(
    course = next.course, startMinute = next.startMinute, endMinute = next.endMinute, classroom = next.classroom, change = next.change,
    style = style, caption = caption,
)

/**
 * A class on Now & Next, as the iPhone's `ClassCard`. One to come is led by where to go: its
 * [caption] when the page's title is about another, its room, its name and its range. The class
 * going on [countdownOn] that day is led by its name, and ends with its progress and the time left
 * ([ClassCountdown]). One with no room goes by its name. What the school changed of its times or
 * room is marked in the card's change ink.
 */
@Composable
internal fun ClassCard(
    course: Course,
    startMinute: Int,
    endMinute: Int,
    /** The room of the block the card is about, not every room of the course that day. */
    classroom: String,
    change: WatchClassChange?,
    style: WatchCardStyle,
    caption: String? = null,
    countdownOn: LocalDate? = null,
) {
    val colors = courseCardColors(style, wearCourseColor(course), tintAlpha = 0.22f, muted = false)
    val room = roomLine(classroom, moved = change?.room != null, courseInk = colors.emphasis, changeInk = colors.changeInk)
    val isOn = countdownOn != null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.fill)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (caption != null) Text(caption, color = colors.secondaryText, style = MaterialTheme.typography.labelSmall)
        if (!isOn && room != null) CardRoom(room, MaterialTheme.typography.titleLarge)
        Text(
            text = course.displayName,
            color = colors.text,
            style = if (isOn || room == null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            maxLines = if (room == null) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (isOn && room != null) CardRoom(room, MaterialTheme.typography.titleMedium)
        RangeText(startMinute, endMinute, color = if (change?.start != null || change?.end != null) colors.changeInk else colors.secondaryText)
        if (countdownOn != null) {
            val dayStart = countdownOn.atStartOfDay(TaipeiClock.zone).toInstant().toEpochMilli()
            ClassCountdown(
                startMs = dayStart + TimeUnit.MINUTES.toMillis(startMinute.toLong()),
                endMs = dayStart + TimeUnit.MINUTES.toMillis(endMinute.toLong()),
                colors = ProgressIndicatorDefaults.colors(indicatorColor = colors.progress, trackColor = colors.progressTrack),
                textColor = colors.text,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
        }
    }
}

/** A card's [room], on a second line before it is cut: it is where to go. */
@Composable
private fun CardRoom(room: AnnotatedString, style: TextStyle) =
    Text(room, style = style, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)

/** A class's times, read as words by a screen reader. */
@Composable
private fun RangeText(startMinute: Int, endMinute: Int, color: Color) {
    val spoken = spokenRange(LocalContext.current, startMinute, endMinute)
    Text(
        text = rangeText(startMinute, endMinute),
        modifier = Modifier.semantics { contentDescription = spoken },
        color = color,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun StaleBanner(syncedAtMs: Long) {
    val now = AppClock.nowMillis()
    val ageMs = now - syncedAtMs
    if (ageMs < TimeUnit.HOURS.toMillis(6)) return
    val pretty = if (ageMs < TimeUnit.DAYS.toMillis(1)) {
        stringResource(
            R.string.watch_relative_hours_ago_short,
            TimeUnit.MILLISECONDS.toHours(ageMs).toInt(),
        )
    } else {
        stringResource(
            R.string.watch_relative_days_ago_short,
            TimeUnit.MILLISECONDS.toDays(ageMs).toInt(),
        )
    }
    Text(
        text = stringResource(R.string.watch_last_synced_relative, pretty),
        color = Color.Gray,
    )
}
