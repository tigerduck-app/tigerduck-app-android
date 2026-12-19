package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.moodle.MoodleAssignmentEntry
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.model.moodle.MoodleAssignmentRecord
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.util.testSignIn
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Date

/**
 * An open assignment page's heading follows the class table as it is saved: a rename, or a course
 * a sync brings in, renames the heading at once, though the assignment's term stays the same.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AssignmentClassTablesTest {
    private val context = RuntimeEnvironment.getApplication()
    private val cache = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), AppPreferences(context)))

    private val entry = MoodleAssignmentEntry(
        MoodleAssignmentRecord(
            assignId = 701, cmid = 9801, courseId = 20119, name = "HW 1", dueDate = 0L, cutoffDate = 0,
            allowSubmissionsFrom = 0, intro = "", introAttachments = emptyList(), noSubmissions = false, teamSubmission = false,
        ),
        Assignment(
            assignmentId = "701", courseNo = "CS3005301", courseName = "Data Structures", title = "HW 1",
            dueDate = Date(0L), semester = TERM,
        ),
    )

    /** The headings an open page shows, one for each class table it reads. */
    private fun headings(block: suspend (Channel<String>) -> Unit) = runBlocking {
        withTimeout(10_000) {
            val shown = Channel<String>(Channel.UNLIMITED)
            val page = launch {
                AssignmentCourseName.classTables(MutableStateFlow(TERM), cache.coursesVersion) { term ->
                    if (term != null) cache.loadCourses(term) else cache.loadCourses()
                }.collect { shown.send(AssignmentCourseName.of(entry, emptyList(), emptyList(), it)) }
            }
            block(shown)
            page.cancel()
        }
    }

    @Test
    fun `a rename saved while the page is open renames its heading`() {
        runBlocking { cache.saveCourses(listOf(Course(courseNo = "CS3005301", courseName = "資料結構")), TERM, testSignIn()) }

        headings { shown ->
            assertEquals("資料結構", shown.receive())
            cache.saveCourses(listOf(Course(courseNo = "CS3005301", courseName = "資料結構", customCourseName = "DS")), TERM, testSignIn())
            assertEquals("DS", shown.receive())
        }
    }

    @Test
    fun `a course a sync brings in while the page is open names its heading`() {
        headings { shown ->
            assertEquals("the name the assignment came with", "Data Structures", shown.receive())
            cache.saveCourses(listOf(Course(courseNo = "CS3005301", courseName = "資料結構")), TERM, testSignIn())
            assertEquals("資料結構", shown.receive())
        }
    }

    private companion object {
        const val TERM = "1151"
    }
}
