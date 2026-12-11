package org.ntust.app.tigerduck.network

import org.ntust.app.tigerduck.data.moodle.SubmissionStatusAnswer
import org.ntust.app.tigerduck.network.model.MoodleAssignmentsCourse
import org.ntust.app.tigerduck.network.model.MoodleSubmissionLastAttempt
import org.ntust.app.tigerduck.network.model.MoodleSubmissionStatusEnvelope
import org.ntust.app.tigerduck.network.model.moodle.MoodleAssignmentSubmission
import org.ntust.app.tigerduck.shared.account.SignIn
import java.util.Date

/**
 * When an assignment counts as done, for everything that reads `mod_assign_get_submission_status`:
 * a round, an assignment's page and a reminder's check. Ported from iOS
 * `MoodleSubmissionStatus.isDone` (tigerduck-app#1137).
 *
 * One that takes a submission is done once it is handed in. One that takes none (Moodle's
 * `nosubmissions`, such as an exam's score or work graded offline) is done once Moodle shows the
 * student a grade for it, whatever `gradingstatus` says: a grade entered in the gradebook shows
 * while that still says `notgraded`. It has no submission time, so it is never late, and is never
 * confirmed ([MoodleService.confirmedSubmissions]): each round asks about it again, which is how
 * its grade arrives (#891).
 */
internal object MoodleAssignmentDone {
    /**
     * Whether assignment [id] is done, and when it was handed in: as [MoodleService.submissionState]
     * has it for one taking a submission, or one the cache [confirmed]; for one that
     * [takesNoSubmission], whether Moodle shows a grade for it ([graded]), with no time.
     */
    fun state(
        id: Int,
        confirmed: Map<Int, Date>,
        lastAttempt: MoodleSubmissionLastAttempt?,
        graded: Boolean,
        takesNoSubmission: Boolean,
    ): Pair<Boolean, Date?> =
        if (takesNoSubmission && id !in confirmed) graded to null else MoodleService.submissionState(id, confirmed, lastAttempt)

    /**
     * What [submission], as an assignment's page fetched it, says of the assignment, by the rule
     * of [state]: whether it is done, and when it was handed in, epoch milliseconds.
     */
    fun ofPage(submission: MoodleAssignmentSubmission, takesNoSubmission: Boolean): Pair<Boolean, Long?> =
        if (takesNoSubmission) {
            (submission.grade?.grade != null) to null
        } else {
            submission.isSubmitted to submission.submittedAt?.let { it * 1000 }
        }

    /**
     * A round's answers as the cache's write takes them, by assignment id: what Moodle answered
     * each status the round asked for at [askedAtMs] and got, among [statuses], done by [state]
     * for the assignment of [courses] it is. One with no request time is left out.
     */
    fun roundAnswers(
        courses: List<MoodleAssignmentsCourse>,
        statuses: Map<Int, MoodleSubmissionStatusEnvelope>,
        askedAtMs: Map<Int, Long>,
        signIn: SignIn,
    ): Map<String, SubmissionStatusAnswer> {
        val takingNone = courses.flatMap { it.assignments }.filter { it.nosubmissions != 0 }.mapTo(HashSet()) { it.id }
        return statuses.mapNotNull { (id, status) ->
            val askedAt = askedAtMs[id] ?: return@mapNotNull null
            val (done, submittedAt) = state(id, emptyMap(), status.lastattempt, status.hasGrade, id in takingNone)
            SubmissionStatusAnswer(
                id.toString(), done, submittedAt?.time, askedAt, signIn,
                extensionDueMs = MoodleService.extensionDueDate(id, asked = true, status.lastattempt, emptyMap())?.time,
            )
        }.associateBy { it.assignmentId }
    }
}
