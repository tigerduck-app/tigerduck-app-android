package org.ntust.app.tigerduck.ui.component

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.ntust.app.tigerduck.ui.theme.VisualPreset
import org.ntust.app.tigerduck.ui.theme.VisualStylePolicy
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Date
import kotlin.math.abs

/**
 * Home's assignment row at the largest font sizes: the time goes under the
 * title, at its start, the title keeps the row's width, and the course's bar
 * spans the row, as on iOS. Below them the row is as it was.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application, and a window wider than the row.
@Config(application = Application::class, qualifiers = "w480dp-h800dp")
// Real drawing and text, so the bar's pixels and the lines' widths are real.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssignmentItemLargeTextTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val calculus = Course(courseNo = "CS1001", courseName = "Calculus")

    private val homework = Assignment(
        assignmentId = "1",
        courseNo = calculus.courseNo,
        courseName = calculus.courseName,
        title = "Homework 1: read chapters three to five and write a summary of each",
        dueDate = Date.from(Instant.parse("2026-12-30T15:59:00Z")),
    )

    // Still to come, so the time is two lines: how long until it, over when it is.
    private val dueAt = "12/30 23:59"

    // Names long enough to wrap well past two lines in the row.
    private val longCourse = Course(courseNo = "CS1001", courseName = "Introduction to the Theory and Practice of Computer Programming".repeat(2))
    private val longHomework = homework.copy(title = homework.title.repeat(3), courseName = longCourse.courseName)

    /** The row in a 360 wide box, at density 1 so a dp is a pixel, and at [fontScale]. */
    private fun show(fontScale: Float, assignment: Assignment = homework, course: Course = calculus, grade: MoodleGradeItem? = null) {
        composeRule.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                CompositionLocalProvider(
                    LocalVisualStylePolicy provides VisualStylePolicy(VisualPreset.TigerDuck),
                    LocalDensity provides Density(1f, fontScale),
                    LocalAssignmentRowClock provides { Instant.parse("2026-12-21T04:00:00Z").toEpochMilli() },
                ) {
                    Box(Modifier.width(ROW_WIDTH.dp).background(MaterialTheme.colorScheme.surface)) {
                        AssignmentItem(assignment, course = course, isGraded = grade != null, shownGrade = grade)
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    // The time's spoken node and the text drawn in it are one rectangle.
    private fun bounds(text: String): Rect =
        composeRule.onAllNodesWithText(text, useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot

    // From 1.5 on, the first of them: the threshold itself stacks.
    @Test
    fun `at the largest font sizes the time goes under the title, at its start`() {
        show(fontScale = STACKED_ROW_FONT_SCALE)

        val title = bounds(homework.title)
        val time = bounds(dueAt)
        assertTrue("the time is beside the title: $time, title $title", time.top >= title.bottom)
        assertEquals("the time is not at the title's start", title.left, time.left, 0.5f)
    }

    // Beside the status the title wrapped into a strip a few letters wide.
    @Test
    fun `at the largest font sizes the title keeps the row's width`() {
        show(fontScale = 2f)

        // The row less its padding, the bar and the gap after it.
        assertEquals(ROW_WIDTH - 16f * 2 - 4f - 12f, bounds(homework.title).width, 0.5f)
    }

    @Test
    fun `at the largest font sizes the course's bar spans the row`() {
        show(fontScale = 2f)

        val row = composeRule.onNodeWithText(homework.title).captureToImage().toPixelMap()
        val color = TigerDuckTheme.courseColorVibrant(calculus.courseNo)
        // The bar is 4 wide inside 16 of padding, and the row has 8 above and below it.
        assertNear("the bar's top", color, row[16 + 2, 8 + 1])
        assertNear("the bar's bottom", color, row[16 + 2, row.height - 8 - 2])
    }

    @Test
    fun `below the largest font sizes the time stays beside the title`() {
        show(fontScale = 1.3f)

        val title = bounds(homework.title)
        val time = bounds(dueAt)
        assertTrue("the time is not beside the title: $time, title $title", time.left >= title.right)
    }

    /** As iOS's rows: a title of two lines at most, a course of one, below the largest sizes. */
    @Test
    fun `below the largest font sizes the title keeps to two lines and the course to one`() {
        show(fontScale = 1f, assignment = longHomework, course = longCourse)

        assertTrue("the title runs past two lines", bounds(longHomework.title).height <= 2 * TITLE_LINE + 0.5f)
        assertTrue("the course runs past one line", bounds(longCourse.courseName).height <= COURSE_LINE + 0.5f)
    }

    @Test
    fun `at the largest font sizes the title and the course take every line they need`() {
        show(fontScale = STACKED_ROW_FONT_SCALE, assignment = longHomework, course = longCourse)

        assertTrue(bounds(longHomework.title).height > 2 * TITLE_LINE * STACKED_ROW_FONT_SCALE)
        assertTrue(bounds(longCourse.courseName).height > COURSE_LINE * STACKED_ROW_FONT_SCALE)
    }

    @Test
    fun `a scale's long grade leaves the course its room`() {
        show(1f, grade = MoodleGradeItem(1, "HW1", "mod", "assign", 31, "Meets expectations with distinction", 100.0, false, ""))
        assertTrue("the course has the line but the date", bounds("Calculus").width > 220f)
    }

    private fun assertNear(message: String, expected: Color, actual: Color) {
        val near = abs(expected.red - actual.red) <= 2 / 255f &&
            abs(expected.green - actual.green) <= 2 / 255f &&
            abs(expected.blue - actual.blue) <= 2 / 255f
        assertTrue("$message: expected $expected, was $actual", near)
    }

    private companion object {
        const val ROW_WIDTH = 360

        // The lines' heights at density 1: bodyMedium's and labelSmall's line heights.
        const val TITLE_LINE = 20f
        const val COURSE_LINE = 16f
    }
}
