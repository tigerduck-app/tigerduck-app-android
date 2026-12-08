package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.AssignmentStatus
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.data.model.status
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

// iOS-matched semantic colors so home status reads the same on both
// platforms regardless of Material theme tint.
private val BadgeGreen = Color(0xFF34C759)
private val BadgeOrange = Color(0xFFFF9500)
private val BadgeRed = Color(0xFFFF3B30)

/**
 * The font scale, the app's own text size included, from which a row stacks:
 * beside the title, the status and the due time squeeze it to a few letters a
 * line, so they go under it, as iOS does at its accessibility text sizes.
 */
internal const val STACKED_ROW_FONT_SCALE = 1.5f

@Composable
fun AssignmentItem(
    assignment: Assignment,
    modifier: Modifier = Modifier,
    course: Course? = null,
    showAbsoluteTime: Boolean = false,
    markedCompleted: Boolean = false,
    isIgnored: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val courseColor = TigerDuckTheme.courseColorVibrant(assignment.courseNo).let {
        LocalVisualStylePolicy.current.courseAccentColor(it, tint = it)
    }
    // Subscribe to AppClock changes so toggling the debug clock (forward,
    // back, or off) re-evaluates status — otherwise the badge would stay
    // pinned to whatever "now" was the first time this row composed.
    val clockVersion by rememberAppClockVersion()
    val status = remember(
        assignment.assignmentId,
        assignment.isCompleted,
        assignment.studentDueDate,
        assignment.studentCutoffDate,
        assignment.submittedAt,
        clockVersion,
    ) { assignment.status() }
    val stacked = LocalDensity.current.fontScale >= STACKED_ROW_FONT_SCALE

    @Composable
    fun trailing(alignment: Alignment.Horizontal) = AssignmentTrailing(
        assignment = assignment,
        status = status,
        showAbsoluteTime = showAbsoluteTime,
        markedCompleted = markedCompleted,
        isIgnored = isIgnored,
        clockVersion = clockVersion,
        alignment = alignment,
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            // Without a tap the row still reads to TalkBack as one element,
            // as the click merges it, so the actions a caller puts on
            // [modifier] stay with its text.
            .let { base ->
                if (onClick != null) base.clickable { onClick() } else base.semantics(mergeDescendants = true) {}
            }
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
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = courseLineLabel(assignment, course),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)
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

@Composable
private fun AssignmentTrailing(
    assignment: Assignment,
    status: AssignmentStatus,
    showAbsoluteTime: Boolean,
    markedCompleted: Boolean,
    isIgnored: Boolean,
    clockVersion: Long,
    alignment: Alignment.Horizontal,
) {
    val isOverdue = status == AssignmentStatus.OVERDUE_ACCEPTABLE ||
            status == AssignmentStatus.OVERDUE_REJECTED
    val emphasise = status == AssignmentStatus.OVERDUE_REJECTED

    val now = remember(clockVersion) { Date(AppClock.nowMillis()) }
    val due = assignment.studentDueDate
    val pastDue = due?.before(now) == true

    val badges = resolveAssignmentBadges(
        status = status,
        markedCompleted = markedCompleted,
        isIgnored = isIgnored,
    )

    Column(horizontalAlignment = alignment) {
        if (badges.isNotEmpty()) {
            Column(horizontalAlignment = alignment) {
                badges.forEach { badge ->
                    val (label, color) = badgePresentation(badge)
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (badge == AssignmentBadge.OVERDUE_REJECTED) FontWeight.Bold
                            else FontWeight.SemiBold,
                        ),
                        color = color,
                    )
                }
            }
        }

        // The student's own date, an extension included, as everything here judges by; a dash without one.
        val timeText = when {
            due == null -> NO_DUE_DATE
            usesAbsoluteDueTime(showAbsoluteTime, due, now) -> formatAbsolute(due)
            else -> formatRelative(due, now)
        }
        val timeColor = if (isOverdue || ((isIgnored || markedCompleted) && pastDue)) BadgeRed
        else MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)
        val timeWeight = if (emphasise) FontWeight.Bold else FontWeight.Normal
        SkippedByTalkBack(hidden = due == null) {
            Text(text = timeText, style = MaterialTheme.typography.labelSmall.copy(fontWeight = timeWeight), color = timeColor)
        }
    }
}

internal enum class AssignmentBadge {
    SUBMITTED,
    SUBMITTED_LATE,
    OVERDUE,
    OVERDUE_REJECTED,
    MARKED_COMPLETED,
    IGNORED,
}

/**
 * Orders the trailing status badges for a Home assignment row.
 * When Moodle already reports an overdue status, it sits at the top above
 * any local mark/ignore badge — never duplicated. When Moodle reports a submission,
 * a local mark/ignore badge stacks above it.
 */
internal fun resolveAssignmentBadges(
    status: AssignmentStatus,
    markedCompleted: Boolean,
    isIgnored: Boolean,
): List<AssignmentBadge> {
    val moodle = when (status) {
        AssignmentStatus.PENDING -> null
        AssignmentStatus.SUBMITTED -> AssignmentBadge.SUBMITTED
        AssignmentStatus.SUBMITTED_LATE -> AssignmentBadge.SUBMITTED_LATE
        AssignmentStatus.OVERDUE_ACCEPTABLE -> AssignmentBadge.OVERDUE
        AssignmentStatus.OVERDUE_REJECTED -> AssignmentBadge.OVERDUE_REJECTED
    }
    val isSubmitted = status == AssignmentStatus.SUBMITTED || status == AssignmentStatus.SUBMITTED_LATE
    val secondary = when {
        isSubmitted && markedCompleted -> AssignmentBadge.MARKED_COMPLETED
        isSubmitted && isIgnored -> AssignmentBadge.IGNORED
        else -> null
    }
    return listOfNotNull(
        secondary,
        moodle,
        AssignmentBadge.IGNORED.takeIf { isIgnored && secondary != AssignmentBadge.IGNORED },
        AssignmentBadge.MARKED_COMPLETED.takeIf { markedCompleted && secondary != AssignmentBadge.MARKED_COMPLETED },
    )
}

@Composable
private fun badgePresentation(badge: AssignmentBadge): Pair<String, Color> = when (badge) {
    AssignmentBadge.SUBMITTED -> stringResource(R.string.assignment_status_submitted) to BadgeGreen
    AssignmentBadge.SUBMITTED_LATE -> stringResource(R.string.assignment_status_submitted_late) to BadgeOrange
    AssignmentBadge.OVERDUE -> stringResource(R.string.assignment_status_overdue) to BadgeRed
    AssignmentBadge.OVERDUE_REJECTED -> stringResource(R.string.assignment_status_overdue_rejected) to BadgeRed
    AssignmentBadge.MARKED_COMPLETED -> stringResource(R.string.assignment_mark_complete) to BadgeGreen
    AssignmentBadge.IGNORED ->
        stringResource(R.string.assignment_filter_ignored) to
            MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)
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

/**
 * Whether a row's due time reads as the date and time rather than how long until it: when asked
 * to, and for any due time already past, submitted or not, as iOS `SDAssignment.dueLabel`
 * (`absolute || dueDate < now`). The overdue badge above it already says it is late. Past only
 * once the due time is, as [AssignmentStatus] has it: at the due time itself it still counts down.
 */
internal fun usesAbsoluteDueTime(showAbsoluteTime: Boolean, due: Date, now: Date): Boolean =
    showAbsoluteTime || due.before(now)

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
 * due times still to come: a past one reads as the date and time
 * ([usesAbsoluteDueTime]), so its "ago" wording is kept only as the port's.
 */
@Composable
private fun formatRelative(date: Date, now: Date): String {
    val relative = resolveRelativeTime(date, now)
    val suffix = if (relative.isPast) stringResource(R.string.assignment_time_suffix_ago)
    else stringResource(R.string.assignment_time_suffix_later)
    val resId = when (relative.unit) {
        RelativeTimeUnit.DAYS -> R.string.assignment_time_days_with_suffix
        RelativeTimeUnit.HOURS -> R.string.assignment_time_hours_with_suffix
        RelativeTimeUnit.MINUTES -> R.string.assignment_time_minutes_with_suffix
    }
    return stringResource(resId, relative.value, suffix)
}
