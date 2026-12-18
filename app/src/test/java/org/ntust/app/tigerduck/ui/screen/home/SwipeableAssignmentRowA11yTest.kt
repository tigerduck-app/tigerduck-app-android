package org.ntust.app.tigerduck.ui.screen.home

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Date

/**
 * A Home assignment row's menu, its swipes among it, offered to TalkBack and
 * other accessibility services as actions, since they cannot drag or long
 * press, as iOS offers VoiceOver its menu's rows; only those the row's state
 * offers (tigerduck-app-android#930).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SwipeableAssignmentRowA11yTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val assignment = Assignment(
        assignmentId = "a1",
        courseNo = "CS1001301",
        courseName = "Calculus",
        title = "Homework 3",
        dueDate = Date(System.currentTimeMillis() + 86_400_000L),
    )

    private var marked = 0
    private var ignored = 0
    private var coursesIgnored = 0
    private var moodleOpened = 0

    private fun text(@StringRes id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun show(
        isIgnored: Boolean = false,
        isMarkedCompleted: Boolean = false,
        isCourseIgnored: Boolean = false,
        assignment: Assignment = this.assignment,
    ) {
        composeRule.setContent {
            SwipeableAssignmentRow(
                assignment = assignment,
                course = null,
                isIgnored = isIgnored,
                isMarkedCompleted = isMarkedCompleted,
                isCourseIgnored = isCourseIgnored,
                actions = HomeAssignmentActions(
                    open = {},
                    toggleIgnore = { ignored++ },
                    toggleMarkDone = { marked++ },
                    toggleIgnoreCourse = { coursesIgnored++ },
                    canIgnoreCourse = { true },
                    openInMoodle = { moodleOpened++ },
                ),
            )
        }
    }

    private fun actions() = composeRule.onNodeWithText("Homework 3", useUnmergedTree = false)
        .fetchSemanticsNode()
        .config
        .getOrNull(SemanticsActions.CustomActions)
        .orEmpty()

    @Test
    fun `the row offers its menu's actions, in the menu's order`() {
        show(assignment = assignment.copy(moodleUrl = "https://moodle2.ntust.edu.tw/mod/assign/view.php?id=890"))

        val actions = actions()
        assertEquals(
            listOf(
                text(R.string.assignment_mark_complete),
                text(R.string.assignment_ignore),
                text(R.string.action_open_in_moodle),
                text(R.string.assignment_ignore_course),
            ),
            actions.map { it.label },
        )
        actions.forEach { val _ = it.action() }
        composeRule.waitForIdle()

        assertEquals(listOf(1, 1, 1, 1), listOf(marked, ignored, moodleOpened, coursesIgnored))
    }

    @Test
    fun `a marked row offers to undo the mark, or ignore it instead`() {
        show(isMarkedCompleted = true)

        assertEquals(
            listOf(text(R.string.assignment_mark_complete_undo), text(R.string.assignment_ignore), text(R.string.assignment_ignore_course)),
            actions().map { it.label },
        )
    }

    @Test
    fun `an ignored row offers to mark it done instead, or stop ignoring it`() {
        show(isIgnored = true)

        assertEquals(
            listOf(text(R.string.assignment_mark_complete), text(R.string.assignment_ignore_undo), text(R.string.assignment_ignore_course)),
            actions().map { it.label },
        )
    }

    @Test
    fun `a row ignored with its course offers only to stop ignoring the course`() {
        show(isCourseIgnored = true)

        assertEquals(listOf(text(R.string.assignment_ignore_course_undo)), actions().map { it.label })
    }

    @Test
    fun `a submitted row offers no mark of its own, whatever marks it holds`() {
        show(isMarkedCompleted = true, assignment = assignment.copy(isCompleted = true))

        assertEquals(listOf(text(R.string.assignment_ignore_course)), actions().map { it.label })
    }

    @Test
    fun `TalkBack's long press opens the row's menu, named as more actions`() {
        show(isCourseIgnored = true)

        val longClick = composeRule.onNodeWithText("Homework 3").fetchSemanticsNode()
            .config.getOrNull(SemanticsActions.OnLongClick)
        assertEquals(text(R.string.action_more_actions), longClick?.label)
    }

    @Test
    fun `a row with a Moodle page is a button`() {
        show(assignment = assignment.copy(moodleUrl = "https://moodle2.ntust.edu.tw/mod/assign/view.php?id=890"))

        composeRule.onNodeWithText("Homework 3").assertHasClickAction()
    }

    @Test
    fun `a row Moodle gave no address is a button too, and keeps its actions`() {
        // The tap opens the assignment's page in the app, which needs no link
        // from Moodle; only the page's own button opens Moodle (#313). The
        // row still reads as one element, with its swipes.
        show()

        composeRule.onNodeWithText("Homework 3").assertHasClickAction()
        assertEquals(
            listOf(text(R.string.assignment_mark_complete), text(R.string.assignment_ignore), text(R.string.assignment_ignore_course)),
            actions().map { it.label },
        )
    }

    @Test
    fun `a row with no due date shows a dash for its time, which TalkBack skips`() {
        show(assignment = assignment.copy(dueDate = null))

        composeRule.onNodeWithText("—", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(
            listOf("Homework 3", "Calculus • CS1001301"),
            composeRule.onNodeWithText("Homework 3").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
    }
}
