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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.Course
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
        roster: Course? = null,
    ) {
        composeRule.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                CompositionLocalProvider(LocalVisualStylePolicy provides VisualStylePolicy(VisualPreset.TigerDuck)) {
                    AssignmentItem(
                        assignment,
                        course = roster,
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

    /** What TalkBack reads of the row, which says no state of its own. */
    private fun spoken(): List<String> {
        val row = composeRule.onNodeWithText("Homework 1").fetchSemanticsNode().config
        assertEquals(null, row.getOrNull(SemanticsProperties.StateDescription))
        return row.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    }

    private val course = listOf("Homework 1", "Calculus")

    /** The relative line as drawn, without its star: the one node of it, not the times' spoken whole. */
    private fun drawnRelative(): String = composeRule.onAllNodesWithText(later, substring = true, useUnmergedTree = true)
        .fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].single().text }
        .single { ", " !in it }.removeSuffix(HAND_SET_MARK)

    @Test
    fun `an overdue assignment shows only its due date and time`() {
        show(assignment(past))

        composeRule.onNodeWithText(formatAbsolute(past), useUnmergedTree = true).assertExists()
        composeRule.onAllNodesWithText(ago, substring = true, useUnmergedTree = true).assertCountEquals(0)
        composeRule.onAllNodesWithText(text(R.string.assignment_status_overdue), useUnmergedTree = true).assertCountEquals(0)
        assertEquals(course + "${formatAbsolute(past)}, ${text(R.string.assignment_status_overdue)}", spoken())
    }

    @Test
    fun `an assignment still to come shows how long until it over when it is`() {
        show(assignment(future))

        val relative = drawnRelative()
        composeRule.onNodeWithText(formatAbsolute(future), useUnmergedTree = true).assertExists()
        assertEquals(course + "$relative, ${formatAbsolute(future)}", spoken())
    }

    @Test
    fun `a submitted assignment shows no status word, only its time, with no star`() {
        show(assignment(past, submitted = true, submittedAt = past), marked = true)

        composeRule.onNodeWithText(formatAbsolute(past), useUnmergedTree = true).assertExists()
        composeRule.onAllNodesWithText(HAND_SET_MARK, substring = true, useUnmergedTree = true).assertCountEquals(0)
        composeRule.onAllNodesWithText(text(R.string.assignment_status_submitted), useUnmergedTree = true).assertCountEquals(0)
        assertEquals(course + "${formatAbsolute(past)}, ${text(R.string.assignment_status_submitted)}", spoken())
    }

    @Test
    fun `an ignored assignment says so after its times, which TalkBack hears without the star`() {
        show(assignment(future), ignored = true)

        val relative = drawnRelative()
        assertEquals(
            course + "$relative, ${formatAbsolute(future)}, ${text(R.string.assignment_filter_ignored)}",
            spoken(),
        )
        // Drawn with the star on both lines, and no word.
        composeRule.onNodeWithText(formatAbsolute(future) + HAND_SET_MARK, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(relative + HAND_SET_MARK, useUnmergedTree = true).assertExists()
        composeRule.onAllNodesWithText(text(R.string.assignment_filter_ignored), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `marked done says so to TalkBack, and that it is past due`() {
        show(assignment(past), marked = true)

        composeRule.onNodeWithText(formatAbsolute(past) + HAND_SET_MARK, useUnmergedTree = true).assertExists()
        assertEquals(
            course + listOf(formatAbsolute(past), text(R.string.assignment_mark_complete), text(R.string.assignment_status_overdue))
                .joinToString(", "),
            spoken(),
        )
    }

    @Test
    fun `an assignment ignored with its course says it is ignored`() {
        show(assignment(past), courseIgnored = true)

        composeRule.onNodeWithText(formatAbsolute(past) + HAND_SET_MARK, useUnmergedTree = true).assertExists()
        assertEquals(
            course + listOf(formatAbsolute(past), text(R.string.assignment_filter_ignored), text(R.string.assignment_status_overdue))
                .joinToString(", "),
            spoken(),
        )
    }

    @Test
    fun `a submitted assignment with no due date shows when it was handed in`() {
        show(assignment(due = null, submitted = true, submittedAt = past))

        composeRule.onNodeWithText(formatAbsolute(past), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `an undated assignment's dash is left out of what TalkBack reads, its state kept`() {
        show(assignment(due = null), ignored = true)

        composeRule.onNodeWithText(NO_DUE_DATE + HAND_SET_MARK, useUnmergedTree = true).assertExists()
        assertEquals(course + text(R.string.assignment_filter_ignored), spoken())
    }

    /** As iOS's 532781f7: the course line is the course's name alone, without its number. */
    @Test
    fun `the course line names the course alone`() {
        show(assignment(past))

        assertEquals("Calculus", spoken()[1])
    }

    @Test
    fun `the course line takes the class table's name for the course`() {
        show(assignment(past), roster = Course(courseNo = "CS1001", courseName = "Calculus", customCourseName = "Calc"))

        assertEquals("Calc", spoken()[1])
    }

    /** As iOS's: an ignored row's gray is the course line's secondary text color, not a gray of its own. */
    @Test
    fun `each tone has its color, the primary one the title's and the gray one the course line's`() {
        val primary = Color(0xFF101010)
        val secondary = Color(0x99101010)
        assertEquals(primary, dueTimeColor(DueTimeTone.PRIMARY, primary, secondary))
        assertEquals(Color(0xFF34C759), dueTimeColor(DueTimeTone.GREEN, primary, secondary))
        assertEquals(Color(0xFFFF9500), dueTimeColor(DueTimeTone.ORANGE, primary, secondary))
        assertEquals(Color(0xFFFF3B30), dueTimeColor(DueTimeTone.RED, primary, secondary))
        assertEquals(Color(0xFFFF3B30), dueTimeColor(DueTimeTone.RED_BOLD, primary, secondary))
        assertEquals(secondary, dueTimeColor(DueTimeTone.GRAY, primary, secondary))
    }
}
