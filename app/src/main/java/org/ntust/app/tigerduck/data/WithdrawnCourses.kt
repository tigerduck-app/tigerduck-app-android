// Courses withdrawn from in the second round (二次退選), by course selection's list or, for a term it
// gives nothing for, by the transcript.

package org.ntust.app.tigerduck.data

import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.network.ListedCourses
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn

internal object WithdrawnCourses {
    /**
     * Takes the courses withdrawn from in [semester] off the term: into its drop list, as a course
     * 加退選 dropped, so neither the backend's row nor a transcript kept from before brings one back
     * and a copy merged down leaves at the next sync, and out of its cached courses at once, with
     * no lookup to wait for and whatever else the fetch brings. So the term's only course goes
     * too, which an empty list, no answer, could not say.
     *
     * [listed], course selection's answer, decides alone while it names a course enrolled in:
     * [report], the transcript, may be older. The transcript's are taken too when the list names
     * none, could not be had (null) or does not serve the term. Nothing read takes nothing off.
     *
     * [answeredAt] is when the fetch had its answer, or began without one: one older than the
     * term's kept answer takes nothing off, as `DataCache.recordSelectionRoster` refuses it. And a
     * newer answer that lists a course again between the drop and the write keeps it.
     *
     * One added by hand stays: one added here or in [waitingAdds] is not dropped, and a row
     * another device added by hand is the sync's to keep (`CourseMembership`). Nothing is written
     * once [signIn] has ended.
     *
     * Returns the courses the fetch's other sources add to the term no more, a transcript kept from
     * before a withdrawal above all: those taken off now and, with no list naming a course, every
     * one the drop list holds, but those added by hand.
     */
    suspend fun takeOff(
        dataCache: DataCache,
        semester: String,
        listed: ListedCourses?,
        report: ScoreReport?,
        signIn: SignIn,
        answeredAt: Long,
        waitingAdds: suspend () -> Set<String>,
    ): Set<String> {
        val byList = listed?.withdrawn.orEmpty()
        val isListed = !listed?.enrolled.isNullOrEmpty()
        val withdrawn = if (isListed) byList else byList + TranscriptTerms.withdrawnNos(report, semester)
        val byHand = byHand(dataCache.loadCourses(semester)) + waitingAdds()
        // The drop list as it stands, which a newer answer clears of what it lists before it commits.
        suspend fun dropped() = dataCache.loadSelectionDroppedNos()[semester].orEmpty().toSet()
        val left = withdrawn - byHand
        if (left.isNotEmpty()) {
            // The drop first: a fetch committing in between leaves out what the list names.
            dataCache.recordWithdrawn(semester, left, forgetsAnswer = !isListed && byList.isNotEmpty(), signIn, answeredAt)
            val saved = dataCache.updateCoursesIfChanged(semester, signIn) { current ->
                val gone = left intersect dropped()
                current.filter { it.isManual || it.courseNo !in gone }
            }
            // The screens read the term again: the fetch may have nothing else to show.
            if (saved != null) dataCache.notifyBackgroundSyncComplete()
        }
        return if (isListed) left intersect dropped() else dropped() - byHand
    }

    /** The course numbers of [courses] added by hand, here or on another device: no drop takes them. */
    fun byHand(courses: List<Course>): Set<String> = courses
        .filter { TranscriptTerms.isAddedHere(it) || (it.isManual && it.isUserAddedOnServer == true) }
        .mapTo(mutableSetOf()) { it.courseNo }
}
