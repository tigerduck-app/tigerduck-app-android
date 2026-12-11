package org.ntust.app.tigerduck.data.model

import org.ntust.app.tigerduck.shared.clock.AppClock
import java.util.Date

/**
 * Presentation state for an assignment. Ported from iOS
 * (`Models/Domain/AssignmentStatus.swift`) so home, live updates and tests
 * all resolve status through the same rule instead of re-deriving from
 * raw dates.
 */
enum class AssignmentStatus {
    /**
     * Not submitted, before the due date; and nothing to say of one that takes no submission
     * ([Assignment.takesNoSubmission]), whatever its date or grade.
     */
    PENDING,

    /** Submitted on or before the due date. */
    SUBMITTED,

    /** Submitted after the due date (Moodle still recorded it). */
    SUBMITTED_LATE,

    /** Past due, still accepting late submissions. */
    OVERDUE_ACCEPTABLE,

    /** Past the hard cutoff — Moodle rejects further submissions. */
    OVERDUE_REJECTED,
}

/**
 * Judged against the student's own dates, an extension included: [Assignment.studentDueDate]. One
 * without a due date is never late or overdue. One that takes no submission is never handed in,
 * late or overdue, so this says nothing of it ([AssignmentStatus.PENDING]), as its page shows
 * no submission and only that its deadline passed; it is still done once graded ([Assignment.isCompleted]).
 */
fun Assignment.status(now: Date = Date(AppClock.nowMillis())): AssignmentStatus {
    if (takesNoSubmission) return AssignmentStatus.PENDING
    val due = studentDueDate
    if (isCompleted) {
        return if (submittedAt != null && due != null && submittedAt.after(due)) {
            AssignmentStatus.SUBMITTED_LATE
        } else {
            AssignmentStatus.SUBMITTED
        }
    }
    if (due == null || !due.before(now)) return AssignmentStatus.PENDING
    val cutoff = studentCutoffDate
    if (cutoff != null && now.after(cutoff)) return AssignmentStatus.OVERDUE_REJECTED
    return AssignmentStatus.OVERDUE_ACCEPTABLE
}
