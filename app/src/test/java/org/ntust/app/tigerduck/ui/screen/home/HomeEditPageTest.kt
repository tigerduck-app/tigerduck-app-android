package org.ntust.app.tigerduck.ui.screen.home

import android.app.Application
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import dagger.hilt.internal.GeneratedComponent
import dagger.hilt.internal.GeneratedComponentManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.academic.QuietDays
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.AssignmentFilter
import org.ntust.app.tigerduck.data.model.HomeSection
import org.ntust.app.tigerduck.data.model.HomeSection.HomeSectionType
import org.ntust.app.tigerduck.data.model.WidgetItem
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.ntust.app.tigerduck.ui.haptics.Haptics
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Home while it is being arranged: each section an outline with a drag handle above its header
 * and a remove button that names it, nothing of its content, and a page that still scrolls.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = HomeEditPageTest.HapticsApp::class, qualifiers = "en")
class HomeEditPageTest {

    /**
     * Not the real app, a Hilt app these tests do not need, but enough of one to answer the
     * haptic a pull past the refresh line asks its preferences for.
     */
    class HapticsApp : Application(), GeneratedComponentManager<Any> {
        private val component by lazy {
            object : Haptics.PrefsEntryPoint, GeneratedComponent {
                override fun appPreferences() = AppPreferences(this@HapticsApp)
            }
        }

        override fun generatedComponent(): Any = component
    }

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(@StringRes id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private val today = HomeSection("today-courses", HomeSectionType.TODAY_COURSES, "Today's courses", 0, true)
    private val assignments = HomeSection("upcoming-assignments", HomeSectionType.UPCOMING_ASSIGNMENTS, "Assignments", 1, true)
    private val quick = HomeSection(
        "quick-widgets", HomeSectionType.QUICK_WIDGETS, "Quick widgets", 2, true,
        widgets = listOf(WidgetItem("w-score", AppFeature.SCORE)),
    )
    private fun custom(n: Int) = HomeSection("custom-$n", HomeSectionType.CUSTOM, "Section $n", n, true)

    private val removed = mutableListOf<String>()
    private val removedWidgets = mutableListOf<String>()
    private val filters = mutableListOf<AssignmentFilter>()
    private var refreshes = 0
    private val movedWidgets = mutableListOf<String>()
    private val editing = mutableStateOf(false)
    private var inTerm = true
    // A flow, as HomeViewModel's: a move reaches the page a little after the drag that made it.
    private val sections = MutableStateFlow(emptyList<HomeSection>())
    private lateinit var listState: LazyListState
    private lateinit var timeSlider: TimeSliderViewModel

    /** The classes the time slider shows; with none, a stand-in takes its place, since the real one ticks. */
    private var courses = emptyList<Course>()

    /** Out of term Home hides its time slider, which has to be there to be moved or removed (#1063). */
    @Test
    fun `editing lists the time slider a break hides, in view from the first section`() {
        inTerm = false
        show(listOf(today) + (1..8).map(::custom), isEditing = false)
        fun shownKeys() = listState.layoutInfo.visibleItemsInfo.map { it.key }
        composeRule.runOnIdle { listState.requestScrollToItem(1) }
        composeRule.runOnIdle { assertEquals("custom-1", shownKeys().first()) }

        composeRule.runOnIdle { editing.value = true }
        composeRule.runOnIdle { assertEquals(listOf("header", today.id), shownKeys().take(2)) }

        composeRule.runOnIdle { editing.value = false }
        composeRule.runOnIdle { assertTrue(today.id !in shownKeys()) }
    }

    @Test
    fun `editing further down keeps its place`() {
        inTerm = false
        show(listOf(today) + (1..8).map(::custom), isEditing = false)
        composeRule.runOnIdle { listState.requestScrollToItem(3) }
        composeRule.runOnIdle { editing.value = true }
        composeRule.runOnIdle { assertEquals("custom-3", listState.layoutInfo.visibleItemsInfo.first { it.index == listState.firstVisibleItemIndex }.key) }
    }

    private fun show(sections: List<HomeSection>, isEditing: Boolean) {
        this.sections.value = sections
        editing.value = isEditing
        composeRule.setContent {
            listState = rememberLazyListState()
            // Outside the page, where HomeScreen holds it.
            timeSlider = remember { TimeSliderViewModel() }
            val shown by this.sections.collectAsState()
            TigerDuckAppTheme(darkTheme = false) {
                HomePage(
                    sections = HomeSectionLayout.shown(shown, editing.value) { inTerm },
                    isEditing = editing.value,
                    onStartEditing = { editing.value = true },
                    isRefreshing = false,
                    onRefresh = { refreshes++ },
                    // What HomeViewModel.moveSections does, without the view model.
                    onMoveSection = { from, to -> this.sections.value = HomeSectionLayout.move(this.sections.value, from, to) },
                    // And what HomeViewModel.step does.
                    onStep = { move -> move(this.sections.value)?.also { this.sections.value = it.sections } },
                    onRemoveSection = { removed += it },
                    onRemoveWidget = { _, widgetId -> removedWidgets += widgetId },
                    onMoveWidget = { _, widgetId, _ -> movedWidgets += widgetId },
                    onAddQuickFeature = {},
                    listState = listState,
                    header = { Text("Good morning") },
                    banner = null,
                ) { section -> LiveContent(section) }
            }
        }
        composeRule.waitForIdle()
    }

    /** What Home browses: the real sections, but the time slider, which ticks, as a stand-in. */
    @androidx.compose.runtime.Composable
    private fun LiveContent(section: HomeSection) {
        if (section.type == HomeSectionType.TODAY_COURSES && courses.isEmpty()) {
            Text("live time machine")
            return
        }
        HomeSectionContent(
            section = section,
            allCourses = courses,
            timeSlider = timeSlider,
            quietDays = QuietDays(AcademicCalendar.EMPTY, emptySet()),
            upcomingAssignments = emptyList(),
            assignmentFilter = AssignmentFilter.INCOMPLETE,
            showIgnoredTab = false,
            ignoredAssignmentIds = emptySet(),
            courseIgnoredIds = emptySet(),
            isLoggedIn = true,
            isLoading = false,
            initialLoadComplete = true,
            hasUnfinishedAssignment = { false },
            invertDirection = false,
            onCourseClick = {},
            assignmentActions = HomeAssignmentActions.NONE,
            onSelectFilter = { filters += it },
            onOpenFeature = {},
            onAddQuickFeature = {},
            onOpenSignInSettings = {},
        )
    }

    private val remove get() = text(R.string.action_remove)

    @Test
    fun `while editing a section shows its outline and none of its content`() {
        show(listOf(today, assignments), isEditing = true)

        // The filter chips above all: they used to switch while editing.
        composeRule.onNodeWithText(text(R.string.assignment_filter_incomplete)).assertDoesNotExist()
        composeRule.onNodeWithText("live time machine").assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.home_time_slider_title)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.home_section_upcoming_assignments)).assertIsDisplayed()
    }

    @Test
    fun `each remove button names the section it removes`() {
        show(listOf(today, assignments, custom(1)), isEditing = true)

        for (title in listOf(text(R.string.home_time_slider_title), text(R.string.home_section_upcoming_assignments), "Section 1")) {
            // The outlines are taller than the screen together.
            composeRule.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("$remove $title"))
            composeRule.onNodeWithContentDescription("$remove $title").performClick()
        }
        composeRule.waitForIdle()

        assertEquals(listOf(today.id, assignments.id, "custom-1"), removed)
    }

    @Test
    fun `the drag handle sits above the section's header`() {
        show(listOf(assignments), isEditing = true)

        val handle = handleAbove(text(R.string.home_section_upcoming_assignments))
        val header = composeRule.onNodeWithText(text(R.string.home_section_upcoming_assignments)).fetchSemanticsNode().boundsInRoot
        assertTrue("the handle ends at ${handle.bottom}, below the header's top ${header.top}", handle.bottom <= header.top)
    }

    @Test
    fun `the page scrolls while editing to reach a section below the screen`() {
        show((1..8).map(::custom), isEditing = true)

        composeRule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Section 8"))
        composeRule.onNodeWithContentDescription("$remove Section 8").assertIsDisplayed()
    }

    @Test
    fun `a swipe that starts on a shortcut scrolls the page and moves nothing`() {
        val shortcuts = quick.copy(
            widgets = listOf(AppFeature.ANNOUNCEMENTS, AppFeature.SCORE, AppFeature.EMPTY_CLASSROOM, AppFeature.CALENDAR)
                .map { WidgetItem("w-${it.id}", it) },
        )
        show(listOf(shortcuts) + (1..5).map(::custom), isEditing = true)

        composeRule.onNodeWithText(text(R.string.feature_score)).performTouchInput { swipeUp() }
        composeRule.waitForIdle()

        assertTrue("the page did not scroll", listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)
        assertEquals(emptyList<String>(), movedWidgets)
    }

    @Test
    fun `a pull at the top refreshes while browsing`() {
        // The control for the next test: the same pull, outside edit mode.
        show(listOf(assignments, custom(1)), isEditing = false)

        composeRule.onNode(hasScrollToIndexAction()).performTouchInput { swipeDown() }
        composeRule.waitForIdle()

        assertEquals(1, refreshes)
    }

    @Test
    fun `a pull at the top does not refresh while editing`() {
        show(listOf(assignments, custom(1)), isEditing = true)

        composeRule.onNode(hasScrollToIndexAction()).performTouchInput { swipeDown() }
        composeRule.waitForIdle()

        assertEquals(0, refreshes)
    }

    @Test
    fun `a drag keeps its section under the finger with the page scrolled past its header`() {
        show((1..6).map(::custom), isEditing = true)
        // Section 2 first on screen: the list would otherwise follow it by key when it moves.
        composeRule.runOnIdle { listState.requestScrollToItem(2) }
        composeRule.waitForIdle()
        val step = bounds("Section 3").top - bounds("Section 2").top

        // Past the slop, so the drag has started before anything is measured.
        grab("Section 2")
        // Its own header, not a handle: lifted, it overlaps the section it passes.
        val start = bounds("Section 2").top

        // Past half of Section 3, which swaps the two.
        dragBy(step * 0.75f)

        assertEquals(listOf(1, 3, 2, 4, 5, 6).map { "custom-$it" }, sections.value.map { it.id })
        assertEquals(start + step * 0.75f, bounds("Section 2").top, 2f)
        composeRule.onRoot().performTouchInput { up() }
    }

    /**
     * Puts a finger on the handle of [title]'s section and moves it 2px past the slop, down or
     * [up], so the drag has begun.
     */
    private fun grab(title: String, up: Boolean = false) {
        val grip = handleAbove(title)
        composeRule.onRoot().performTouchInput {
            down(grip.center)
            moveBy(Offset(0f, (viewConfiguration.touchSlop + 2f) * if (up) -1 else 1))
        }
        composeRule.waitForIdle()
    }

    private fun dragBy(dy: Float) {
        composeRule.onRoot().performTouchInput { moveBy(Offset(0f, dy)) }
        composeRule.waitForIdle()
    }

    @Test
    fun `a drag just past the swap point does not swap back on the next move`() {
        show((1..4).map(::custom), isEditing = true)
        // A section's height and the gap after it: how far a swap moves the dragged one.
        val step = bounds("Section 3").top - bounds("Section 2").top

        grab("Section 2")
        // The grab has already moved it 2px; this takes it 1px past half of the step.
        dragBy(step / 2 - 1f)
        val swapped = listOf(1, 3, 2, 4).map { "custom-$it" }
        assertEquals(swapped, sections.value.map { it.id })
        // After each move, since one that swapped it back could be undone by the next.
        repeat(3) {
            dragBy(1f)
            assertEquals(swapped, sections.value.map { it.id })
        }
        composeRule.onRoot().performTouchInput { up() }
    }

    @Test
    fun `one drag can pass several sections`() {
        show((1..4).map(::custom), isEditing = true)
        val step = bounds("Section 3").top - bounds("Section 2").top

        // Two places down, both on screen: a section the page has not laid out has no
        // height yet to swap by.
        grab("Section 1")
        dragBy(step * 0.75f)
        dragBy(step)
        composeRule.onRoot().performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(listOf(2, 3, 1, 4).map { "custom-$it" }, sections.value.map { it.id })
    }

    @Test
    // Tall enough to measure both sections before scrolling.
    @Config(qualifiers = "+h1300dp")
    fun `a short section dragged up past a tall one partly off screen stays with the finger`() {
        // Six rows of shortcuts, the features repeated: only the height matters here.
        val features = AppFeature.widgetFeatures
        val tall = quick.copy(widgets = (0 until 12).map { WidgetItem("w-$it", features[it % features.size]) })
        show(listOf(tall) + (1..5).map(::custom), isEditing = true)
        val tallTitle = text(R.string.home_section_quick_widgets)
        // Each a section's height and the gap after it.
        val tallStep = bounds("Section 1").top - bounds(tallTitle).top
        val shortStep = bounds("Section 2").top - bounds("Section 1").top
        val slop = android.view.ViewConfiguration.get(composeRule.activity).scaledTouchSlop.toFloat()
        // The tall one first on screen, scrolled up by more than the short one's height and gap,
        // so the short one's place after the swap is past the top of the list, yet little enough
        // that a finger still on the screen can take the short one past the tall one's middle.
        val most = tallStep / 2 + 14f - slop
        assertTrue("no room for the case: $shortStep, $most", shortStep < most)
        composeRule.runOnIdle { listState.requestScrollToItem(1, ((shortStep + most) / 2).toInt()) }
        composeRule.waitForIdle()

        grab("Section 1", up = true)
        val start = bounds("Section 1").top
        dragBy(-(tallStep / 2 - 1f))

        // Its place is now above the top of the list, where the list would drop it, and the drag
        // with it, while the drag still draws it under the finger.
        assertEquals(listOf("custom-1", tall.id), sections.value.map { it.id }.take(2))
        assertEquals(start - (tallStep / 2 - 1f), bounds("Section 1").top, 2f)
        dragBy(-1f)
        assertEquals(start - tallStep / 2, bounds("Section 1").top, 2f)
        composeRule.onRoot().performTouchInput { up() }
    }

    /** A finger held on [title]'s outline, away from its handle, until it lifts the section. */
    private fun hold(title: String) {
        val at = bounds(title).center
        composeRule.onRoot().performTouchInput { down(at) }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.waitForIdle()
    }

    @Test
    // Tall enough that the finger stays clear of the bottom, which scrolls the page.
    @Config(qualifiers = "+h1300dp")
    fun `holding a section anywhere on its header moves it, freely under the finger`() {
        show((1..4).map(::custom), isEditing = true)
        val before = bounds("Section 2")
        val step = bounds("Section 3").top - before.top

        hold("Section 2")
        composeRule.onRoot().performTouchInput { moveBy(Offset(40f, step * 0.75f)) }
        composeRule.waitForIdle()

        assertEquals(listOf(1, 3, 2, 4).map { "custom-$it" }, sections.value.map { it.id })
        assertEquals(before.left + 40f, bounds("Section 2").left, 2f)
        assertEquals(before.top + step * 0.75f, bounds("Section 2").top, 2f)
        composeRule.onRoot().performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(before.left, bounds("Section 2").left, 2f)
    }

    @Test
    @Config(qualifiers = "+h1300dp")
    fun `one fast move passes several sections, and a cancel before the next frame puts them all back`() {
        show((1..4).map(::custom), isEditing = true)
        val step = bounds("Section 3").top - bounds("Section 2").top

        grab("Section 1")
        dragBy(step * 2)
        assertEquals(listOf(2, 3, 1, 4).map { "custom-$it" }, sections.value.map { it.id })
        composeRule.onRoot().performTouchInput {
            moveBy(Offset(0f, -step))
            cancel()
        }
        composeRule.waitForIdle()

        assertEquals((1..4).map { "custom-$it" }, sections.value.map { it.id })
    }

    @Test
    @Config(qualifiers = "+h1300dp")
    fun `a second finger takes no section while the first holds one`() {
        show((1..4).map(::custom), isEditing = true)
        val step = bounds("Section 3").top - bounds("Section 2").top
        val other = bounds("Section 4")

        hold("Section 1")
        composeRule.onRoot().performTouchInput { down(1, other.center) }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onRoot().performTouchInput { moveBy(1, Offset(0f, -step)) }
        composeRule.waitForIdle()
        assertEquals((1..4).map { "custom-$it" }, sections.value.map { it.id })
        assertEquals(other.top, bounds("Section 4").top, 2f)

        composeRule.onRoot().performTouchInput {
            up(1)
            moveBy(0, Offset(0f, step * 0.75f))
            up(0)
        }
        composeRule.waitForIdle()
        assertEquals(listOf(2, 1, 3, 4).map { "custom-$it" }, sections.value.map { it.id })
    }

    @Test
    fun `a section drag the system cancels puts the section back`() {
        show((1..4).map(::custom), isEditing = true)
        val step = bounds("Section 3").top - bounds("Section 2").top

        grab("Section 1")
        dragBy(step * 0.75f)
        dragBy(step)
        assertEquals(listOf(2, 3, 1, 4).map { "custom-$it" }, sections.value.map { it.id })
        composeRule.onRoot().performTouchInput { cancel() }
        composeRule.waitForIdle()

        assertEquals((1..4).map { "custom-$it" }, sections.value.map { it.id })
    }

    @Test
    fun `a section held at the page's bottom scrolls the page and passes what comes up`() {
        show((1..12).map(::custom), isEditing = true)
        val page = composeRule.onRoot().fetchSemanticsNode().boundsInRoot

        composeRule.mainClock.autoAdvance = false
        val grip = handleAbove("Section 1").center
        composeRule.onRoot().performTouchInput {
            down(grip)
            moveBy(Offset(0f, viewConfiguration.touchSlop + 2f))
            moveTo(Offset(grip.x, page.bottom - 10f))
        }
        composeRule.mainClock.advanceTimeBy(6_000)
        composeRule.onRoot().performTouchInput { up() }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertTrue("the page did not scroll", !listState.canScrollForward)
        assertEquals("custom-1", sections.value.last().id)
    }

    private fun bounds(text: String): Rect = composeRule.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    /** The drag handle of the section titled [title], which TalkBack reads as that title. */
    private fun handleAbove(title: String): Rect =
        composeRule.onNodeWithContentDescription(title).fetchSemanticsNode().boundsInRoot

    private val moveUp get() = text(R.string.a11y_home_edit_move_up)
    private val moveDown get() = text(R.string.a11y_home_edit_move_down)

    /** The handle of the section titled [title], scrolled to, as TalkBack reaches it. */
    private fun handle(title: String): SemanticsNodeInteraction {
        composeRule.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription(title))
        return composeRule.onNodeWithContentDescription(title)
    }

    private fun moves(title: String) =
        handle(title).fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty()

    private val accessibility get() = shadowOf(composeRule.activity.getSystemService(AccessibilityManager::class.java))

    /** What was said through TalkBack's announcements, with it on. */
    @Suppress("DEPRECATION") // The app announces through announceForAccessibility: TYPE_ANNOUNCEMENT, no successor type.
    private fun announced(): List<String> = accessibility.sentAccessibilityEvents
        .filter { it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT }
        .map { it.text.joinToString("") }

    @Test
    fun `each section's handle is one element named for it, with moves that stop at either end`() {
        show((1..3).map(::custom), isEditing = true)

        assertEquals(listOf(moveDown), moves("Section 1").map { it.label })
        assertEquals(listOf(moveUp, moveDown), moves("Section 2").map { it.label })
        assertEquals(listOf(moveUp), moves("Section 3").map { it.label })
        // The hint only shows what the handle is for, and the header under it would say the
        // name a second time.
        composeRule.onNodeWithText(text(R.string.home_section_drag_hint)).assertDoesNotExist()
        composeRule.onNodeWithText("Section 2")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        composeRule.onNodeWithContentDescription("$remove Section 2").assertHasClickAction()
    }

    @Test
    fun `a section's move is a drag's, and it says where the section landed`() {
        show((1..3).map(::custom), isEditing = true)
        accessibility.setEnabled(true)

        val handled = moves("Section 1").first { it.label == moveDown }.action()
        composeRule.waitForIdle()

        assertTrue(handled)
        assertEquals(listOf(2, 1, 3).map { "custom-$it" }, sections.value.map { it.id })
        assertEquals(listOf("Position 2 of 3"), announced())
        // Second now, so it goes either way.
        assertEquals(listOf(moveUp, moveDown), moves("Section 1").map { it.label })
    }

    @Test
    fun `a section's move offered before a change reads the order as it is`() {
        show((1..3).map(::custom), isEditing = true)
        accessibility.setEnabled(true)
        val down = moves("Section 1").first { it.label == moveDown }
        // Another device's layout lands before the action runs, Section 1 already last.
        sections.value = listOf(2, 3, 1).map(::custom)

        val handled = down.action()
        composeRule.waitForIdle()

        assertEquals(false, handled)
        assertEquals(listOf(2, 3, 1).map { "custom-$it" }, sections.value.map { it.id })
        assertEquals(emptyList<String>(), announced())
    }

    @Test
    fun `a time picked on the slider is still there after editing`() {
        // Period 3, 10:20 to 11:10, every day, and the clock frozen at 10:40 on a Monday.
        courses = listOf(Course.fromSchedule("CS1001", "Calculus", schedule = (1..7).associateWith { listOf("3") }))
        val tenForty = LocalDate.parse("2026-09-28").atTime(10, 40).atZone(AppConstants.TAIPEI_ZONE).toInstant().toEpochMilli()
        AppClock.setOverride(ClockOverride(tenForty, frozen = true, savedAtRealMillis = 0L))
        try {
            show(listOf(today), isEditing = false)
            composeRule.onNode(hasContentDescription(text(R.string.home_time_slider_title), substring = true))
                .performTouchInput { swipeLeft() }
            composeRule.waitForIdle()
            // Off "now", which the slider says with its button back to it.
            composeRule.onNodeWithText(text(R.string.home_time_slider_now)).assertIsDisplayed()

            editing.value = true
            composeRule.waitForIdle()
            editing.value = false
            composeRule.waitForIdle()

            composeRule.onNodeWithText(text(R.string.home_time_slider_now)).assertIsDisplayed()
        } finally {
            AppClock.setOverride(null)
        }
    }

    @Test
    fun `a shortcut in a section's outline still removes`() {
        show(listOf(quick), isEditing = true)

        composeRule.onNodeWithContentDescription("$remove ${text(R.string.feature_score)}").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("w-score"), removedWidgets)
    }

    @Test
    fun `a long press on a section starts editing`() {
        show(listOf(assignments), isEditing = false)

        composeRule.onNodeWithText(text(R.string.home_section_upcoming_assignments)).performTouchInput { longClick() }
        composeRule.waitForIdle()

        assertTrue(editing.value)
    }
}
