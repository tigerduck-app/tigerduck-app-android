package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
 * The time Home's row shows (tigerduck-app-android#930): still to come, how long until it over
 * when it is; gone by, only when it was; a `*` after each line for a state set by hand; and no
 * status word, as the time's color says the state, which TalkBack hears as the row's state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AssignmentItemDueTimeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val past = Date(1_577_932_200_000) // 2020-01-02 10:30 in Taipei, long past
    private val future = Date(4_102_444_800_000) // 2100

    private fun assignment(due: Date?, submitted: Boolean = false, submittedAt: Date? = null) = Assignment(
        assignmentId = "1",
        courseNo = "CS1001",
        courseName = "Calculus",
        title = "Homework 1",
        dueDate = due,
        isCompleted = submitted,
        submittedAt = submittedAt,
    )

    private fun show(
        assignment: Assignment,
        ignored: Boolean = false,
        marked: Boolean = false,
        courseIgnored: Boolean = false,
    ) {
        composeRule.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                CompositionLocalProvider(LocalVisualStylePolicy provides VisualStylePolicy(VisualPreset.TigerDuck)) {
                    AssignmentItem(
                        assignment,
                        markedCompleted = marked,
                        isIgnored = ignored,
                        isCourseIgnored = courseIgnored,
                        onClick = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun text(id: Int) = composeRule.activity.getString(id)
    private val ago get() = text(R.string.assignment_time_suffix_ago)
    private val later get() = text(R.string.assignment_time_suffix_later)

    private fun rowState(): String? = composeRule.onNodeWithText("Homework 1").fetchSemanticsNode()
        .config.getOrNull(SemanticsProperties.StateDescription)

    @Test
    fun `an overdue assignment shows only its due date and time`() {
        show(assignment(past))

        composeRule.onNodeWithText(formatAbsolute(past)).assertExists()
        composeRule.onAllNodesWithText(ago, substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText(text(R.string.assignment_status_overdue)).assertCountEquals(0)
        assertEquals(text(R.string.assignment_status_overdue), rowState())
    }

    @Test
    fun `an assignment still to come shows how long until it over when it is`() {
        show(assignment(future))

        composeRule.onNodeWithText(later, substring = true).assertExists()
        composeRule.onNodeWithText(formatAbsolute(future)).assertExists()
        assertEquals(null, rowState())
    }

    @Test
    fun `a submitted assignment shows no status word, only its time, with no star`() {
        show(assignment(past, submitted = true, submittedAt = past), marked = true)

        composeRule.onNodeWithText(formatAbsolute(past)).assertExists()
        composeRule.onAllNodesWithText(HAND_SET_MARK, substring = true, useUnmergedTree = true).assertCountEquals(0)
        composeRule.onAllNodesWithText(text(R.string.assignment_status_submitted)).assertCountEquals(0)
        assertEquals(text(R.string.assignment_status_submitted), rowState())
    }

    @Test
    fun `an ignored assignment says so to TalkBack, which hears its times without the star`() {
        show(assignment(future), ignored = true)

        composeRule.onAllNodesWithText(text(R.string.assignment_filter_ignored)).assertCountEquals(0)
        assertEquals(text(R.string.sync_conflict_status_ignored), rowState())
        val spoken = composeRule.onNodeWithText("Homework 1").fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertEquals(listOf("Homework 1", "Calculus • CS1001"), spoken.take(2))
        assertTrue(spoken[2], spoken[2].endsWith(later))
        assertEquals(formatAbsolute(future), spoken.last())
        assertTrue(spoken.none { it.contains(HAND_SET_MARK) })
        // Drawn with the star on both lines.
        composeRule.onNodeWithText(formatAbsolute(future) + HAND_SET_MARK, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(spoken[2] + HAND_SET_MARK, useUnmergedTree = true).assertExists()
    }

    @Test
    fun `marked done says so to TalkBack`() {
        show(assignment(past), marked = true)

        composeRule.onNodeWithText(formatAbsolute(past) + HAND_SET_MARK, useUnmergedTree = true).assertExists()
        assertEquals(text(R.string.sync_conflict_status_completed), rowState())
    }

    @Test
    fun `an assignment ignored with its course says it is ignored`() {
        show(assignment(past), courseIgnored = true)

        composeRule.onNodeWithText(formatAbsolute(past) + HAND_SET_MARK, useUnmergedTree = true).assertExists()
        assertEquals(text(R.string.sync_conflict_status_ignored), rowState())
    }

    @Test
    fun `a submitted assignment with no due date shows when it was handed in`() {
        show(assignment(due = null, submitted = true, submittedAt = past))

        composeRule.onNodeWithText(formatAbsolute(past)).assertExists()
    }

    @Test
    fun `an undated assignment's dash is left out of what TalkBack reads`() {
        show(assignment(due = null), ignored = true)

        composeRule.onNodeWithText(NO_DUE_DATE + HAND_SET_MARK, useUnmergedTree = true).assertExists()
        val spoken = composeRule.onNodeWithText("Homework 1").fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertEquals(listOf("Homework 1", "Calculus • CS1001"), spoken)
    }

    @Test
    fun `each tone has its color, the primary one the title's`() {
        val primary = Color(0xFF101010)
        assertEquals(primary, dueTimeColor(DueTimeTone.PRIMARY, primary))
        assertEquals(Color(0xFF34C759), dueTimeColor(DueTimeTone.GREEN, primary))
        assertEquals(Color(0xFFFF9500), dueTimeColor(DueTimeTone.ORANGE, primary))
        assertEquals(Color(0xFFFF3B30), dueTimeColor(DueTimeTone.RED, primary))
        assertEquals(Color(0xFFFF3B30), dueTimeColor(DueTimeTone.RED_BOLD, primary))
        assertEquals(Color(0xFF8E8E93), dueTimeColor(DueTimeTone.GRAY, primary))
    }
}
