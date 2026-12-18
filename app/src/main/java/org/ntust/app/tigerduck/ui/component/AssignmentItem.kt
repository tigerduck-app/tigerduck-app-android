package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

// iOS-matched semantic colors so a row's state reads the same on both
// platforms regardless of Material theme tint: iOS's green, orange and red.
private val DueGreen = Color(0xFF34C759)
private val DueOrange = Color(0xFFFF9500)
private val DueRed = Color(0xFFFF3B30)

/**
 * [tone]'s color, [primary] being the title's and [secondary] the course line's, which an ignored
 * row's time and title take, as iOS's secondary text color.
 */
internal fun dueTimeColor(tone: DueTimeTone, primary: Color, secondary: Color): Color = when (tone) {
    DueTimeTone.PRIMARY -> primary
    DueTimeTone.GREEN -> DueGreen
    DueTimeTone.ORANGE -> DueOrange
    DueTimeTone.RED, DueTimeTone.RED_BOLD -> DueRed
    DueTimeTone.GRAY -> secondary
}

/** The course line's color, and an ignored row's title's and time's. */
@Composable
private fun secondaryTextColor(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)

/**
 * The font scale, the app's own text size included, from which a row stacks:
 * beside the title, the due time squeezes it to a few letters a line, so it
 * goes under it, as iOS does at its accessibility text sizes.
 */
internal const val STACKED_ROW_FONT_SCALE = 1.5f

/**
 * A Home assignment row (tigerduck-app-android#930): its title and course, and its time, whose
 * color says its state ([AssignmentRowState]), as no word does any more. [markedCompleted] and
 * [isIgnored] are the assignment's own marks, [isCourseIgnored] its course's ignore. A long press
 * is [onLongClick]'s, which Home opens the row's menu on.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AssignmentItem(
    assignment: Assignment,
    modifier: Modifier = Modifier,
    course: Course? = null,
    markedCompleted: Boolean = false,
    isIgnored: Boolean = false,
    isCourseIgnored: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val courseColor = TigerDuckTheme.courseColorVibrant(assignment.courseNo).let {
        LocalVisualStylePolicy.current.courseAccentColor(it, tint = it)
    }
    // Re-evaluates the state as the clock, the debug one included, moves on;
    // the time would otherwise stay as it was when this row first composed.
    val clockVersion by rememberAppClockVersion()
    val state = remember(assignment, isIgnored, markedCompleted, isCourseIgnored, clockVersion) {
        AssignmentRowState.of(assignment, isIgnored, markedCompleted, isCourseIgnored, Date(AppClock.nowMillis()))
    }
    val stacked = LocalDensity.current.fontScale >= STACKED_ROW_FONT_SCALE
    // What TalkBack says a long press does: the row's menu.
    val longPressLabel = onLongClick?.let { stringResource(R.string.action_more_actions) }

    @Composable
    fun trailing(alignment: Alignment.Horizontal) = AssignmentTrailing(assignment, state, clockVersion, alignment)

    Row(
        modifier = modifier
            .fillMaxWidth()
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
            Text(
                text = assignment.title,
                style = MaterialTheme.typography.bodyMedium,
                // An ignored one grays its title with its time.
                color = if (state.isIgnored) secondaryTextColor() else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = courseLineLabel(assignment, course),
                style = MaterialTheme.typography.labelSmall,
                color = secondaryTextColor(),
            )
            if (stacked) {
                Spacer(Modifier.height(4.dp))
                trailing(Alignment.Start)
            }
        }

        if (!stacked) {
            Spacer(Modifier.width(8.dp))
            trailing(Alignment.End)
        }
    }
}

/**
 * The row's time ([DueLabel]): how long until it over when it is, when it was, or a dash; each line
 * in the state's color, with a `*` for a state set by hand. TalkBack reads it as iOS's VoiceOver
 * does: the times without their `*` and the dash, then the state in words ([spokenWords]).
 */
@Composable
private fun AssignmentTrailing(
    assignment: Assignment,
    state: AssignmentRowState,
    clockVersion: Long,
    alignment: Alignment.Horizontal,
) {
    val now = remember(clockVersion) { Date(AppClock.nowMillis()) }
    val label = DueLabel.of(assignment, now)
    val lines = when (label) {
        is DueLabel.Upcoming -> listOf(formatRelative(label.relative), formatAbsolute(label.at))
        is DueLabel.At -> listOf(formatAbsolute(label.at))
        DueLabel.None -> listOf(NO_DUE_DATE)
    }
    val tone = state.dueTimeTone
    val color = dueTimeColor(tone, MaterialTheme.colorScheme.onSurface, secondaryTextColor())
    val style = MaterialTheme.typography.labelSmall.copy(
        fontWeight = if (tone == DueTimeTone.RED_BOLD) FontWeight.Bold else FontWeight.Normal,
    )
    val times = if (label == DueLabel.None) emptyList() else lines
    val spoken = (times + state.spokenWords(assignment, now).map { stringResource(it) }).joinToString(", ")
    Column(
        modifier = Modifier.clearAndSetSemantics { if (spoken.isNotEmpty()) text = AnnotatedString(spoken) },
        horizontalAlignment = alignment,
    ) {
        lines.forEach { line -> Text(text = withHandMark(line, state), style = style, color = color) }
    }
}

/**
 * "Course name • Course no." line shown beneath each assignment title.
 * Mirrors iOS `SDAssignment.courseLineLabel(matching:)`: prefers the in-memory
 * [Course] so user renames and the canonical NTUST code win over Moodle's
 * fullname, then falls back to the cached [Assignment.courseName] when the
 * roster hasn't loaded. Drops the code when it's missing or already equal to
 * the name (unknown courses whose name falls back to the courseNo).
 */
private fun courseLineLabel(assignment: Assignment, course: Course?): String {
    val matched = course?.takeIf { it.courseNo == assignment.courseNo }
    val name = matched?.displayName ?: assignment.courseName
    val code = matched?.courseNo ?: assignment.courseNo
    if (code.isEmpty() || name.isEmpty() || name == code) return name
    return "$name • $code"
}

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

/** `M/d HH:mm` in Taipei, the seconds dropped rather than rounded, as iOS's `absoluteTimeString`. */
internal fun formatAbsolute(date: Date): String =
    SimpleDateFormat("M/d HH:mm", Locale.getDefault()).apply { timeZone = AppConstants.TAIPEI_TZ }.format(date)

private const val RELATIVE_SECOND_MS = 1_000L
private const val RELATIVE_MINUTE_MS = 60 * RELATIVE_SECOND_MS
private const val RELATIVE_HOUR_MS = 60 * RELATIVE_MINUTE_MS
private const val RELATIVE_DAY_MS = 24 * RELATIVE_HOUR_MS
private const val RELATIVE_DAYS_FROM = 3 * RELATIVE_DAY_MS

internal enum class RelativeTimeUnit { DAYS, HOURS, MINUTES, SECONDS }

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
