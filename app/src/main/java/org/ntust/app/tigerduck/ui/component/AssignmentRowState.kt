package org.ntust.app.tigerduck.ui.component

import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.AssignmentStatus
import org.ntust.app.tigerduck.data.model.status
import java.util.Date

/**
 * Where a Home assignment row stands, as iOS shows it (tigerduck-app-android#930): Moodle's word on
 * a hand-in first, which nothing the user set outweighs, not even the course's ignore; then what
 * the user set by hand, the whole course's ignore over the assignment's own; then Moodle's dates.
 * The row's corner tells it ([AssignmentRibbon]).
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

    /** Ignored on its own. */
    IGNORED,

    /** Ignored with its whole course, from the class table or the row's menu. */
    COURSE_IGNORED;

    val isSubmitted: Boolean get() = this == SUBMITTED || this == SUBMITTED_LATE

    /** Ignored, on its own or with its course, which grays the title. */
    val isIgnored: Boolean get() = this == IGNORED || this == COURSE_IGNORED

    companion object {
        /**
         * [assignment]'s state at [now]: [isIgnored] is its own mark, [isCourseIgnored] its
         * course's ignore.
         */
        fun of(
            assignment: Assignment,
            isIgnored: Boolean,
            isCourseIgnored: Boolean,
            now: Date,
        ): AssignmentRowState {
            val status = assignment.status(now)
            return when {
                // Graded where it takes no hand-in, Moodle says it is done though its status says nothing.
                assignment.isCompleted -> if (status == AssignmentStatus.SUBMITTED_LATE) SUBMITTED_LATE else SUBMITTED
                isCourseIgnored -> COURSE_IGNORED
                isIgnored -> IGNORED
                status == AssignmentStatus.OVERDUE_REJECTED -> CLOSED
                status == AssignmentStatus.OVERDUE_ACCEPTABLE -> OVERDUE
                else -> OPEN
            }
        }
    }
}

/**
 * The words TalkBack says after the row's times in place of its ribbon, as iOS's VoiceOver says
 * them: the state's word, none for an open one; then, for an ignored one, whether [assignment]
 * is past due at [now], which its ribbon does not show; then that it [isGraded].
 */
internal fun AssignmentRowState.spokenWords(assignment: Assignment, now: Date, isGraded: Boolean = false): List<Int> {
    val word = when (this) {
        AssignmentRowState.OPEN -> null
        AssignmentRowState.OVERDUE -> R.string.assignment_status_overdue
        AssignmentRowState.CLOSED -> R.string.assignment_status_overdue_rejected
        AssignmentRowState.SUBMITTED -> R.string.assignment_status_submitted
        AssignmentRowState.SUBMITTED_LATE -> R.string.assignment_status_submitted_late
        AssignmentRowState.IGNORED, AssignmentRowState.COURSE_IGNORED -> R.string.assignment_filter_ignored
    }
    val pastDue = when (assignment.status(now).takeIf { isIgnored }) {
        AssignmentStatus.OVERDUE_REJECTED -> R.string.assignment_status_overdue_rejected
        AssignmentStatus.OVERDUE_ACCEPTABLE -> R.string.assignment_status_overdue
        else -> null
    }
    return listOfNotNull(word, pastDue, R.string.assignment_status_graded.takeIf { isGraded })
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
         * [assignment]'s [listedDate], as iOS's `listedTimeLines`: still to come, or else gone by;
         * with none, a dash.
         */
        fun of(assignment: Assignment, now: Date): DueLabel {
            val date = assignment.listedDate ?: return None
            return if (date.after(now)) Upcoming(resolveRelativeTime(date, now), date) else At(date)
        }
    }
}
