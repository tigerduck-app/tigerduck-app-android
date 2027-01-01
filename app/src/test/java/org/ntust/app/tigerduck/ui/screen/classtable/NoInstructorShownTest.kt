package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.shared.Course
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A course with no teacher, as QueryCourse sends one it has not staffed yet (115-2's AI6002301)
 * and as a hand-added course is: the course detail keeps its instructor row and shows the dash,
 * as the iPhone's does, and an Add course result's line shows the dash in the teacher's place
 * rather than nothing between two "·"s. Made-up names.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class NoInstructorShownTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun string(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun detail(instructor: String) = composeRule.setContent {
        Column {
            CourseDetailContent(
                course = Course(courseNo = "AI6002301", courseName = "Made-up Seminar", instructor = instructor),
                title = "Made-up Seminar",
                classroom = "IB-505",
                timeRange = "14:20\u202F–\u200917:20",
                assignments = emptyList(),
                onRename = null,
                onOpenInMoodle = null,
            )
        }
    }

    private val instructorLabel get() = string(R.string.course_detail_instructor_label)

    // With a room and a time on the cards, the row's dash is the only one on the page.
    @Test
    fun `the detail of a course with no teacher keeps the row and shows the dash`() {
        detail(instructor = "")

        composeRule.onNodeWithText(instructorLabel).assertExists()
        composeRule.onNodeWithText(NO_VALUE).assertExists()
    }

    @Test
    fun `a blank teacher is none too`() {
        detail(instructor = "  ")

        composeRule.onNodeWithText(instructorLabel).assertExists()
        composeRule.onNodeWithText(NO_VALUE).assertExists()
    }

    @Test
    fun `the detail of a course with a teacher names them`() {
        detail(instructor = "Made-up Teacher")

        composeRule.onNode(hasText(instructorLabel) and hasText("Made-up Teacher")).assertExists()
        composeRule.onNodeWithText(NO_VALUE).assertDoesNotExist()
    }

    private fun group(instructor: String) = AddCourseGroup(
        courseNo = "AI6002301", courseName = "Made-up Seminar", instructor = instructor, credits = 3f, classroom = "",
        enrolledCount = 0, maxCount = 30, schedule = mapOf(2 to listOf("6")), classroomMap = emptyMap(), nodeDisplay = "T6",
        dimension = null, allYear = null, requireOption = null,
    )

    private fun result(instructor: String) = composeRule.setContent {
        AddCourseResultRow(
            AddCourseShown(group(instructor), conflicts = emptyList()),
            AddCourseNames("Made-up Seminar", instructor, "Made-up Seminar"),
            AddCourseRowState.Addable,
            onTap = {},
        )
    }

    @Test
    fun `an Add course result with no teacher shows the dash in the teacher's place`() {
        result(instructor = "")

        composeRule.onNodeWithText(string(R.string.add_course_result_meta, "AI6002301", NO_VALUE, "3")).assertExists()
    }

    @Test
    fun `an Add course result with a teacher names them between`() {
        result(instructor = "Made-up Teacher")

        composeRule.onNodeWithText(string(R.string.add_course_result_meta, "AI6002301", "Made-up Teacher", "3")).assertExists()
    }
}
