package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.moodle.MoodleSectionRow
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleSectionRowItem
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Date

/** The course sheet's buttons and its rows' icons are neutral, as most of the app's; the accent is for what is unread. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h1000dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CourseDetailNeutralIconsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** Pixels of the accent, which here is a magenta nothing else is drawn in. */
    private fun accentPixels(content: @Composable () -> Unit): Int {
        composeRule.setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color.Magenta)) {
                Column(Modifier.background(Color.White)) { content() }
            }
        }
        val pixels = composeRule.onRoot().captureToImage().toPixelMap()
        var found = 0
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            val p = pixels[x, y]
            if (p.red > 0.9f && p.green < 0.3f && p.blue > 0.9f) found++
        }
        return found
    }

    @Test
    fun `no button of the title row, and no assignment's icon, takes the accent`() {
        val assignment = Assignment(
            assignmentId = "4567", courseNo = "CS1001301", courseName = "Calculus", title = "Homework 3",
            dueDate = Date(System.currentTimeMillis() + 86_400_000L), moodleUrl = null,
        )
        assertEquals(
            0,
            accentPixels {
                CourseDetailContent(
                    course = Course(courseNo = "CS1001301", courseName = "Calculus"),
                    title = "Calculus",
                    classroom = "TR-313",
                    timeRange = null,
                    assignments = listOf(assignment),
                    onRename = {},
                    onOpenInMoodle = {},
                    onOpenSyllabus = {},
                )
            },
        )
    }

    @Test
    fun `a Moodle row's icon doesn't take the accent`() {
        val row = MoodleSectionRow(MoodleSectionRow.Kind.MATERIALS, count = 3, hasUnread = false)
        assertEquals(0, accentPixels { MoodleSectionRowItem(row) {} })
    }

    @Test
    fun `a Moodle row's unread dot keeps the accent`() {
        val row = MoodleSectionRow(MoodleSectionRow.Kind.ANNOUNCEMENTS, count = 3, hasUnread = true)
        assertTrue(accentPixels { MoodleSectionRowItem(row) {} } > 0)
    }
}
