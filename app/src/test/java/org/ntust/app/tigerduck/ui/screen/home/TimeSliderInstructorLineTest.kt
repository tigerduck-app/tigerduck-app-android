package org.ntust.app.tigerduck.ui.screen.home

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.academic.QuietDays
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.at
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.course
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The line under the name on Home's card: the room, then " · " and the teacher. A course with no
 * teacher, as QueryCourse sends one it has not staffed yet and as a hand-added course is, shows
 * its room alone, with no separator after it and no empty line under it. Made-up names.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
// Real text widths, so a line too long for the card stacks.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TimeSliderInstructorLineTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun freezeClock() = AppClock.setOverride(ClockOverride(at("10:30").toEpochMilli(), frozen = true, savedAtRealMillis = 0L))

    @After
    fun releaseClock() = AppClock.setOverride(null)

    private fun show(course: Course) = composeRule.setContent {
        TigerDuckAppTheme(darkTheme = false) {
            TimeSliderSection(
                courses = listOf(course),
                quietDays = QuietDays(AcademicCalendar.EMPTY, emptySet()),
                invertDirection = false,
                courseChanges = CourseChanges.EMPTY,
                onSelectCourse = {},
            )
        }
    }

    private fun count(text: String, substring: Boolean = false) =
        composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().size

    @Test
    fun `a class with no teacher shows its room alone`() {
        show(course())

        assertTrue(count("T4-501") > 0)
        assertEquals(0, count("T4-501 ·", substring = true))
    }

    @Test
    fun `a class with a teacher shows them after its room`() {
        show(course().copy(instructor = "Made-up Teacher"))

        assertTrue(count("T4-501 · Made-up Teacher") > 0)
    }

    @Test
    fun `a class with no room shows its teacher alone`() {
        show(course().copy(classroom = "", instructor = "Made-up Teacher"))

        assertTrue(count("Made-up Teacher") > 0)
        assertEquals(0, count("· Made-up Teacher", substring = true))
    }

    @Test
    fun `a long teacher's name with no room has no empty line over it`() {
        val teacher = "Made-up Teacher ".repeat(8).trim()
        show(course().copy(classroom = "", instructor = teacher))

        assertEquals(0, count(""))
        assertTrue(count(teacher) > 0)
    }

    /** A room too long for one line with the teacher stacks them; with no teacher, nothing is stacked under it. */
    @Test
    fun `a long room with no teacher leaves no empty line under it`() {
        val room = "Made-up Building Lecture Hall " + "Room 501 ".repeat(8)
        show(course().copy(classroom = room))

        assertEquals(0, count(""))
        assertTrue(count(room.take(20), substring = true) > 0)
    }
}
