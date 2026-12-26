package org.ntust.app.tigerduck.ui.screen.home

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.academic.QuietDays
import org.ntust.app.tigerduck.data.model.HomeSection
import org.ntust.app.tigerduck.data.model.HomeSection.HomeSectionType
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.ntust.app.tigerduck.ui.component.LocalPullProgress
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * The time machine's track on Home's page: once a drag across it has started, the finger is the
 * track's until it lifts, so the page neither scrolls nor pulls, however the finger turns; before
 * that, a swipe up or down is the page's. A quick double tap goes back to now, and is no drag.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = HomeEditPageTest.HapticsApp::class, qualifiers = "en")
class TimeSliderGesturesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun text(@StringRes id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private val today = HomeSection("today-courses", HomeSectionType.TODAY_COURSES, "Today's courses", 0, true)
    private val sections = listOf(today) + (1..6).map { HomeSection("custom-$it", HomeSectionType.CUSTOM, "Section $it", it, true) }

    // Period 3, 10:20 to 11:10, every day, and the clock frozen at 10:40 on a Monday.
    private val courses = listOf(Course.fromSchedule("CS1001", "Calculus", schedule = (1..7).associateWith { listOf("3") }))
    private val now = LocalDate.parse("2026-09-28").atTime(10, 40).atZone(AppConstants.TAIPEI_ZONE).toInstant().toEpochMilli()

    private var editing by mutableStateOf(false)
    private var refreshes = 0
    private lateinit var listState: LazyListState
    private lateinit var slider: TimeSliderViewModel

    /** The farthest the page was pulled down, 0 to 1, and whether the slider was ever dragged. */
    private var pulled = 0f
    private var everDragged = false

    /** Each time the slider showed, as it changed. */
    private val shown = mutableListOf<Long>()

    @Before
    fun freezeTheClock() = AppClock.setOverride(ClockOverride(now, frozen = true, savedAtRealMillis = 0L))

    @After
    fun thawTheClock() = AppClock.setOverride(null)

    private fun show() {
        composeRule.setContent {
            listState = rememberLazyListState()
            slider = remember { TimeSliderViewModel() }
            LaunchedEffect(slider) { snapshotFlow { slider.isUserDragging }.collect { everDragged = everDragged || it } }
            LaunchedEffect(slider) { snapshotFlow { slider.selectedTime.time }.collect { shown += it } }
            TigerDuckAppTheme(darkTheme = false) {
                HomePage(
                    sections = sections,
                    isEditing = editing,
                    onStartEditing = { editing = true },
                    isRefreshing = false,
                    onRefresh = { refreshes++ },
                    onMoveSection = { _, _ -> },
                    onRemoveSection = {},
                    onRemoveWidget = { _, _ -> },
                    onMoveWidget = { _, _, _ -> },
                    onStep = { null },
                    onAddQuickFeature = {},
                    listState = listState,
                    header = {
                        val pull = LocalPullProgress.current
                        LaunchedEffect(pull) { snapshotFlow { pull.value }.collect { pulled = maxOf(pulled, it) } }
                        Text("Good morning")
                    },
                    banner = null,
                ) { section ->
                    if (section == today) {
                        TimeSliderSection(
                            courses = courses,
                            quietDays = QuietDays(AcademicCalendar.EMPTY, emptySet()),
                            invertDirection = false,
                            viewModel = slider,
                            onSelectCourse = {},
                        )
                    } else {
                        Box(Modifier.fillMaxWidth().height(160.dp)) { Text(section.title) }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun track() = composeRule.onNode(hasContentDescription(text(R.string.home_time_slider_title), substring = true))

    private fun scrolled() = composeRule.runOnIdle { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }

    /** Between the two taps of a double tap, as the test's own double click waits. */
    private val TouchInjectionScope.doubleTapGap
        get() = (viewConfiguration.doubleTapMinTimeMillis + viewConfiguration.doubleTapTimeoutMillis) / 2

    private fun atNow() = composeRule.runOnIdle { slider.selectedTime.time == now && !slider.isUserDragging }

    /**
     * A drag across the track that then turns down, as a finger does: down and a little to the
     * left, with some of its moves straight down, no move across in them at all.
     */
    private fun dragAcrossThenDown() {
        track().performTouchInput {
            down(center)
            repeat(6) { moveBy(Offset(-12f, 0f)) }
            repeat(10) { moveBy(Offset(-3f, 20f)) }
            repeat(3) { moveBy(Offset(0f, 20f)) }
            repeat(4) { moveBy(Offset(-3f, 20f), delayMillis = 16L) }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `a drag across the track that turns down never pulls the page to refresh`() {
        show()

        dragAcrossThenDown()
        track().performTouchInput { up() }
        composeRule.waitForIdle()

        assertTrue("the slider moved", composeRule.runOnIdle { slider.isUserDragging && slider.selectedTime.time != now })
        assertEquals(0f, pulled)
        assertEquals(0, refreshes)
        assertEquals(0 to 0, scrolled())
    }

    @Test
    fun `a drag across the track that turns down never scrolls the page`() {
        show()
        // The page scrolled down to the time machine, its header off the top.
        composeRule.runOnIdle { listState.requestScrollToItem(1) }
        composeRule.waitForIdle()
        val before = scrolled()
        assertEquals(1, before.first)

        dragAcrossThenDown()
        assertEquals(before, scrolled())
        track().performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(before, scrolled())
        assertEquals(0, refreshes)
    }

    @Test
    fun `a swipe up that starts on the track still scrolls the page`() {
        show()

        track().performTouchInput { swipeUp() }
        composeRule.waitForIdle()

        assertNotEquals(0 to 0, scrolled())
        assertFalse(everDragged)
    }

    @Test
    fun `a long press on the track still starts arranging Home`() {
        show()

        track().performTouchInput { longClick() }
        composeRule.waitForIdle()

        assertTrue(editing)
    }

    @Test
    fun `a double tap on the track goes back to now`() {
        show()
        track().performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertFalse(atNow())
        composeRule.onNodeWithText(text(R.string.home_time_slider_now)).assertExists()

        track().performTouchInput { doubleClick() }
        composeRule.waitForIdle()

        assertTrue(atNow())
        composeRule.onNodeWithText(text(R.string.home_time_slider_now)).assertDoesNotExist()
    }

    @Test
    fun `a double tap with a little wobble in it goes back to now and is no drag`() {
        show()
        track().performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertFalse(atNow())
        composeRule.runOnIdle { shown.clear() }

        track().performTouchInput {
            down(center)
            moveBy(Offset(-3f, 1f))
            up()
            advanceEventTime(doubleTapGap)
            down(center)
            moveBy(Offset(3f, -1f))
            up()
        }
        composeRule.waitForIdle()

        // Straight back to now: no drag moved the time on the way, by the wobble or anything else.
        assertTrue(atNow())
        assertEquals(listOf(now), composeRule.runOnIdle { shown.toList() })
    }

    @Test
    fun `a single tap leaves a picked time where it is`() {
        show()
        track().performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        val picked = composeRule.runOnIdle { slider.selectedTime }

        track().performTouchInput { click() }
        composeRule.mainClock.advanceTimeBy(1_000L)
        composeRule.waitForIdle()

        assertEquals(picked, composeRule.runOnIdle { slider.selectedTime })
        assertTrue(composeRule.runOnIdle { slider.isUserDragging })
    }

    @Test
    fun `a tap and then a drag at once is a drag, not a double tap`() {
        show()

        track().performTouchInput {
            click()
            advanceEventTime(doubleTapGap)
            swipeLeft()
        }
        composeRule.waitForIdle()

        assertFalse(atNow())
        composeRule.onNodeWithText(text(R.string.home_time_slider_now)).assertExists()
    }
}
