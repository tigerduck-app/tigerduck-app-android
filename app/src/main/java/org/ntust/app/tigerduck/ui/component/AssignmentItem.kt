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
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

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

internal fun formatAbsolute(date: Date): String {
    val seconds = Calendar.getInstance(AppConstants.TAIPEI_TZ).apply { time = date }.get(Calendar.SECOND)
    val pattern = if (seconds == 0) "M/d HH:mm" else "M/d HH:mm:ss"
    return SimpleDateFormat(pattern, Locale.getDefault()).apply {
        timeZone = AppConstants.TAIPEI_TZ
    }.format(date)
}

private const val RELATIVE_MINUTE_MS = 60_000L
private const val RELATIVE_HOUR_MINUTES = 60L
private const val RELATIVE_DAY_MINUTES = 24L * RELATIVE_HOUR_MINUTES

internal enum class RelativeTimeUnit { DAYS, HOURS, MINUTES }

internal data class RelativeTime(
    val value: Int,
    val unit: RelativeTimeUnit,
    val isPast: Boolean,
)

/**
 * Resolves the display unit and count for an assignment's relative due time.
 * The UI refreshes once per minute ([rememberAppClockVersion]), so minutes are
 * the finest unit: future times (and the due time itself) round up to whole minutes,
 * and past times floor at 1 minute.
 */
internal fun resolveRelativeTime(date: Date, now: Date): RelativeTime {
    val diffMs = date.time - now.time
    // Past only once the due time is, as AssignmentStatus has it (`!due.before(now)` is still
    // pending), so the row never reads "ago" while its status is not overdue. Either side reads
    // at least 1 minute.
    val isPast = diffMs < 0L
    val absMs = abs(diffMs)
    val totalMinutes = if (isPast) {
        maxOf(1L, absMs / RELATIVE_MINUTE_MS)
    } else {
        maxOf(1L, (absMs + RELATIVE_MINUTE_MS - 1L) / RELATIVE_MINUTE_MS)
    }
    val days = (totalMinutes / RELATIVE_DAY_MINUTES).toInt()
    if (days > 3) return RelativeTime(days, RelativeTimeUnit.DAYS, isPast)
    val hours = (totalMinutes / RELATIVE_HOUR_MINUTES).toInt()
    if (hours > 0) return RelativeTime(hours, RelativeTimeUnit.HOURS, isPast)
    return RelativeTime(totalMinutes.toInt(), RelativeTimeUnit.MINUTES, isPast)
}

/**
 * Port of iOS `Date.relativeTimeString(from:)`. Steps units naturally so the
 * reader can see how soon something is due at a glance. The row hands it only
 * due times still to come: a past one reads as the date and time alone
 * ([DueLabel.At]), so its "ago" wording is kept only as the port's.
 */
@Composable
private fun formatRelative(relative: RelativeTime): String {
    val suffix = if (relative.isPast) stringResource(R.string.assignment_time_suffix_ago)
    else stringResource(R.string.assignment_time_suffix_later)
    val resId = when (relative.unit) {
        RelativeTimeUnit.DAYS -> R.string.assignment_time_days_with_suffix
        RelativeTimeUnit.HOURS -> R.string.assignment_time_hours_with_suffix
        RelativeTimeUnit.MINUTES -> R.string.assignment_time_minutes_with_suffix
    }
    return stringResource(resId, relative.value, suffix)
}
