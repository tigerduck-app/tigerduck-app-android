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
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.VisualPreset
import org.ntust.app.tigerduck.ui.theme.VisualStylePolicy
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date

/**
 * The due time Home's row shows: past due, the date and time, whatever the status, as iOS
 * `SDAssignment.dueLabel` (`absolute || dueDate < now`); still to come, how long until it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AssignmentItemDueTimeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun assignment(due: Date, submitted: Boolean = false) = Assignment(
        assignmentId = "1",
        courseNo = "CS1001",
        courseName = "Calculus",
        title = "Homework 1",
        dueDate = due,
        isCompleted = submitted,
    )

    private fun show(assignment: Assignment) {
        composeRule.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                CompositionLocalProvider(LocalVisualStylePolicy provides VisualStylePolicy(VisualPreset.TigerDuck)) {
                    AssignmentItem(assignment)
                }
            }
        }
        composeRule.waitForIdle()
    }

    private val ago get() = composeRule.activity.getString(R.string.assignment_time_suffix_ago)
    private val later get() = composeRule.activity.getString(R.string.assignment_time_suffix_later)

    @Test
    fun `an overdue assignment nobody submitted, marked or ignored shows its due date and time`() {
        val due = Date(1_577_932_200_000) // 2020-01-02 10:30 in Taipei, long past
        show(assignment(due))

        composeRule.onNodeWithText(formatAbsolute(due)).assertExists()
        composeRule.onAllNodesWithText(ago, substring = true).assertCountEquals(0)
    }

    @Test
    fun `an assignment still to come shows how long until it`() {
        val due = Date(4_102_444_800_000) // 2100
        show(assignment(due))

        composeRule.onNodeWithText(later, substring = true).assertExists()
        composeRule.onAllNodesWithText(formatAbsolute(due)).assertCountEquals(0)
    }
}
