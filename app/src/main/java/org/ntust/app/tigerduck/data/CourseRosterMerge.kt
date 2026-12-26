// Rules for folding a freshly fetched roster onto what is already known.
//
// Home and the class table both pull the same two enrolment sources — the
// NTUST 選課 list and the Moodle enrolment list — and both have to answer the
// same questions about the result. Shared rather than duplicated, and placed
// under `data` so neither screen owns it: a class-table file importing
// something called `Home...` is the kind of dependency that gets copied
// rather than reused.
//
// The two copies had already drifted. The class table's assignment merge
// re-marked *every* previously-completed id; Home only rescued ids the remote
// had not already confirmed. Same result either way, but only because
// `copy(isCompleted = true)` on an already-true value is a no-op.

package org.ntust.app.tigerduck.data

import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.network.model.MoodleEnrolledCourse

object CourseRosterMerge {

    /**
     * The courses whose Moodle assignments a fetch asks for, in source
     * priority order, deduped. No longer a term's roster: Moodle keeps an
     * enrollment after the student drops the class, so it adds no course to
     * any term, and a term course selection gives nothing for takes its
     * courses from the transcript (tigerduck-app#890; see
     * [TranscriptTerms.termCourseNos]).
     *
     * **A non-empty 選課 answer owns its term outright.** During 加退選 the
     * two disagree in both directions: a dropped course lingers on Moodle for
     * days, and a just-added one is missing until the teacher opens it.
     *
     * [selectionCourseNos] is null when the scrape failed and empty when 選課
     * serves another term or the page yielded nothing. Both mean the same
     * thing here — **every Moodle course of the term** — because the scrape
     * is a regex over HTML, and a layout change returns zero matches rather
     * than an error.
     *
     * But none of [withdrawn], the courses withdrawn from or dropped. A co-listed (合開) course
     * is one Moodle course for all its codes: with one of them dropped it is asked for by the code
     * the term still has, of [held], the term's courses, and not at all without one.
     */
    fun assignmentCourseNos(
        selectionCourseNos: List<String>?,
        moodleForSemester: List<MoodleEnrolledCourse>,
        withdrawn: Set<String> = emptySet(),
        held: Set<String> = emptySet(),
    ): List<String> {
        val candidates = if (!selectionCourseNos.isNullOrEmpty()) {
            selectionCourseNos
        } else {
            moodleForSemester.mapNotNull { course ->
                if (course.courseNos.none { it in withdrawn }) course.courseNo
                else course.courseNos.firstOrNull { it in held && it !in withdrawn }
            }
        }
        return LinkedHashSet<String>().apply {
            candidates.forEach { if (it.isNotEmpty()) add(it) }
        }.toList()
    }

    /**
     * The courses 選課 has stopped listing for one term, updated from one
     * successful, non-empty answer.
     *
     * Only a drop this device actually witnessed goes in: [localPortalNos]
     * are the portal courses it is holding right now, so the difference
     * against [roster] is exactly what 加退選 just removed. That temporal
     * check is the whole point — a snapshot cannot tell a dropped course
     * from a course another device added by hand, since neither is in 選課
     * and the uploaded rows look identical. A manual course from elsewhere
     * was never in this device's roster, so it is never in the difference.
     *
     * Anything 選課 lists again is cleared, so re-adding a course in 加退選
     * brings it straight back.
     *
     * An empty [roster] records nothing: an empty answer means the scrape
     * was not consulted or the page drifted, and would read as "everything
     * was dropped". See [assignmentCourseNos]. Unless [isFinal], an ended term's
     * transcript, which may list no class at all; see
     * [DataCache.recordFinalRoster][org.ntust.app.tigerduck.data.cache.DataCache.recordFinalRoster].
     *
     * As iOS `AppServiceBridge.selectionDrops`.
     */
    fun selectionDrops(
        previous: Set<String>,
        localPortalNos: List<String>,
        roster: List<String>,
        isFinal: Boolean = false,
    ): Set<String> {
        if (roster.isEmpty() && !isFinal) return previous
        val enrolled = roster.toSet()
        return (previous + localPortalNos).filterNot { it in enrolled }.toSet()
    }

    /**
     * Moodle enrolments that belong to [semester] and carry a usable course
     * number. Moodle returns every course the account can see, including past
     * terms and admin shells with no NTUST course number at all.
     */
    fun moodleCoursesFor(
        semester: String,
        enrolled: List<MoodleEnrolledCourse>?,
    ): List<MoodleEnrolledCourse> = enrolled
        .orEmpty()
        .filter { it.semesterCode == semester && it.courseNo.isNotEmpty() }

    /**
     * Don't let a fetch walk back a submission we already confirmed.
     *
     * Moodle reports submission status through a separate call per course; if
     * one fails, the assignment comes back `isCompleted = false` rather than
     * unknown. Treating that as truth flips a submitted item back to
     * outstanding and re-arms its notification. So `false` never overrides a
     * recorded submission, and a genuine un-submit (the student removing it,
     * or a teacher reverting it to draft) is not picked up either: once
     * recorded, an assignment stays submitted. Moodle is not even asked
     * about those any more, but by a pull — see
     * [org.ntust.app.tigerduck.network.MoodleService.confirmedSubmissions].
     */
    fun preserveConfirmedSubmissions(
        remote: List<Assignment>,
        previouslyCompleted: Set<String>,
    ): List<Assignment> = remote.map { assignment ->
        if (!assignment.isCompleted && assignment.assignmentId in previouslyCompleted) {
            assignment.copy(isCompleted = true)
        } else {
            assignment
        }
    }

    /** Ids of everything already recorded as submitted, for the call above. */
    fun completedIds(assignments: List<Assignment>): Set<String> =
        assignments.filter { it.isCompleted }.mapTo(mutableSetOf()) { it.assignmentId }

    /**
     * What a Moodle fetch of [remote] should leave in the assignment cache,
     * or null when the cache is better left as it is.
     *
     * Both rules every writer of that cache needs, in one place: a null
     * [remote] is a fetch that had no course to ask Moodle about, so it
     * writes nothing, while an empty one is Moodle's answer and empties the
     * cache. Moodle leaves out a course the user cannot submit to, so for a
     * TA account whose assignments were all in courses it TAs, that answer
     * is what takes them off every screen (issue #160). A fetch that failed
     * threw before this, see
     * [org.ntust.app.tigerduck.network.MoodleService.fetchAssignments].
     *
     * And a submission [cached] already records is kept, see
     * [preserveConfirmedSubmissions]. The calendar's refresh once kept the
     * cache on an empty answer but not this, so one failed status call there
     * marked a submitted assignment as outstanding for every screen.
     */
    fun assignmentsToStore(
        remote: List<Assignment>?,
        cached: List<Assignment>,
    ): List<Assignment>? {
        if (remote == null) return null
        return preserveConfirmedSubmissions(remote, completedIds(cached))
    }

}
