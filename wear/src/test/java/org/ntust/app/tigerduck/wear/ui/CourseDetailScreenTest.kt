package org.ntust.app.tigerduck.wear.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.wear.compose.material3.MaterialTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.wear.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The watch's course detail: a course with no teacher, as QueryCourse sends one it has not staffed
 * yet and as a hand-added course is, keeps its instructor row and shows the dash, as the phone's
 * detail and the iPhone's do; so does one with no room. Made-up names.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class CourseDetailScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val instructorLabel get() = RuntimeEnvironment.getApplication().getString(R.string.watch_course_instructor_label)

    private val roomLabel get() = RuntimeEnvironment.getApplication().getString(R.string.watch_course_classroom_label)

    private fun show(instructor: String, room: String = "IB-505") = rule.setContent {
        MaterialTheme {
            CourseDetailScreen(Course.fromSchedule("AI6002301", "Made-up Seminar", instructor = instructor, classroom = room))
        }
    }

    @Test
    fun `a course with no teacher keeps the row and shows the dash`() {
        show(instructor = " ")

        rule.onNodeWithText(instructorLabel).assertExists()
        rule.onNodeWithText("—").assertExists()
        rule.onNodeWithText("IB-505").assertExists()
    }

    @Test
    fun `a course with no room shows the dash for it`() {
        show(instructor = "Made-up Teacher", room = "")

        rule.onNodeWithText(roomLabel).assertExists()
        rule.onNodeWithText("—").assertExists()
    }

    @Test
    fun `a course with a teacher names them`() {
        show(instructor = "Made-up Teacher")

        rule.onNodeWithText(instructorLabel).assertExists()
        rule.onNodeWithText("Made-up Teacher").assertExists()
    }
}
