package org.ntust.app.tigerduck.ui.component

import org.junit.Assert.assertNotEquals
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
import org.robolectric.annotation.GraphicsMode
import java.util.Date

/**
 * A Home row with both times, as iOS's 899e3976: the time left beside the title, centred on it,
 * and the date beside the course, on its line, with the state in the corner.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w480dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssignmentItemPairedTimesTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val calculus = Course(courseNo = "CS1001", courseName = "Calculus")
    private val future = Date(4_102_444_800_000) // 2100
    private val past = Date(1_577_932_200_000) // 2020

    private fun homework(due: Date) = Assignment(
        assignmentId = "1",
        courseNo = calculus.courseNo,
        courseName = calculus.courseName,
        title = "Homework 1: read chapters three to five and write a summary of each",
        dueDate = due,
    )

    /** The row in a 360 wide box, at density 1 so a dp is a pixel. */
    private fun show(assignment: Assignment) = show { AssignmentItem(assignment, course = calculus, onClick = {}) }

    private fun show(row: @Composable () -> Unit) {
        composeRule.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                CompositionLocalProvider(
                    LocalVisualStylePolicy provides VisualStylePolicy(VisualPreset.TigerDuck),
                    LocalDensity provides Density(1f, 1f),
                ) {
                    Box(Modifier.width(360.dp).background(MaterialTheme.colorScheme.surface)) {
                        row()
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun bounds(text: String): Rect =
        composeRule.onAllNodesWithText(text, useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot

    private fun relative(): String = composeRule.activity.getString(
        R.string.assignment_time_days_with_suffix,
        resolveRelativeTime(future, Date()).value,
        composeRule.activity.getString(R.string.assignment_time_suffix_later),
    )

    @Test
    fun `a time still to come reads its time left beside the title, centred on it`() {
        show(homework(future))

        val title = bounds(homework(future).title)
        val left = bounds(relative())
        assertTrue("the time left is not beside the title: $left, title $title", left.left >= title.right)
        assertEquals("the time left is not centred on the title", title.center.y, left.center.y, 0.5f)
    }

    @Test
    fun `its date sits on the course line, at the row's end`() {
        show(homework(future))

        val course = bounds(calculus.courseName)
        val date = bounds(drawnDue(future))
        val left = bounds(relative())
        assertTrue("the date is not beside the course: $date, course $course", date.left >= course.right)
        assertEquals("the date is not on the course line", course.bottom, date.bottom, 0.5f)
        assertEquals("the date is not at the row's end", left.right, date.right, 0.5f)
    }

    @Test
    fun `TalkBack still reads the title, the course, then the times`() {
        show(homework(future))

        val spoken = composeRule.onAllNodesWithText(homework(future).title).onFirst().fetchSemanticsNode()
            .config[SemanticsProperties.Text].map { it.text }
        assertEquals(
            listOf(homework(future).title, calculus.courseName, "${relative()}, ${spokenDue(future)}"),
            spoken,
        )
    }

    @Test
    fun `a past time keeps its date on the course line, and the title the whole line above`() {
        show(homework(past))

        val title = bounds(homework(past).title)
        val course = bounds(calculus.courseName)
        val date = bounds(drawnDue(past))
        assertEquals("the title does not reach the row's end", 360f - 16f, title.right, 0.5f)
        assertEquals("the date is not on the course line", course.bottom, date.bottom, 0.5f)
        assertEquals("the date is not at the row's end", 360f - 16f, date.right, 0.5f)
    }

    /** iOS's AssignmentRibbonScreenTests: the corner's own color, and none for an open assignment. */
    @Test
    fun `the corner says the state`() {
        val assignment = mutableStateOf(homework(past))
        var ignored by mutableStateOf(false)
        show { AssignmentItem(assignment.value, course = calculus, isIgnored = ignored, onClick = {}) }

        fun corner(): Color = composeRule.onRoot().captureToImage().toPixelMap()[357, 2]
        assertEquals(AssignmentRibbon.Tone.OVERDUE.color(isDark = false), corner())
        assignment.value = homework(past).copy(isCompleted = true, submittedAt = Date(past.time - 1))
        assertEquals(AssignmentRibbon.Tone.DONE.color(isDark = false), corner())
        assignment.value = homework(past).copy(isCompleted = true, submittedAt = Date(past.time + 60_000))
        assertEquals(AssignmentRibbon.Tone.LATE.color(isDark = false), corner())
        assignment.value = homework(future)
        assertEquals(lightColorScheme().surface, corner())
        ignored = true
        assertNotEquals(lightColorScheme().surface, corner())
    }
}
