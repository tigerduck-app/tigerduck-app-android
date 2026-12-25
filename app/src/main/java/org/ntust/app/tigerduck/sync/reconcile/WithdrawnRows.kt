package org.ntust.app.tigerduck.sync.reconcile

import android.util.Log
import kotlinx.coroutines.CancellationException
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.push.PushApiClient
import org.ntust.app.tigerduck.push.ServerCourse
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.screen.home.CourseMembership
import org.ntust.app.tigerduck.ui.screen.home.CourseSyncReconciler
import org.ntust.app.tigerduck.util.logSummary

/**
 * The backend's [rows] of [semester] another device marked as withdrawn from, kept as this phone's
 * once a pull has committed the term: the pull takes such a row off the term as any dropped one, unless
 * this phone's course selection has listed the course since, and one the term still holds is taken.
 */
internal suspend fun DataCache.followWithdrawn(semester: String, rows: List<ServerCourse>, signIn: SignIn) = withdrawnRows.follow(
    semester,
    rows.filter { it.isWithdrawn && CourseSyncReconciler.isFiled(it.moodleId, it.courseNo, semester) }.map(CourseMembership::toCourse),
    signIn,
)

/**
 * Whether [semester] holds no course here but one withdrawn from that the backend's [rows] do not
 * mark so. No upload of the term's courses tells it, as a term without any sends none, so a pull does,
 * and the background fetch that empties the term.
 *
 * Nothing is owed with the setting off, though the backend may hold marks from when it was on: it
 * clears one only as a roster lists the course in `courses` again, so an upload of an empty term with
 * `withdrawn_courses: []` changes nothing there. No pen pal is told of a mark.
 *
 * [withdrawn] are the ones an upload would send ([org.ntust.app.tigerduck.push.PushApiClient.withdrawnToUpload]).
 */
internal suspend fun DataCache.owesWithdrawn(semester: String, rows: List<ServerCourse>, withdrawn: List<Course>): Boolean {
    if (withdrawn.isEmpty() || loadCourses(semester).isNotEmpty()) return false
    val told = rows.filter { it.isWithdrawn }.mapTo(mutableSetOf()) { it.courseNo }
    return withdrawn.any { it.courseNo !in told }
}

/**
 * Sends the courses withdrawn from in [semester] when the backend is owed them ([owesWithdrawn]): with
 * no roster, and once by the upload ledger. [resend] sends them whatever the ledger holds: a
 * snapshot has no row of the term, so the backend dropped what it once accepted ([holdsTerm]).
 */
internal suspend fun PushApiClient.uploadOwedWithdrawn(
    dataCache: DataCache, semester: String, rows: List<ServerCourse>, signIn: SignIn, resend: Boolean = false,
) {
    if (!dataCache.owesWithdrawn(semester, rows, withdrawnToUpload(semester).orEmpty())) return
    try {
        val _ = uploadCourses(emptyList(), semester, signIn, resend = resend)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("HomeViewModel", "[Sync] $semester: upload of withdrawn courses failed: ${e.logSummary()}")
    }
}
