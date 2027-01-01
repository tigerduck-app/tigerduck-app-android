package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem
import org.ntust.app.tigerduck.data.moodle.MoodleGrades
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.DateText
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean

/** The course line's color, the date's, and an ignored row's title's. */
@Composable
private fun secondaryTextColor(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)

/**
 * The font scale, the app's own text size included, from which a row stacks:
 * beside the title, the due time squeezes it to a few letters a line, so it
 * goes under it, as iOS does at its accessibility text sizes.
 */
internal const val STACKED_ROW_FONT_SCALE = 1.5f

/**
 * A Home assignment row (tigerduck-app-android#930): its title and course, and its time, with a
 * ribbon in its corner that says its state ([AssignmentRowState]), as no word does. [isIgnored] is
 * the assignment's own mark, [isCourseIgnored] its course's ignore. One [isGraded] has a star on
 * its ribbon, and [shownGrade] beside its date when there is one. A long press is [onLongClick]'s, which Home opens the row's menu on.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AssignmentItem(
    assignment: Assignment,
    modifier: Modifier = Modifier,
    course: Course? = null,
    isIgnored: Boolean = false,
    isCourseIgnored: Boolean = false,
    isGraded: Boolean = false,
    shownGrade: MoodleGradeItem? = null,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val courseColor = TigerDuckTheme.courseColorVibrant(assignment.courseNo).let {
        LocalVisualStylePolicy.current.courseAccentColor(it, tint = it)
    }
    // Re-evaluates the state and the time as the clock, the debug one included, moves on;
    // they would otherwise stay as they were when this row first composed.
    val now = rememberRowNow(assignment)
    val state = remember(assignment, isIgnored, isCourseIgnored, now) {
        AssignmentRowState.of(assignment, isIgnored, isCourseIgnored, now)
    }
    val stacked = LocalDensity.current.fontScale >= STACKED_ROW_FONT_SCALE
    val time = rowTime(assignment, state, now, isGraded, shownGrade)
    // What TalkBack says a long press does: the row's menu.
    val longPressLabel = onLongClick?.let { stringResource(R.string.action_more_actions) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .assignmentRibbon(AssignmentRibbon.of(state, isGraded), isDark = TigerDuckTheme.isDarkMode)
            // Without a tap the row still reads to TalkBack as one element,
            // as the click merges it, so the actions a caller puts on
            // [modifier] stay with its text.
            .then(
                if (onClick != null) {
                    Modifier.combinedClickable(onLongClickLabel = longPressLabel, onLongClick = onLongClick, onClick = onClick)
                } else {
                    Modifier.semantics(mergeDescendants = true) {}
                }
            )
            .padding(horizontal = 16.dp, vertical = 8.dp)
            // As tall as its texts, so the bar can span them.
            .then(if (stacked) Modifier.height(IntrinsicSize.Min) else Modifier),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .then(if (stacked) Modifier.fillMaxHeight() else Modifier.height(40.dp))
                .background(courseColor)
        )

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            if (stacked) {
                RowTitle(assignment, state, stacked = true)
                RowCourseLine(assignment, course, stacked = true)
                Spacer(Modifier.height(4.dp))
                StackedTimes(time)
            } else {
                LineTimes(
                    time,
                    title = { RowTitle(assignment, state, stacked = false, it) },
                    courseLine = { RowCourseLine(assignment, course, stacked = false, it) },
                )
            }
        }
    }
}

/** The row's title: two lines at most, as iOS's, but at the largest text sizes ([stacked]). */
@Composable
private fun RowTitle(assignment: Assignment, state: AssignmentRowState, stacked: Boolean, modifier: Modifier = Modifier) = Text(
    text = assignment.title,
    modifier = modifier,
    style = MaterialTheme.typography.bodyMedium,
    color = if (state.isIgnored) secondaryTextColor() else MaterialTheme.colorScheme.onSurface,
    overflow = TextOverflow.Ellipsis,
    maxLines = if (stacked) Int.MAX_VALUE else 2,
)

/** The row's course: one line, as iOS's, but at the largest text sizes ([stacked]). */
@Composable
private fun RowCourseLine(assignment: Assignment, course: Course?, stacked: Boolean, modifier: Modifier = Modifier) = Text(
    text = assignmentCourseName(assignment, course),
    modifier = modifier,
    style = MaterialTheme.typography.labelSmall,
    color = secondaryTextColor(),
    overflow = TextOverflow.Ellipsis,
    maxLines = if (stacked) Int.MAX_VALUE else 1,
)

/**
 * The row's time ([DueLabel]) as drawn: [left], how long until it over when it is, none once it is
 * past; [at], when it was or is, or a dash; and the [score] with its color. TalkBack reads [spoken]
 * as iOS's VoiceOver does: the times without the dash, the state in words ([spokenWords]), the score.
 */
private class RowTime(val left: String?, val at: String, val score: String?, val scoreColor: Color, val spoken: String) {
    val hasLongScore: Boolean get() = (score?.length ?: 0) > LONGEST_SCORE_BESIDE_DATE
}

/** As "92.5 / 100" and a little more. */
private const val LONGEST_SCORE_BESIDE_DATE = 12

@Composable
private fun rowTime(assignment: Assignment, state: AssignmentRowState, now: Date, isGraded: Boolean, grade: MoodleGradeItem?): RowTime {
    val label = DueLabel.of(assignment, now)
    val at = when (label) {
        is DueLabel.Upcoming -> label.at.toInstant()
        is DueLabel.At -> label.at.toInstant()
        DueLabel.None -> null
    }
    val left = (label as? DueLabel.Upcoming)?.let { formatRelative(it.relative) }
    val locale = LocalConfiguration.current.locales[0]
    val times = listOfNotNull(left, at?.let { SpokenDates.dateTime(it, now.toInstant(), locale) })
    val words = state.spokenWords(assignment, now, isGraded).map { stringResource(it) }
    return RowTime(
        left = left,
        at = at?.let { DateText.dateTime(it, now.toInstant()) } ?: NO_DUE_DATE,
        score = grade?.let(MoodleGrades::shownGrade),
        scoreColor = scoreColor(state, TigerDuckTheme.isDarkMode),
        spoken = (times + words + listOfNotNull(grade?.let { spokenGrade(it) }?.ifEmpty { null })).joinToString(", "),
    )
}

/** A score's color, as iOS's: its state's, legible as text, green where that says nothing of a hand-in. */
private fun scoreColor(state: AssignmentRowState, isDark: Boolean): Color = when (state) {
    AssignmentRowState.SUBMITTED_LATE -> if (isDark) Color(0xFFE67E22) else Color(0xFF9C4900)
    AssignmentRowState.OVERDUE, AssignmentRowState.CLOSED -> if (isDark) Color(0xFFFF7A72) else Color(0xFFD70015)
    else -> if (isDark) Color(0xFF2ECC71) else Color(0xFF196F3D)
}

/** "95, out of 100" for a number, the grade alone otherwise. */
@Composable
internal fun spokenGrade(item: MoodleGradeItem): String {
    val grade = MoodleGrades.shownGrade(item) ?: return ""
    val max = MoodleGrades.maxText(item) ?: return grade
    return "$grade, " + stringResource(R.string.course_moodle_grade_out_of, max)
}

@Composable
private fun TimeText(text: String, color: Color, maxLines: Int = 1) =
    Text(text, style = MaterialTheme.typography.labelSmall, color = color, maxLines = maxLines, softWrap = maxLines > 1)

@Composable
private fun ScoreText(time: RowTime, maxLines: Int = 1) {
    val score = time.score ?: return
    Text(
        text = score,
        modifier = Modifier.border(1.dp, time.scoreColor, CircleShape).padding(horizontal = 6.dp),
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
        color = time.scoreColor,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun Modifier.speaking(time: RowTime) = clearAndSetSemantics { if (time.spoken.isNotEmpty()) text = AnnotatedString(time.spoken) }

/** The times and the score under the title and course, at the largest text sizes. */
@Composable
private fun StackedTimes(time: RowTime) {
    Column(Modifier.speaking(time), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        time.left?.let { TimeText(it, MaterialTheme.colorScheme.onSurface, Int.MAX_VALUE) }
        TimeText(time.at, secondaryTextColor(), Int.MAX_VALUE)
        ScoreText(time, Int.MAX_VALUE)
    }
}

/**
 * The title's line with the time left at its end, centered on the title, and the course's line with
 * the score and the date at its end, on its baseline, in its color, as iOS's. TalkBack reads the
 * title, the course, then [time]'s words.
 */
@Composable
private fun LineTimes(
    time: RowTime,
    title: @Composable (Modifier) -> Unit,
    courseLine: @Composable (Modifier) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        title(Modifier.weight(1f))
        time.left?.let {
            Spacer(Modifier.width(8.dp))
            Box(Modifier.clearAndSetSemantics {}) { TimeText(it, MaterialTheme.colorScheme.onSurface) }
        }
    }
    Row {
        courseLine(Modifier.weight(1f).alignByBaseline())
        Spacer(Modifier.width(8.dp))
        Row(Modifier.alignByBaseline().speaking(time), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!time.hasLongScore) Box(Modifier.alignByBaseline()) { ScoreText(time) }
            Box(Modifier.alignByBaseline()) { TimeText(time.at, secondaryTextColor()) }
        }
    }
    // A scale's words would leave the course's name no room: they take a line of their own.
    if (time.hasLongScore) {
        Box(Modifier.fillMaxWidth().padding(top = 2.dp).clearAndSetSemantics {}, contentAlignment = Alignment.CenterEnd) { ScoreText(time, maxLines = 2) }
    }
}

/**
 * The course an assignment is of, by its name alone, as iOS's `displayCourseName(matching:)`
 * (tigerduck-app 532781f7): the class table's name for it, the user's rename included, else the
 * cached [Assignment.courseName] while the roster has not loaded. Beneath a row's title, and at
 * the head of the assignment's page.
 */
internal fun assignmentCourseName(assignment: Assignment, course: Course?): String =
    course?.takeIf { it.courseNo == assignment.courseNo }?.displayName ?: assignment.courseName

/**
 * Bridges [AppClock] into Compose. The returned state advances each time [AppClock.setOverride] is
 * called, at every minute boundary of the app's clock, and when the app comes back to the front, so
 * any composable that keys on it recomputes against a fresh "now". Without the periodic tick a row
 * that composed at "in 5 minutes" would stay frozen at that label until something else triggered a
 * recomposition. The state is a counter, not the time, so a tick that lands on the same time
 * still changes it.
 *
 * The wait for the next boundary does not count the time a phone spends in deep sleep, so a return
 * to the front starts the ticks afresh (as Home's do) and the labels are right at once instead of
 * up to a minute late. A composable's `produceState` restarts when it leaves and enters
 * composition, not on resume, hence the restarts here.
 */
@Composable
internal fun rememberAppClockVersion(): State<Long> {
    val resumes = remember { MutableStateFlow(0) }
    // The first resume is the one composition starts under, and the ticks below already start then.
    val firstResume = remember { AtomicBoolean(true) }
    LifecycleResumeEffect(resumes) {
        if (!firstResume.getAndSet(false)) resumes.update { it + 1 }
        onPauseOrDispose {}
    }
    return produceState(initialValue = AppClock.version(), resumes) {
        TaipeiClock.minuteTicksRestartedBy(resumes).collect { value += 1 }
    }
}

/**
 * Where a due time goes when Moodle gives an assignment none: the dash the app shows for any
 * missing value, as iOS shows it (tigerduck-app#1029).
 */
internal const val NO_DUE_DATE = "—"

/**
 * [content], drawn but left out of what TalkBack reads while [hidden]: the dash of an assignment
 * with no due date, so its row reads its title and course alone, as VoiceOver does on iOS.
 */
@Composable
internal fun SkippedByTalkBack(hidden: Boolean, content: @Composable () -> Unit) {
    Box(if (hidden) Modifier.clearAndSetSemantics {} else Modifier) { content() }
}

private const val RELATIVE_SECOND_MS = 1_000L
private const val RELATIVE_MINUTE_MS = 60 * RELATIVE_SECOND_MS
private const val RELATIVE_HOUR_MS = 60 * RELATIVE_MINUTE_MS
private const val RELATIVE_DAY_MS = 24 * RELATIVE_HOUR_MS
private const val RELATIVE_DAYS_FROM = 3 * RELATIVE_DAY_MS

/** A unit the time left reads in, and how long one of it is. */
internal enum class RelativeTimeUnit(val millis: Long) {
    DAYS(RELATIVE_DAY_MS),
    HOURS(RELATIVE_HOUR_MS),
    MINUTES(RELATIVE_MINUTE_MS),
    SECONDS(RELATIVE_SECOND_MS),
}

internal data class RelativeTime(val value: Int, val unit: RelativeTimeUnit)

/**
 * The time left until [date], a time still to come, as iOS's `relativeTimeString(from:)`: whole
 * units rounded down, so a deadline never reads further off than it is (2 h 59 min reads 2 hours).
 * Days past three days, else hours from an hour, minutes from a minute, else seconds, at least one.
 */
internal fun resolveRelativeTime(date: Date, now: Date): RelativeTime {
    val left = date.time - now.time
    return when {
        left > RELATIVE_DAYS_FROM -> RelativeTime((left / RELATIVE_DAY_MS).toInt(), RelativeTimeUnit.DAYS)
        left >= RELATIVE_HOUR_MS -> RelativeTime((left / RELATIVE_HOUR_MS).toInt(), RelativeTimeUnit.HOURS)
        left >= RELATIVE_MINUTE_MS -> RelativeTime((left / RELATIVE_MINUTE_MS).toInt(), RelativeTimeUnit.MINUTES)
        else -> RelativeTime(maxOf(1, (left / RELATIVE_SECOND_MS).toInt()), RelativeTimeUnit.SECONDS)
    }
}

/** [relative] in words, "4天後": the row hands it only times still to come ([DueLabel.Upcoming]). */
@Composable
private fun formatRelative(relative: RelativeTime): String {
    val resId = when (relative.unit) {
        RelativeTimeUnit.DAYS -> R.string.assignment_time_days_with_suffix
        RelativeTimeUnit.HOURS -> R.string.assignment_time_hours_with_suffix
        RelativeTimeUnit.MINUTES -> R.string.assignment_time_minutes_with_suffix
        RelativeTimeUnit.SECONDS -> R.string.assignment_time_seconds_with_suffix
    }
    return stringResource(resId, relative.value, stringResource(R.string.assignment_time_suffix_later))
}
