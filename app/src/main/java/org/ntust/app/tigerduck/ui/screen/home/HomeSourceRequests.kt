// Home's requests of Moodle's enrolled courses and course selection's enrolled course numbers,
// each asked again while it fails for a moment, and its source's status recorded once, after the
// last attempt (#882): OK for an answer, failed with the last failure. Out of HomeViewModel, whose
// fetch had no room for the retries.

package org.ntust.app.tigerduck.ui.screen.home

import android.util.Log
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.network.CourseService
import org.ntust.app.tigerduck.network.MoodleService
import org.ntust.app.tigerduck.network.model.MoodleEnrolledCourse
import org.ntust.app.tigerduck.ui.component.ServerFailureSimulator
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.ServerStatus
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.ntust.app.tigerduck.ui.component.retryingOrNull
import org.ntust.app.tigerduck.util.logSummary

private const val TAG = "HomeViewModel"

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

/** Course selection's enrolled course numbers, which its status then says, or null once asking failed. */
internal suspend fun enrolledCourseNos(courseService: CourseService, studentId: String, password: String): List<String>? =
    retryingOrNull(
        ServerKind.COURSE_SELECTION,
        failed = { e ->
            ServerStatusTracker.set(ServerStatus.FAILED, ServerKind.COURSE_SELECTION)
            Log.e(TAG, "Failed to fetch enrolled course numbers: ${e.logSummary()}")
        },
    ) {
        if (BuildConfig.DEBUG) ServerFailureSimulator.check(ServerKind.COURSE_SELECTION)
        courseService.fetchEnrolledCourseNos(studentId, password)
    }?.also { ServerStatusTracker.set(ServerStatus.OK, ServerKind.COURSE_SELECTION) }
