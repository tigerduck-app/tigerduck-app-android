package org.ntust.app.tigerduck.data.model

import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.ntust.app.tigerduck.shared.clock.AppClock
import java.util.Date

data class Assignment(
    val assignmentId: String,
    val courseNo: String,
    val courseName: String,
    val title: String,
    /**
     * Moodle's due date; null for an assignment Moodle gives none (`duedate` 0), listed after every
     * dated one, as iOS lists it (tigerduck-app#1029). Every cache written before then has one.
     */
    val dueDate: Date?,
    val isCompleted: Boolean = false,
    val moodleUrl: String? = null,
    /** Final cutoff after which Moodle rejects further submissions. Null when
     *  Moodle reports cutoffdate=0 (late submissions accepted indefinitely). */
    val cutoffDate: Date? = null,
    /** Moodle `submission.timemodified` — used to distinguish on-time vs late
     *  submissions once [isCompleted] is true. */
    val submittedAt: Date? = null,
    /**
     * The term the assignment was fetched for, which decides the course
     * ignore it falls under (see [org.ntust.app.tigerduck.data.CourseIgnores]).
     * Null in a cache written before it existed: the term in session then.
     */
    val semester: String? = null,
    /**
     * The date a teacher extended this assignment to for the student, Moodle's
     * `lastattempt.extensionduedate` from `mod_assign_get_submission_status`; null with none, and
     * in a cache written before it existed (Gson leaves it null, as it does every missing field).
     * Moodle keeps [dueDate] as the assignment's own.
     */
    val extensionDueDate: Date? = null,
    /**
     * Moodle's `nosubmissions`: one that takes no submission, such as an exam's score or work graded
     * offline, done once graded ([isCompleted], #891) and never handed in, late or overdue (see
     * [status]). A primitive, so a cache written before it existed reads false, as it should: until
     * 4.1.1 the round listed only assignments taking a submission.
     */
    val takesNoSubmission: Boolean = false,
    /**
     * When Moodle opens it for hand-ins, or else when its teacher last changed it. Home orders an
     * assignment without a due date by it (tigerduck-app#1379). Null when Moodle says neither, and
     * in a cache written before it existed.
     */
    val publishedAt: Date? = null,
) {
    /**
     * The date the student is held to: the later of [dueDate] and [extensionDueDate], the extension
     * when there is no due date, null with neither. Everything that judges the assignment late,
     * overdue or near reads this, as iOS does (tigerduck-app#729, tigerduck-app#1029).
     */
    val studentDueDate: Date?
        get() = listOfNotNull(dueDate, extensionDueDate).maxOrNull()

    /**
     * The last date the student can still hand in: [cutoffDate], unless an extension runs past it,
     * as Moodle lets a student with one hand in until the extension's date. Null with no cutoff.
     */
    val studentCutoffDate: Date?
        get() = cutoffDate?.let { cutoff -> extensionDueDate?.takeIf { it.after(cutoff) } ?: cutoff }

    /** Never for one without a due date, nor for one that takes no submission. */
    val isOverdue: Boolean
        get() = !isCompleted && !takesNoSubmission && studentDueDate?.before(Date(AppClock.nowMillis())) == true

    /**
     * The Moodle app's link to the assignment's page, or null when Moodle gave
     * no address ([moodleUrl]): the demo account's homework, and a cache from
     * before v2.0 until its next refresh. Nothing is guessed from
     * [assignmentId] then, as nothing is on iOS: it is the `assign` instance
     * id, not the course-module id `mod/assign/view.php` takes, so a page
     * built from it was someone else's (tigerduck-app-android#313). An
     * assignment without a link opens nothing.
     */
    val moodleDeepLink: String?
        get() = moodleUrl?.takeIf { it.isNotBlank() }?.let {
            // After the host, whatever the scheme or port, as NTUST's was always read; a local site's and its port.
            val path = it.substringAfter(MoodleSite.authority)
            "moodlemobile://${MoodleSite.origin}?redirect=$path"
        }
}
