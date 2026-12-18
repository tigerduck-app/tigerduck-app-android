package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.VisualPreset
import org.ntust.app.tigerduck.ui.theme.VisualStylePolicy
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date

/** Home's row names an assignment's course by its name alone, without its number (tigerduck-app 532781f7). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AssignmentItemCourseNameTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val assignment = Assignment(
        assignmentId = "1",
        courseNo = "CS1001301",
        courseName = "計算機概論",
        title = "Homework 1",
        dueDate = Date(4_102_444_800_000),
    )

    private fun show(course: Course?) {
        composeRule.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                CompositionLocalProvider(LocalVisualStylePolicy provides VisualStylePolicy(VisualPreset.TigerDuck)) {
                    AssignmentItem(assignment, course = course)
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `the course is named without its number`() {
        show(course = null)

        composeRule.onNodeWithText("計算機概論").assertExists()
        composeRule.onAllNodesWithText("CS1001301", substring = true).assertCountEquals(0)
    }

    @Test
    fun `the class table's name for the course wins, a rename included, still without its number`() {
        show(course = Course(courseNo = "CS1001301", courseName = "計概", customCourseName = "Intro"))

        composeRule.onNodeWithText("Intro").assertExists()
        composeRule.onAllNodesWithText("CS1001301", substring = true).assertCountEquals(0)
    }

    @Test
    fun `another course on the class table does not name this one`() {
        show(course = Course(courseNo = "MA1001301", courseName = "微積分"))

        composeRule.onNodeWithText("計算機概論").assertExists()
    }
}
