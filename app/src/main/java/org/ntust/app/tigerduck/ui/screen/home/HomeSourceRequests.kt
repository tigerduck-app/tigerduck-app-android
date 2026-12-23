// Home's requests of Moodle's enrolled courses and course selection's enrolled course numbers,
// each asked again while it fails for a moment, and its source's status recorded once, after the
// last attempt (#882): OK for an answer, failed with the last failure. Out of HomeViewModel, whose
// fetch had no room for the retries.

package org.ntust.app.tigerduck.ui.screen.home

import android.util.Log
import kotlinx.coroutines.CancellationException
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.network.CourseService
import org.ntust.app.tigerduck.network.ListedCourses
import org.ntust.app.tigerduck.network.MoodleService
import org.ntust.app.tigerduck.network.model.MoodleEnrolledCourse
import org.ntust.app.tigerduck.ui.component.ServerFailureSimulator
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.ServerStatus
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.ntust.app.tigerduck.ui.component.retryingOrNull
import org.ntust.app.tigerduck.util.logSummary

private const val TAG = "HomeViewModel"

/**
 * Whether the school sign-in ahead of course selection, [signIn], got through. One that did not is
 * course selection's failure, red at once and not asked again: it may have posted the stored
 * password, which is never sent twice. It used to leave the source as it was, so a course
 * selection that could not be reached showed no dot.
 */
internal suspend fun signedInForCourseSelection(signIn: suspend () -> Boolean): Boolean {
    val signedIn = try {
        signIn()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Sign-in for course selection failed: ${e.logSummary()}")
        false
    }
    if (!signedIn) ServerStatusTracker.set(ServerStatus.FAILED, ServerKind.COURSE_SELECTION)
    return signedIn
}

/** Moodle's enrolled courses, or null once asking failed, which Moodle's status then says. */
internal suspend fun enrolledMoodleCourses(moodleService: MoodleService): List<MoodleEnrolledCourse>? =
    retryingOrNull(
        ServerKind.MOODLE,
        failed = { e ->
            ServerStatusTracker.moodleFailed(e)
            Log.e(TAG, "Failed to fetch Moodle enrolled courses: ${e.logSummary()}")
        },
    ) {
        if (BuildConfig.DEBUG) ServerFailureSimulator.check(ServerKind.MOODLE)
        moodleService.fetchEnrolledCourses()
    }

/** Course selection's enrolled course numbers of [semester], which its status then says, or null once asking failed. */
internal suspend fun enrolledCourseNos(courseService: CourseService, studentId: String, password: String, semester: String): ListedCourses? =
    retryingOrNull(
        ServerKind.COURSE_SELECTION,
        failed = { e ->
            ServerStatusTracker.set(ServerStatus.FAILED, ServerKind.COURSE_SELECTION)
            Log.e(TAG, "Failed to fetch enrolled course numbers: ${e.logSummary()}")
        },
    ) {
        if (BuildConfig.DEBUG) ServerFailureSimulator.check(ServerKind.COURSE_SELECTION)
        courseService.fetchEnrolledCourseNos(studentId, password, semester)
    }?.also { ServerStatusTracker.set(ServerStatus.OK, ServerKind.COURSE_SELECTION) }
