package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Date

/**
 * An assignment row keeps Material's list row as it was laid out: 16dp at its sides and between its
 * icons and its text, 8dp above and below, and a two-line row's 72dp with its text centered in it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-w400dp-h800dp")
// Real text measurement, so a title is as wide as it is drawn.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssignmentRowLayoutTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun show(title: String) = composeRule.setContent {
        TigerDuckAppTheme(darkTheme = false) {
            Box(Modifier.width(360.dp)) {
                CourseDetailAssignmentRow(
                    Assignment(
                        assignmentId = "4567",
                        courseNo = "CS1001301",
                        courseName = "Calculus",
                        title = title,
                        dueDate = Date(System.currentTimeMillis() + 86_400_000L),
                        moodleUrl = null,
                    ),
                    onClick = {},
                )
            }
        }
    }

    private fun bounds(text: String) = composeRule.onNodeWithText(text, useUnmergedTree = true).getBoundsInRoot()

    @Test
    fun `the title starts past the leading icon, centered in a two-line row's 72dp`() {
        show("Homework 3")
        val row = composeRule.onNode(hasClickAction()).getBoundsInRoot()
        val title = bounds("Homework 3")
        // 16dp of padding, the 24dp icon and 16dp beside it.
        assertEquals(56f, (title.left - row.left).value, 0.5f)
        assertEquals(72f, (row.bottom - row.top).value, 0.5f)
        // The title's 24dp line and the due date's 20dp, centered.
        assertEquals(14f, (title.top - row.top).value, 0.5f)
    }

    @Test
    fun `a title on two lines ends before the trailing chevron, 8dp of padding above and below`() {
        show("Homework 3, the one with every exercise of chapters four to seven, due before the midterm")
        val row = composeRule.onNode(hasClickAction()).getBoundsInRoot()
        val title = composeRule.onNodeWithText("Homework 3", substring = true, useUnmergedTree = true).getBoundsInRoot()
        val due = composeRule.onNodeWithText("Due", substring = true, useUnmergedTree = true).getBoundsInRoot()
        // 16dp beside the chevron, the 24dp chevron and 16dp of padding.
        assertEquals(56f, (row.right - title.right).value, 0.5f)
        assertEquals(8f, (title.top - row.top).value, 0.5f)
        assertEquals(8f, (row.bottom - due.bottom).value, 0.5f)
    }
}
