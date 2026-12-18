package org.ntust.app.tigerduck.ui.component

import androidx.annotation.StringRes
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.AssignmentStatus
import org.ntust.app.tigerduck.data.model.status
import java.util.Date

/**
 * Where a Home assignment row stands, as iOS shows it (tigerduck-app-android#930): Moodle's word on
 * a hand-in first, which nothing the user set outweighs, not even the course's ignore; then what
 * the user set by hand, the whole course's ignore over the assignment's own; then Moodle's dates.
 * The row's time tells it by its color ([dueTimeTone]), with a `*` for a state set by hand.
 */
internal enum class AssignmentRowState {
    /** Not submitted and nothing set by hand: its due time still to come, or none. */
    OPEN,

    /** Past its due time and not submitted, Moodle still taking a late hand-in. */
    OVERDUE,

    /** Past the cutoff: Moodle takes no hand-in any more. */
    CLOSED,

    /** Moodle reports it handed in, or graded where it takes no hand-in. */
    SUBMITTED,

    /** Moodle reports it handed in after the student's due time. */
    SUBMITTED_LATE,

    /** Marked done by hand. */
    MARKED_DONE,

    /** Ignored on its own. */
    IGNORED,

    /** Ignored with its whole course, from the class table or the row's menu. */
    COURSE_IGNORED;

    val isSubmitted: Boolean get() = this == SUBMITTED || this == SUBMITTED_LATE

    /** A state the user set: its time ends in a `*`. */
    val isSetByHand: Boolean get() = this == MARKED_DONE || this == IGNORED || this == COURSE_IGNORED

    /** Ignored, on its own or with its course: the title grays with the time. */
    val isIgnored: Boolean get() = this == IGNORED || this == COURSE_IGNORED

    companion object {
        /**
         * [assignment]'s state at [now]: [isIgnored] and [isMarkedDone] are its own marks,
         * [isCourseIgnored] its course's ignore.
         */
        fun of(
            assignment: Assignment,
            isIgnored: Boolean,
            isMarkedDone: Boolean,
            isCourseIgnored: Boolean,
            now: Date,
        ): AssignmentRowState {
            val status = assignment.status(now)
            return when {
                // Graded where it takes no hand-in, Moodle says it is done though its status says nothing.
                assignment.isCompleted -> if (status == AssignmentStatus.SUBMITTED_LATE) SUBMITTED_LATE else SUBMITTED
                isCourseIgnored -> COURSE_IGNORED
                isIgnored -> IGNORED
                isMarkedDone -> MARKED_DONE
                status == AssignmentStatus.OVERDUE_REJECTED -> CLOSED
                status == AssignmentStatus.OVERDUE_ACCEPTABLE -> OVERDUE
                else -> OPEN
            }
        }
    }
}

/** The color a row's time takes, which says its state now that no word does. */
internal enum class DueTimeTone { PRIMARY, GREEN, ORANGE, RED, RED_BOLD, GRAY }

internal val AssignmentRowState.dueTimeTone: DueTimeTone
    get() = when (this) {
        AssignmentRowState.OPEN -> DueTimeTone.PRIMARY
        AssignmentRowState.SUBMITTED, AssignmentRowState.MARKED_DONE -> DueTimeTone.GREEN
        AssignmentRowState.SUBMITTED_LATE -> DueTimeTone.ORANGE
        AssignmentRowState.OVERDUE -> DueTimeTone.RED
        AssignmentRowState.CLOSED -> DueTimeTone.RED_BOLD
        AssignmentRowState.IGNORED, AssignmentRowState.COURSE_IGNORED -> DueTimeTone.GRAY
    }

/**
 * The state's word, which TalkBack says in place of the time's color; none for an open one. The
 * marks' words are the ones the sync's conflict dialog names them by.
 */
@get:StringRes
internal val AssignmentRowState.spokenState: Int?
    get() = when (this) {
        AssignmentRowState.OPEN -> null
        AssignmentRowState.OVERDUE -> R.string.assignment_status_overdue
        AssignmentRowState.CLOSED -> R.string.assignment_status_overdue_rejected
        AssignmentRowState.SUBMITTED -> R.string.assignment_status_submitted
        AssignmentRowState.SUBMITTED_LATE -> R.string.assignment_status_submitted_late
        AssignmentRowState.MARKED_DONE -> R.string.sync_conflict_status_completed
        AssignmentRowState.IGNORED, AssignmentRowState.COURSE_IGNORED -> R.string.sync_conflict_status_ignored
    }

/**
 * The date Home shows and orders an assignment by, as iOS's `listedDate`: the student's own due
 * date, an extension included, or, with none, when a submitted one was handed in.
 */
internal val Assignment.listedDate: Date?
    get() = studentDueDate ?: submittedAt?.takeIf { isCompleted }

/** What a row's time reads: how long until it over when it is, when it was, or a dash. */
internal sealed interface DueLabel {
    /** A time still to come: two lines, [relative] over [at]. */
    data class Upcoming(val relative: RelativeTime, val at: Date) : DueLabel

    /** A time gone by, or a hand-in's: [at] alone. */
    data class At(val at: Date) : DueLabel

    /** No time to tell: a dash ([NO_DUE_DATE]). */
    data object None : DueLabel

    companion object {
        /**
         * The student's own due time, an extension included: still to come (the due time itself
         * too, as [AssignmentStatus] has it) or gone by. With none, a submitted one reads when it was
         * handed in, and any other a dash.
         */
        fun of(assignment: Assignment, state: AssignmentRowState, now: Date): DueLabel {
            val due = assignment.studentDueDate
            return when {
                due == null -> assignment.submittedAt?.takeIf { state.isSubmitted }?.let(::At) ?: None
                due.before(now) -> At(due)
                else -> Upcoming(resolveRelativeTime(due, now), due)
            }
        }
    }
}

/** [line] as the row shows it in [state]: with a `*` after it for a state set by hand. */
internal fun withHandMark(line: String, state: AssignmentRowState): String =
    if (state.isSetByHand) "$line$HAND_SET_MARK" else line

/** What follows a row's time when the user set its state by hand, as iOS marks it. */
internal const val HAND_SET_MARK = "*"
