package org.ntust.app.tigerduck.ui.theme

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.MoodleColorBook
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.screen.classtable.courseFill
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A course's color changed while the course did not, as a late Moodle id changes it: Home and the class table draw the new one. */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app this test does not need.
@Config(application = Application::class)
class CourseColorRedrawTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val courses = listOf(Course(courseNo = "CS1", courseName = "CS1", moodleIdNumber = "1151CS1"))

    @Before
    fun setUp() {
        MoodleColorBook.shared.clear()
        TigerDuckTheme.clearCourseColorMap()
    }

    @After
    fun tearDown() = setUp()

    @Test
    fun `a color that changed with the same courses is drawn on Home and the class table`() {
        TigerDuckTheme.buildCourseColorMap(courses)
        var home = Color.Unspecified
        var table = Color.Unspecified
        composeRule.setContent {
            home = TigerDuckTheme.courseColorVibrant("CS1")
            table = LocalVisualStylePolicy.current.courseFill("CS1", owner = null)
        }
        composeRule.waitForIdle()
        val before = table

        MoodleColorBook.shared.setIds(mapOf("1151CS1" to 4127))
        composeRule.runOnUiThread { TigerDuckTheme.redrawCourseColors(courses) }
        composeRule.waitForIdle()

        assertEquals(Color(0xFFAF8C4C), home)
        assertNotEquals(before, table)
    }
}
