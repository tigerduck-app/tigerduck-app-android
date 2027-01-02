package org.ntust.app.tigerduck.ui.screen.home

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.ui.component.PAST_HALF_WAY
import org.ntust.app.tigerduck.ui.component.SHORT_OF_HALF_WAY
import org.ntust.app.tigerduck.ui.component.swipeAcross
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Date

/** A long press on a Home assignment row opens its menu, by its state (tigerduck-app-android#930). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AssignmentRowMenuTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val assignment = Assignment(
        assignmentId = "a1",
        courseNo = "CS1001301",
        courseName = "Calculus",
        title = "Homework 3",
        dueDate = Date(System.currentTimeMillis() + 86_400_000L),
        moodleUrl = "https://moodle2.ntust.edu.tw/mod/assign/view.php?id=890",
    )

    private val picked = mutableListOf<String>()

    private fun text(@StringRes id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun show(assignment: Assignment = this.assignment, isCourseIgnored: Boolean = false, canIgnoreCourse: Boolean = true) {
        showRow(assignment, isCourseIgnored, canIgnoreCourse)
        composeRule.onNodeWithText("Homework 3").performTouchInput { longClick() }
        composeRule.waitForIdle()
    }

    private fun showRow(assignment: Assignment = this.assignment, isCourseIgnored: Boolean = false, canIgnoreCourse: Boolean = true) {
        composeRule.setContent {
            SwipeableAssignmentRow(
                assignment = assignment,
                course = null,
                isIgnored = false,
                isCourseIgnored = isCourseIgnored,
                actions = HomeAssignmentActions(
                    open = { picked += "open" },
                    toggleIgnore = { picked += "ignore" },
                    toggleIgnoreCourse = { picked += "ignore course ${it.courseNo}" },
                    canIgnoreCourse = { canIgnoreCourse },
                    openInMoodle = { picked += "moodle ${it.assignmentId}" },
                ),
            )
        }
    }

    @Test
    fun `a swipe to the left ignores, and one to the right moves nothing`() {
        showRow()
        val row = composeRule.onNodeWithText("Homework 3")

        composeRule.mainClock.autoAdvance = false
        row.performTouchInput {
            down(centerLeft)
            repeat(10) { moveBy(percentOffset(0.09f, 0f)) }
        }
        composeRule.mainClock.advanceTimeBy(100)
        assertEquals("under the finger", 0f, row.fetchSemanticsNode().boundsInRoot.left)
        row.performTouchInput { up() }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), picked)

        row.performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(listOf("ignore"), picked)
    }

    @Test
    fun `the swipe ignores half way across`() {
        showRow()
        val row = composeRule.onNodeWithText("Homework 3")

        row.swipeAcross(-SHORT_OF_HALF_WAY)
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), picked)
        row.swipeAcross(-PAST_HALF_WAY)
        composeRule.waitForIdle()
        assertEquals(listOf("ignore"), picked)
    }

    private fun item(@StringRes id: Int) = composeRule.onNodeWithText(text(id))

    private fun tops(vararg ids: Int) = ids.map { item(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top }

    @Test
    fun `an open assignment's menu runs as iOS's`() {
        show()

        val tops = tops(
            R.string.assignment_ignore,
            R.string.action_open_in_moodle,
            R.string.assignment_ignore_course,
        )
        assertEquals(tops.sorted(), tops)
        assertEquals("a long press opens nothing", emptyList<String>(), picked)
    }

    @Test
    fun `the course's ignore sits under a divider, apart from the row's own actions, as iOS's`() {
        show()

        fun bounds(@StringRes id: Int) = item(id).fetchSemanticsNode().boundsInRoot
        assertEquals(
            "the row's own actions run on without one",
            bounds(R.string.assignment_ignore).bottom,
            bounds(R.string.action_open_in_moodle).top,
        )
        assertTrue(bounds(R.string.assignment_ignore_course).top > bounds(R.string.action_open_in_moodle).bottom)
    }

    @Test
    fun `ignoring the course asks nothing and closes the menu`() {
        show()

        item(R.string.assignment_ignore_course).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("ignore course CS1001301"), picked)
        item(R.string.assignment_ignore_course).assertDoesNotExist()
    }

    @Test
    fun `open in Moodle opens the assignment's page there`() {
        show()

        item(R.string.action_open_in_moodle).performClick()

        assertEquals(listOf("moodle a1"), picked)
    }

    @Test
    fun `a submitted assignment's menu offers only Moodle and its course`() {
        show(assignment.copy(isCompleted = true))

        item(R.string.action_open_in_moodle).assertIsDisplayed()
        item(R.string.assignment_ignore_course).assertIsDisplayed()
        item(R.string.assignment_ignore).assertDoesNotExist()
    }

    @Test
    fun `a row ignored with its course stops ignoring it from the menu`() {
        show(isCourseIgnored = true)

        item(R.string.assignment_ignore_course_undo).performClick()

        assertEquals(listOf("ignore course CS1001301"), picked)
    }
}
