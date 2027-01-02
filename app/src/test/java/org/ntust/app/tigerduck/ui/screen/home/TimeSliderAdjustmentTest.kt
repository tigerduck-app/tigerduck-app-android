package org.ntust.app.tigerduck.ui.screen.home

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import java.util.Date
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.academic.QuietDays
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.at
import org.ntust.app.tigerduck.ui.screen.home.FakeHomeClubs.Companion.club
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Home's time slider for TalkBack, which takes a swipe for itself: an adjustable bar, a step of
 * which goes to the next start or the one before. On a day with something at 10:00-11:00,
 * 13:00-14:00 and 19:00-21:00.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class TimeSliderAdjustmentTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun freezeClock() = AppClock.setOverride(ClockOverride(at("13:30").toEpochMilli(), frozen = true, savedAtRealMillis = 0L))

    @After
    fun releaseClock() = AppClock.setOverride(null)

    private val slider = TimeSliderViewModel(
        FakeHomeClubs(listOf(club(1, 0, "10:00", "11:00"), club(2, 1, "13:00", "14:00"), club(3, 2, "19:00", "21:00"))),
    )

    private fun show() {
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                TimeSliderSection(
                    courses = emptyList(),
                    quietDays = QuietDays(AcademicCalendar.EMPTY, emptySet()),
                    invertDirection = false,
                    viewModel = slider,
                    onSelectCourse = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun bar(): SemanticsNode =
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).fetchSemanticsNode()

    /** One step [by] TalkBack, as Compose turns its scroll actions into one: the range over its steps. */
    private fun step(by: Int): Boolean {
        val node = bar()
        val info = node.config[SemanticsProperties.ProgressBarRangeInfo]
        val size = (info.range.endInclusive - info.range.start) / (info.steps + 1)
        val moved = composeRule.runOnIdle { node.config[SemanticsActions.SetProgress].action!!.invoke(info.current + by * size) }
        composeRule.waitForIdle()
        return moved
    }

    private fun assertAt(time: String) = assertEquals(Date.from(at(time)), slider.selectedTime)

    @Test
    fun `a step goes to the start after or before, and the Now chip comes up`() {
        show()

        assertTrue(step(by = 1))
        assertAt("19:00")
        assertTrue(slider.isUserDragging)

        assertTrue(step(by = -1))
        assertAt("13:00")
        assertTrue(step(by = -1))
        assertAt("10:00")
        assertFalse("nothing starts before", step(by = -1))
        assertAt("10:00")
    }

    @Test
    fun `between two, a step back goes to the one just over`() {
        AppClock.setOverride(ClockOverride(at("15:00").toEpochMilli(), frozen = true, savedAtRealMillis = 0L))
        show()

        assertTrue(step(by = -1))
        assertAt("13:00")
    }

    @Test
    fun `the bar is named without telling TalkBack to swipe, and says the time it is on`() {
        show()

        val config = bar().config
        assertEquals(listOf(composeRule.activity.getString(R.string.home_time_slider_title)), config[SemanticsProperties.ContentDescription])
        assertEquals("13:30", config[SemanticsProperties.StateDescription])
    }
}
