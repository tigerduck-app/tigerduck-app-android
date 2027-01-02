package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeUp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.CourseNameScale
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableWeek
import org.ntust.app.tigerduck.ui.screen.classtable.NOW_LINE_TAG
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Course name size: the class table itself under the text size buttons, in steps of five percent
 * within the range the size always had (tigerduck-app#1386, #1387).
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class, qualifiers = "w400dp-h640dp")
class CourseNameSizePageTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var scale by mutableFloatStateOf(1f)
    private val picked = mutableListOf<Int>()
    private val courses = listOf(
        Course(courseNo = "CS1001", courseName = "Calculus", scheduleJson = """{"1":["3","4"],"3":["8"]}"""),
        Course(courseNo = "CS1002", courseName = "Networks", scheduleJson = """{"2":["6","7"]}"""),
    )

    @After
    fun resetScale() = TigerDuckTheme.setCourseNameScale(1f)

    private fun show(at: Float = 1f, table: List<Course> = courses) {
        scale = at
        composeRule.setContent {
            TigerDuckAppTheme {
                CourseNameSizeContent(
                    scale = scale,
                    // As AppState stores it.
                    onPick = {
                        scale = CourseNameScale.normalize(it)
                        TigerDuckTheme.setCourseNameScale(scale)
                        picked += CourseNameScale.percent(scale)
                    },
                    onBack = {},
                ) { SizedClassTable(table, emptyList(), emptyMap(), scale, showRoomHints = false, outlineRequiredCourses = false, showAllPeriods = false) }
            }
        }
    }

    private val smaller get() = composeRule.onNodeWithContentDescription("Smaller")
    private val larger get() = composeRule.onNodeWithContentDescription("Larger")
    private val reset get() = composeRule.onNodeWithContentDescription("Reset to default")

    private fun scrolled() =
        composeRule.onNode(hasScrollAction()).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    @Test
    fun `each button moves five percent, and the percentage goes back to 100`() {
        show()
        larger.performClick()
        larger.performClick()
        composeRule.onNodeWithText("110%").assertExists()
        reset.performClick()
        smaller.performClick()
        assertEquals(listOf(105, 110, 100, 95), picked)
    }

    @Test
    fun `the buttons stop at the range the size always had`() {
        show(1.55f)
        larger.performClick()
        larger.assertIsNotEnabled()
        assertEquals(listOf(160), picked)
        composeRule.runOnIdle { scale = 0.8f }
        smaller.assertIsNotEnabled()
        larger.assertIsEnabled()
    }

    @Test
    fun `a size the old slider stored shows as it is, and is a step of the buttons`() {
        show(1.05f)
        composeRule.onNodeWithText("105%").assertExists()
        assertTrue("opening the page stores nothing", picked.isEmpty())
        larger.performClick()
        composeRule.runOnIdle { scale = 1.05f }
        smaller.performClick()
        assertEquals(listOf(110, 100), picked)
        // Every one of them, as 4.2.0 stored it, up from the smallest and down again.
        composeRule.runOnIdle { scale = 0.8f; picked.clear() }
        repeat(16) { larger.performClick() }
        repeat(16) { smaller.performClick() }
        val stored = (0..16).map { CourseNameScale.percent(CourseNameScale.normalize(CourseNameScale.MIN + it * CourseNameScale.STEP)) }
        assertEquals((80..160 step 5).toList(), stored)
        assertEquals(stored.drop(1) + stored.dropLast(1).reversed(), picked)
    }

    @Test
    fun `at 100 percent the reset stores nothing`() {
        show()
        reset.performClick()
        composeRule.waitForIdle()
        assertTrue(picked.isEmpty())
    }

    @Test
    fun `the class table is there to look at, not for TalkBack, and a swipe on it scrolls the page`() {
        show(1.6f)
        TigerDuckTheme.setCourseNameScale(1.6f)
        composeRule.onNodeWithText("Calculus").assertDoesNotExist()
        composeRule.onRoot().performTouchInput { click(Offset(width * 0.25f, height * 0.4f)) }
        composeRule.onRoot().performTouchInput { longClick(Offset(width * 0.25f, height * 0.4f)) }
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.IsPopup)).assertDoesNotExist()
        assertEquals(0f, scrolled())
        composeRule.onRoot().performTouchInput { swipeUp(startY = height * 0.6f, endY = height * 0.2f) }
        composeRule.waitForIdle()
        assertTrue("the page scrolled", scrolled() > 0f)
    }

    @Test
    fun `TalkBack names the buttons together and says the size`() {
        show(1.2f)
        val pill = composeRule.onNodeWithContentDescription("Size").fetchSemanticsNode().config
        assertEquals("120%", pill[SemanticsProperties.StateDescription])
        assertEquals("120%", reset.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test
    fun `a term with nothing but a course withdrawn from shows it as withdrawn, not the sample`() {
        // On a Saturday evening, a column and a row the table has for a course there alone.
        val left = Course(courseNo = "CW5", courseName = "Left", scheduleJson = """{"6":["A"]}""")
        composeRule.setContent {
            TigerDuckAppTheme {
                SizedClassTable(emptyList(), listOf(left), emptyMap(), 1f, showRoomHints = false, outlineRequiredCourses = false, showAllPeriods = false)
            }
        }
        val mark = composeRule.activity.getString(R.string.score_grade_withdrew)
        composeRule.onNode(hasContentDescription("Left", substring = true) and hasContentDescription(mark, substring = true)).assertExists()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.settings_font_size_preview_course_name)).assertDoesNotExist()
    }

    @Test
    fun `the class table has the line at the current time, as its page does, and none with it turned off`() {
        var minute by mutableStateOf<Int?>(10 * 60)
        val monday = ClassTableWeek(LocalDate.of(2026, 11, 2), CourseChanges.EMPTY)
        composeRule.setContent {
            TigerDuckAppTheme {
                SizedClassTable(
                    courses, emptyList(), emptyMap(), 1f, showRoomHints = false, outlineRequiredCourses = false, showAllPeriods = false,
                    thisWeek = monday, nowMinute = minute,
                )
            }
        }
        composeRule.onNodeWithTag(NOW_LINE_TAG).assertExists()
        minute = null
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NOW_LINE_TAG).assertDoesNotExist()
    }
}
