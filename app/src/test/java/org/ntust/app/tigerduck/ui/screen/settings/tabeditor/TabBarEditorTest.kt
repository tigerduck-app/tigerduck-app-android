package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.performTouchInput
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.AppFeature.CALENDAR
import org.ntust.app.tigerduck.data.model.AppFeature.CLASS_TABLE
import org.ntust.app.tigerduck.data.model.AppFeature.HOME
import org.ntust.app.tigerduck.data.model.AppFeature.LIBRARY
import org.ntust.app.tigerduck.data.model.AppFeature.MORE
import org.ntust.app.tigerduck.data.model.AppFeature.SCHOOL_MAIL
import org.ntust.app.tigerduck.data.model.AppFeature.SCORE
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The tab editor on screen: a tile dragged onto a tab swaps in, at once or after a hold, a tab dragged onto
 * another moves to its place and one dragged up into the grid leaves the bar, never the last; a tile
 * tapped, then a tab, swaps without a drag; a selected tab has a remove button; TalkBack's actions add and remove. Every change reaches
 * the store as it is made.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp")
class TabBarEditorTest {

    @get:Rule
    val rule = createComposeRule()

    private var edit by mutableStateOf(TabBarEdit(emptyList()))
    private val stored = mutableListOf<List<AppFeature>>()
    private var haptics = 0
    private var backs = 0
    private lateinit var inputMode: InputModeManager
    private lateinit var backPress: OnBackPressedDispatcher

    private fun text(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun show(vararg tabs: AppFeature) {
        edit = TabBarEdit(tabs.toList())
        rule.setContent {
            inputMode = LocalInputModeManager.current
            backPress = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            MaterialTheme {
                TabBarEditor(
                    edit = edit,
                    onEdit = { next ->
                        edit = next
                        stored += next.tabs
                    },
                    onHaptic = { haptics++ },
                    onBack = { backs++ },
                    showExample = false,
                )
            }
        }
    }

    private fun boundsOf(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** Holds [from]'s node a while, drags to [to] (in the root's coordinates), and lets go there. */
    private fun drag(from: String, to: Offset) {
        val start = boundsOf(from)
        rule.onNodeWithTag(from).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            val end = to - start.topLeft
            repeat(STEPS) { step -> moveTo(center + (end - center) * ((step + 1f) / STEPS)) }
            up()
        }
        rule.waitForIdle()
    }

    private fun tabs() = rule.runOnIdle { edit.tabs }

    private fun customAction(tag: String, label: String) {
        val actions = rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        rule.runOnIdle { actions.single { it.label == label }.action() }
    }

    @Test
    fun aTileDraggedOntoATabTakesItsPlace() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)

        drag(TILE_TAG + CALENDAR.id, boundsOf(BAR_TAG + SCHOOL_MAIL.id).center)

        assertEquals(listOf(HOME, CLASS_TABLE, CALENDAR, LIBRARY), tabs())
        assertEquals(listOf(HOME, CLASS_TABLE, CALENDAR, LIBRARY), stored.last())
        rule.onNodeWithTag(TILE_TAG + SCHOOL_MAIL.id).fetchSemanticsNode()
        // The lift and the target it was let go over.
        assertEquals(2, haptics)
    }

    @Test
    fun aTileDraggedAtOnceWithNoLongPressTakesItsPlace() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val start = boundsOf(TILE_TAG + CALENDAR.id)
        val to = boundsOf(BAR_TAG + SCHOOL_MAIL.id).center

        rule.onNodeWithTag(TILE_TAG + CALENDAR.id).performTouchInput {
            down(center)
            val end = to - start.topLeft
            repeat(STEPS) { step -> moveTo(center + (end - center) * ((step + 1f) / STEPS)) }
            up()
        }
        rule.waitForIdle()

        assertEquals(listOf(HOME, CLASS_TABLE, CALENDAR, LIBRARY), tabs())
    }

    /** Puts a finger down on [from]'s node and drags it to [to] (in the root's coordinates), still down. */
    private fun hold(from: String, to: Offset) {
        val start = boundsOf(from)
        rule.onNodeWithTag(from).performTouchInput {
            down(center)
            val end = to - start.topLeft
            repeat(STEPS) { step -> moveTo(center + (end - center) * ((step + 1f) / STEPS)) }
        }
        rule.waitForIdle()
    }

    @Test
    fun aTabHeldOverAnotherMovesThereAtOnceAndTheTabsBetweenShift() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val classAt = boundsOf(BAR_TAG + CLASS_TABLE.id)
        val mailAt = boundsOf(BAR_TAG + SCHOOL_MAIL.id)
        val libraryAt = boundsOf(BAR_TAG + LIBRARY.id)

        hold(BAR_TAG + LIBRARY.id, classAt.center)

        // [A B C D], D back two onto B: [A D B C] before the finger lifts; nothing is stored yet.
        assertEquals(classAt.left, boundsOf(BAR_TAG + LIBRARY.id).left, 1f)
        assertEquals(mailAt.left, boundsOf(BAR_TAG + CLASS_TABLE.id).left, 1f)
        assertEquals(libraryAt.left, boundsOf(BAR_TAG + SCHOOL_MAIL.id).left, 1f)
        assertEquals(emptyList<List<AppFeature>>(), stored)

        rule.onNodeWithTag(BAR_TAG + LIBRARY.id).performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf(HOME, LIBRARY, CLASS_TABLE, SCHOOL_MAIL), tabs())
    }

    @Test
    fun thePlaceADragWouldLandOnIsNotTheBarsSelectedTabButATappedTabIs() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)

        // A tile over Mail: Calendar shows in its place, in its frame alone.
        hold(TILE_TAG + CALENDAR.id, boundsOf(BAR_TAG + SCHOOL_MAIL.id).center)
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertIsNotSelected()
        rule.onNodeWithTag(TILE_TAG + CALENDAR.id).performTouchInput { up() }
        rule.waitForIdle()

        // A tab over another: Library shows in Class table's place, the same.
        hold(BAR_TAG + LIBRARY.id, boundsOf(BAR_TAG + CLASS_TABLE.id).center)
        rule.onNodeWithTag(BAR_TAG + LIBRARY.id).assertIsNotSelected()
        rule.onNodeWithTag(BAR_TAG + LIBRARY.id).performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf(HOME, LIBRARY, CLASS_TABLE, CALENDAR), tabs())

        // A tab a tap selected is the bar's selected one, as before.
        rule.onNodeWithTag(BAR_TAG + HOME.id).performClick()
        rule.onNodeWithTag(BAR_TAG + HOME.id).assertIsSelected()
    }

    @Test
    fun aTabHeldInTheGapBetweenTwoTabsKeepsWhatItShows() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val homeAt = boundsOf(BAR_TAG + HOME.id)
        val classAt = boundsOf(BAR_TAG + CLASS_TABLE.id)
        val mailAt = boundsOf(BAR_TAG + SCHOOL_MAIL.id)
        val libraryAt = boundsOf(BAR_TAG + LIBRARY.id)
        assertTrue("the bar spaces its tabs", homeAt.right < classAt.left)
        hold(BAR_TAG + LIBRARY.id, classAt.center)

        // On to the gap between Home and Class table: the preview stays as it was.
        rule.onNodeWithTag(BAR_TAG + LIBRARY.id).performTouchInput {
            moveTo(Offset((homeAt.right + classAt.left) / 2, classAt.center.y) - libraryAt.topLeft)
        }
        rule.waitForIdle()

        assertEquals(classAt.left, boundsOf(BAR_TAG + LIBRARY.id).left, 1f)
        assertEquals(mailAt.left, boundsOf(BAR_TAG + CLASS_TABLE.id).left, 1f)
        rule.onNodeWithTag(BAR_TAG + LIBRARY.id).performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf(HOME, LIBRARY, CLASS_TABLE, SCHOOL_MAIL), tabs())
    }

    /** The tiles the grid shows, each by its bounds. */
    private fun tiles(): Map<AppFeature, Rect> = AppFeature.pinnableFeatures.mapNotNull { feature ->
        rule.onAllNodesWithTag(TILE_TAG + feature.id).fetchSemanticsNodes().singleOrNull()?.let { feature to it.boundsInRoot }
    }.toMap()

    @Test
    fun aTileHeldOverATabTakesItsPlaceOnTheBarAtOnceAndMovingAwayPutsItBack() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val grid = tiles()
        assertFalse(SCHOOL_MAIL in grid)
        val mailAt = boundsOf(BAR_TAG + SCHOOL_MAIL.id)
        val start = boundsOf(TILE_TAG + CALENDAR.id)
        val score = boundsOf(TILE_TAG + SCORE.id).center

        hold(TILE_TAG + CALENDAR.id, mailAt.center)

        // Calendar shows in Mail's place on the bar; the grid stays as it was, Calendar's tile in it
        // and Mail not, as nothing has landed yet.
        assertEquals(mailAt.left, boundsOf(BAR_TAG + CALENDAR.id).left, 1f)
        assertEquals(grid, tiles())
        assertEquals(emptyList<List<AppFeature>>(), stored)

        // Off the target, still held: the bar is as it was too.
        rule.onNodeWithTag(TILE_TAG + CALENDAR.id).performTouchInput { moveTo(score - start.topLeft) }
        rule.waitForIdle()
        assertEquals(mailAt.left, boundsOf(BAR_TAG + SCHOOL_MAIL.id).left, 1f)
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertDoesNotExist()
        assertEquals(grid, tiles())

        rule.onNodeWithTag(TILE_TAG + CALENDAR.id).performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY), tabs())
        assertEquals(grid, tiles())
        assertEquals(emptyList<List<AppFeature>>(), stored)
    }

    @Test
    fun theTabATileTakesThePlaceOfJoinsTheGridOnlyAsTheTileLands() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val grid = tiles()

        hold(TILE_TAG + CALENDAR.id, boundsOf(BAR_TAG + SCHOOL_MAIL.id).center)
        assertEquals(grid, tiles())

        rule.onNodeWithTag(TILE_TAG + CALENDAR.id).performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf(HOME, CLASS_TABLE, CALENDAR, LIBRARY), tabs())
        assertEquals(grid.keys - CALENDAR + SCHOOL_MAIL, tiles().keys)
    }

    @Test
    fun aTileWhoseItemGoesAwayMidDragLetsTheEditorGoOn() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        rule.onNodeWithTag(TILE_TAG + CALENDAR.id).performTouchInput {
            down(center)
            moveTo(center + Offset(0f, 120f))
        }
        rule.waitForIdle()

        // The bar changes under the drag, from elsewhere: Calendar's tile leaves the grid.
        rule.runOnIdle { edit = TabBarEdit(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, CALENDAR)) }
        rule.waitForIdle()
        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()

        rule.onNodeWithTag(TILE_TAG + SCORE.id).performClick()
        rule.runOnIdle { assertEquals(SCORE, edit.selected) }
    }

    @Test
    fun aSecondFingerDoesNotTakeOverTheDrag() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val calendar = boundsOf(TILE_TAG + CALENDAR.id).center
        val score = boundsOf(TILE_TAG + SCORE.id).center
        val mail = boundsOf(BAR_TAG + SCHOOL_MAIL.id).center

        rule.onRoot().performTouchInput {
            down(0, calendar)
            moveTo(0, calendar + Offset(0f, 80f))
            down(1, score)
            moveTo(1, score + Offset(0f, 80f))
            repeat(STEPS) { step -> moveTo(1, score + (mail - score) * ((step + 1f) / STEPS)) }
            up(1)
            moveTo(0, calendar)
            up(0)
        }
        rule.waitForIdle()

        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY), tabs())
        assertEquals(emptyList<List<AppFeature>>(), stored)
    }

    @Test
    fun aSecondFingerOnTheDraggedFeaturesTabDoesNotTakeOverTheDrag() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val calendar = boundsOf(TILE_TAG + CALENDAR.id).center
        val mail = boundsOf(BAR_TAG + SCHOOL_MAIL.id).center
        val library = boundsOf(BAR_TAG + LIBRARY.id).center
        rule.onRoot().performTouchInput {
            down(0, calendar)
            repeat(STEPS) { step -> moveTo(0, calendar + (mail - calendar) * ((step + 1f) / STEPS)) }
        }
        rule.waitForIdle()

        // A second finger drags Calendar's tab, there while the first one holds it over Mail.
        val shown = boundsOf(BAR_TAG + CALENDAR.id)
        val second = Offset(shown.center.x, shown.top + shown.height / 4)
        rule.onRoot().performTouchInput {
            down(1, second)
            repeat(STEPS) { step -> moveTo(1, second + (library - second) * ((step + 1f) / STEPS)) }
            up(1)
        }
        rule.waitForIdle()
        assertEquals(emptyList<List<AppFeature>>(), stored)

        // The first finger goes on: over the grid, where the tab the second one touched goes away, then onto Library.
        val score = boundsOf(TILE_TAG + SCORE.id).center
        rule.onRoot().performTouchInput { repeat(STEPS) { step -> moveTo(0, mail + (score - mail) * ((step + 1f) / STEPS)) } }
        rule.waitForIdle()
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertDoesNotExist()
        rule.onRoot().performTouchInput {
            repeat(STEPS) { step -> moveTo(0, score + (library - score) * ((step + 1f) / STEPS)) }
            up(0)
        }
        rule.waitForIdle()
        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, CALENDAR), tabs())
    }

    @Test
    fun aSecondFingerOnTheSameTileDoesNotCarryTheDragOn() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val calendar = boundsOf(TILE_TAG + CALENDAR.id).center
        val mail = boundsOf(BAR_TAG + SCHOOL_MAIL.id).center

        rule.onRoot().performTouchInput {
            down(0, calendar)
            down(1, calendar + Offset(12f, 12f))
            moveTo(0, calendar + Offset(0f, 80f))
            up(0)
            repeat(STEPS) { step -> moveTo(1, calendar + (mail - calendar) * ((step + 1f) / STEPS)) }
            up(1)
        }
        rule.waitForIdle()

        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY), tabs())
        assertEquals(emptyList<List<AppFeature>>(), stored)
    }

    @Test
    fun aTileLandsWhereTheFingerLiftsNotWhereItLastMoved() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val calendar = boundsOf(TILE_TAG + CALENDAR.id).center
        val mail = boundsOf(BAR_TAG + SCHOOL_MAIL.id).center
        val library = boundsOf(BAR_TAG + LIBRARY.id).center

        rule.onRoot().performTouchInput {
            down(calendar)
            repeat(STEPS) { step -> moveTo(calendar + (mail - calendar) * ((step + 1f) / STEPS)) }
            // The finger lifts over Library, a move the up carries with no move of its own before it.
            updatePointerTo(0, library)
            up()
        }
        rule.waitForIdle()

        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, CALENDAR), tabs())
    }

    @Test
    fun resetDuringADragEndsTheDragFirst() {
        show(HOME, CLASS_TABLE, SCORE, LIBRARY)
        val reset = boundsOf(RESET_TAG).center
        holdCalendarOver(BAR_TAG + LIBRARY.id)

        rule.onRoot().performTouchInput {
            down(1, reset)
            up(1)
        }
        rule.waitForIdle()
        rule.onRoot().performTouchInput { up(0) }
        rule.waitForIdle()

        assertEquals(AppFeature.defaultTabs, tabs())
    }

    @Test
    fun backDuringADragEndsTheDragFirst() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val back = rule.onNodeWithContentDescription(text(R.string.action_back)).fetchSemanticsNode().boundsInRoot.center
        holdCalendarOver(BAR_TAG + LIBRARY.id)

        rule.onRoot().performTouchInput {
            down(1, back)
            up(1)
        }
        rule.waitForIdle()
        rule.onRoot().performTouchInput { up(0) }
        rule.waitForIdle()

        assertEquals(emptyList<List<AppFeature>>(), stored)
    }

    @Test
    fun aTabHeldOverTheBarIsInItsRow_andItsPlaceIsEmpty() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val mail = boundsOf(BAR_TAG + SCHOOL_MAIL.id)
        val home = boundsOf(BAR_TAG + HOME.id)
        rule.onRoot().performTouchInput {
            down(mail.center)
            repeat(STEPS) { step -> moveTo(mail.center + (home.center - mail.center) * ((step + 1f) / STEPS)) }
        }
        rule.waitForIdle()

        val held = boundsOf(LIFTED_TAG)
        assertEquals(home.center.x, held.center.x, 2f)
        assertEquals(home.center.y, held.center.y, 2f)
        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf(SCHOOL_MAIL, HOME, CLASS_TABLE, LIBRARY), tabs())
    }

    @Test
    fun aLiftedFeaturesPlaceIsEmpty() {
        val drag = TabDrag()
        assertEquals(1f, drag.placeAlpha(CALENDAR))
        drag.landing = CALENDAR
        assertEquals(0f, drag.placeAlpha(CALENDAR))
        drag.landing = null
        drag.inExample = CALENDAR
        assertEquals(0f, drag.placeAlpha(CALENDAR))
        assertEquals(1f, drag.placeAlpha(HOME))
    }

    /** Finger 0 lifts Calendar's tile and holds it over [tag]'s node, still down. */
    private fun holdCalendarOver(tag: String) {
        val calendar = boundsOf(TILE_TAG + CALENDAR.id).center
        val to = boundsOf(tag).center
        rule.onRoot().performTouchInput {
            down(0, calendar)
            repeat(STEPS) { step -> moveTo(0, calendar + (to - calendar) * ((step + 1f) / STEPS)) }
        }
        rule.waitForIdle()
    }

    /** The page's scroll now, and how far it goes. */
    private fun scroll() = rule.onNode(hasScrollAction()).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        .let { it.value() to it.maxValue() }

    @Test
    @Config(qualifiers = "w480dp-h320dp")
    fun onASmallScreenASwipeUpOnATileScrollsThePage() {
        show(HOME, CLASS_TABLE)
        rule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(TILE_TAG + CALENDAR.id))
        val (before, most) = scroll()
        assertTrue("the page has further to scroll", before < most)

        rule.onNodeWithTag(TILE_TAG + CALENDAR.id).performTouchInput {
            down(center)
            repeat(STEPS) { step -> moveTo(center - Offset(0f, 120f * (step + 1f) / STEPS)) }
            up()
        }
        rule.waitForIdle()

        assertTrue("the page scrolled", scroll().first > before)
        assertEquals(emptyList<List<AppFeature>>(), stored)
    }

    @Test
    @Config(qualifiers = "w480dp-h320dp")
    fun whileATabIsHeldASecondFingerOnATileDoesNotScrollThePage() {
        show(HOME, CLASS_TABLE)
        rule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(TILE_TAG + CALENDAR.id))
        val calendar = boundsOf(TILE_TAG + CALENDAR.id).center
        val home = boundsOf(BAR_TAG + HOME.id).center
        val classes = boundsOf(BAR_TAG + CLASS_TABLE.id).center
        val (before, _) = scroll()

        rule.onRoot().performTouchInput {
            down(0, classes)
            repeat(STEPS) { step -> moveTo(0, classes + (home - classes) * ((step + 1f) / STEPS)) }
            down(1, calendar)
            repeat(STEPS) { step -> moveTo(1, calendar - Offset(0f, 120f * (step + 1f) / STEPS)) }
            up(1)
        }
        rule.waitForIdle()

        assertEquals(before, scroll().first, 0.5f)
        rule.onRoot().performTouchInput { up(0) }
        rule.waitForIdle()
        assertEquals(listOf(CLASS_TABLE, HOME), tabs())
    }

    @Test
    fun onAPageThatCannotScrollAMoveUpFirstStillLiftsATile() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val calendar = boundsOf(TILE_TAG + CALENDAR.id).center
        val mail = boundsOf(BAR_TAG + SCHOOL_MAIL.id).center
        val up = calendar - Offset(0f, 60f)

        rule.onRoot().performTouchInput {
            down(calendar)
            repeat(STEPS) { step -> moveTo(calendar + (up - calendar) * ((step + 1f) / STEPS)) }
            repeat(STEPS) { step -> moveTo(up + (mail - up) * ((step + 1f) / STEPS)) }
            up()
        }
        rule.waitForIdle()

        assertEquals(listOf(HOME, CLASS_TABLE, CALENDAR, LIBRARY), tabs())
    }

    @Test
    fun aFirstFingerThatLiftsBeforeMovingHandsNoDragToTheSecond() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val calendar = boundsOf(TILE_TAG + CALENDAR.id).center
        val second = calendar + Offset(12f, 12f)

        rule.onRoot().performTouchInput {
            down(0, calendar)
            down(1, second)
            up(0)
            repeat(STEPS) { step -> moveTo(1, second + Offset(0f, 200f * (step + 1f) / STEPS)) }
            up(1)
        }
        rule.waitForIdle()

        assertEquals(0, haptics)
        assertEquals(emptyList<List<AppFeature>>(), stored)
    }

    @Test
    fun aTileFlungOntoATabInOneMoveLandsThere() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val calendar = boundsOf(TILE_TAG + CALENDAR.id).center
        val mail = boundsOf(BAR_TAG + SCHOOL_MAIL.id).center

        rule.onRoot().performTouchInput {
            down(calendar)
            moveTo(mail)
            up()
        }
        rule.waitForIdle()

        assertEquals(listOf(HOME, CLASS_TABLE, CALENDAR, LIBRARY), tabs())
    }

    @Test
    fun theSystemBackAsALetGoTileGlidesBackIsThePages() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val calendar = boundsOf(TILE_TAG + CALENDAR.id).center
        val score = boundsOf(TILE_TAG + SCORE.id).center
        rule.onRoot().performTouchInput {
            down(calendar)
            repeat(STEPS) { step -> moveTo(calendar + (score - calendar) * ((step + 1f) / STEPS)) }
        }
        rule.waitForIdle()

        // Let go over no target: it glides back, and no finger holds anything.
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { backPress.onBackPressed() }

        // The editor did not take it: the page's own handler (here none) would have.
        assertEquals(0, backs)
    }

    @Test
    fun aTileTakenAgainAsItGlidesBackStaysLifted() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val calendar = boundsOf(TILE_TAG + CALENDAR.id).center
        val score = boundsOf(TILE_TAG + SCORE.id).center
        val mail = boundsOf(BAR_TAG + SCHOOL_MAIL.id).center
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput {
            down(calendar)
            repeat(STEPS) { step -> moveTo(calendar + (score - calendar) * ((step + 1f) / STEPS)) }
            up()
        }
        rule.mainClock.advanceTimeByFrame()

        // Taken again just where it was first taken, while the first one glides back.
        rule.onRoot().performTouchInput {
            down(calendar)
            moveTo(calendar + Offset(0f, 60f))
        }
        rule.mainClock.advanceTimeBy(1_000L)
        rule.onNodeWithTag(LIFTED_TAG).assertExists()

        rule.onRoot().performTouchInput {
            val from = calendar + Offset(0f, 60f)
            repeat(STEPS) { step -> moveTo(from + (mail - from) * ((step + 1f) / STEPS)) }
            up()
        }
        rule.mainClock.advanceTimeBy(1_000L)
        assertEquals(listOf(HOME, CLASS_TABLE, CALENDAR, LIBRARY), tabs())
    }

    @Test
    fun talkBacksRemoveOnATabOnlyADragsPreviewShowsChangesNothing() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL)
        holdCalendarOver(BAR_TAG + HOME.id)
        // Calendar's tab is the preview's: Calendar is still in the grid as stored.
        customAction(BAR_TAG + CALENDAR.id, text(R.string.action_remove))

        assertEquals(emptyList<List<AppFeature>>(), stored)
        rule.onRoot().performTouchInput { up(0) }
        rule.waitForIdle()
    }

    @Test
    fun aBarChangedFromElsewhereMidDragEndsTheDrag() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        holdCalendarOver(BAR_TAG + LIBRARY.id)

        // Library leaves the bar from elsewhere (another device, TalkBack) while the drag shows it.
        rule.runOnIdle { edit = TabBarEdit(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL)) }
        rule.waitForIdle()
        rule.onRoot().performTouchInput { up(0) }
        rule.waitForIdle()

        assertEquals(emptyList<List<AppFeature>>(), stored)
        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL), tabs())
    }

    @Test
    fun aTileStillMovingIntoItsPlaceFollowsTheFingerExactly() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val library = boundsOf(BAR_TAG + LIBRARY.id).center
        // Calendar takes Mail's place (the bar keeps its places); Mail's tile grows into the grid
        // from half its size, the tiles after it sliding over.
        holdCalendarOver(BAR_TAG + SCHOOL_MAIL.id)
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { up(0) }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(32L)
        rule.waitForIdle()
        val tile = boundsOf(TILE_TAG + SCHOOL_MAIL.id).center

        rule.onRoot().performTouchInput {
            down(tile)
            repeat(STEPS) { step -> moveTo(tile + (library - tile) * ((step + 1f) / STEPS)) }
            up()
        }
        rule.mainClock.advanceTimeBy(1_000L)

        // Whichever tile was under the finger (growing or sliding), it lands on Library, where the finger lifted.
        val after = tabs()
        assertEquals(listOf(HOME, CLASS_TABLE, CALENDAR), after.take(3))
        assertTrue("landed on Library: $after", after[3] != LIBRARY)
    }

    @Test
    fun aTapAsALetGoTileGlidesBackIsTaken() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val calendar = boundsOf(TILE_TAG + CALENDAR.id).center
        val score = boundsOf(TILE_TAG + SCORE.id).center
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput {
            down(calendar)
            repeat(STEPS) { step -> moveTo(calendar + (score - calendar) * ((step + 1f) / STEPS)) }
            up()
        }
        rule.mainClock.advanceTimeByFrame()

        // Calendar glides back to its place; no finger holds it.
        rule.onNodeWithTag(TILE_TAG + SCORE.id).performClick()
        rule.mainClock.advanceTimeByFrame()

        rule.runOnIdle { assertEquals(SCORE, edit.selected) }
    }

    @Test
    fun theSystemBackDuringADragEndsTheDragFirst() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val grid = tiles()
        holdCalendarOver(BAR_TAG + LIBRARY.id)

        rule.runOnIdle { backPress.onBackPressed() }
        rule.onRoot().performTouchInput { up(0) }
        rule.waitForIdle()

        assertEquals(1, backs)
        assertEquals(emptyList<List<AppFeature>>(), stored)
        // The drag ended with nothing landed: the bar and the grid as they were.
        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY), tabs())
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertDoesNotExist()
        assertEquals(grid, tiles())
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp")
    fun onASmallLandscapeScreenTheTilesCanBeScrolledTo() {
        show(HOME, CLASS_TABLE)

        rule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(TILE_TAG + SCORE.id))

        rule.onNodeWithTag(TILE_TAG + SCORE.id).assertIsDisplayed()
    }

    @Test
    fun aTileLetGoOverNoTargetGoesBack() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)

        drag(TILE_TAG + CALENDAR.id, boundsOf(TILE_TAG + SCORE.id).center)

        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY), tabs())
        assertEquals(emptyList<List<AppFeature>>(), stored)
    }

    @Test
    fun aTabDraggedOntoAnotherMovesToItsPlace() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)

        drag(BAR_TAG + HOME.id, boundsOf(BAR_TAG + LIBRARY.id).center)

        assertEquals(listOf(CLASS_TABLE, SCHOOL_MAIL, LIBRARY, HOME), tabs())
    }

    @Test
    fun aTabDraggedUpIntoTheGridLeavesTheBarButNeverTheLast() {
        show(HOME, LIBRARY)
        val grid = boundsOf(TILE_TAG + CALENDAR.id).center

        drag(BAR_TAG + HOME.id, grid)
        assertEquals(listOf(LIBRARY), tabs())

        drag(BAR_TAG + LIBRARY.id, grid)
        assertEquals(listOf(LIBRARY), tabs())
    }

    @Test
    fun aTabHeldOverTheGridIsATile_andTheBarClosesUpUntilItComesBack() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val start = boundsOf(BAR_TAG + CLASS_TABLE.id)
        val mailAt = boundsOf(BAR_TAG + SCHOOL_MAIL.id)
        val tile = boundsOf(TILE_TAG + CALENDAR.id)
        rule.onNodeWithTag(SLOT_TAG).assertDoesNotExist()

        hold(BAR_TAG + CLASS_TABLE.id, tile.center)

        val held = boundsOf(LIFTED_TAG)
        assertEquals(tile.width, held.width, tile.width * 0.1f)
        assertEquals(tile.height, held.height, tile.height * 0.1f)
        assertEquals(tile.center.x, held.center.x, 2f)
        assertEquals(tile.center.y, held.center.y, 2f)
        // Mail is where Class table was, and the slot is there, but nothing is stored yet.
        assertEquals(start.center.x, boundsOf(BAR_TAG + SCHOOL_MAIL.id).center.x, 12f)
        rule.onNodeWithTag(SLOT_TAG).assertExists()
        assertEquals(emptyList<List<AppFeature>>(), stored)

        // Back over its own place, in the same drag: the bar as it was.
        rule.onNodeWithTag(BAR_TAG + CLASS_TABLE.id).performTouchInput { moveBy(start.center - tile.center) }
        rule.waitForIdle()
        rule.onNodeWithTag(SLOT_TAG).assertDoesNotExist()
        assertEquals(start, boundsOf(BAR_TAG + CLASS_TABLE.id))
        assertEquals(mailAt, boundsOf(BAR_TAG + SCHOOL_MAIL.id))

        rule.onNodeWithTag(BAR_TAG + CLASS_TABLE.id).performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY), tabs())
    }

    @Test
    fun aTabThatWentOverTheGridStillLandsOnAnotherTabsPlace() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val homeAt = boundsOf(BAR_TAG + HOME.id).center
        val tile = boundsOf(TILE_TAG + CALENDAR.id).center

        hold(BAR_TAG + LIBRARY.id, tile)
        rule.onNodeWithTag(SLOT_TAG).assertExists()
        rule.onRoot().performTouchInput { moveTo(homeAt) }
        rule.waitForIdle()
        rule.onNodeWithTag(SLOT_TAG).assertDoesNotExist()
        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()

        assertEquals(listOf(LIBRARY, HOME, CLASS_TABLE, SCHOOL_MAIL), tabs())
    }

    /**
     * Each place of the bar closed up under a tab held over the grid, the finger brought back onto it:
     * the bar opens again with the tab right there, and letting go leaves it where it is shown. So its
     * places are the stored bar's, not the closed up one's, which is gone by then.
     */
    @Test
    fun aTabBroughtBackOntoTheClosedUpBarLandsUnderTheFingerWhereTheBarShowsIt() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val tile = boundsOf(TILE_TAG + CALENDAR.id).center
        val bars = listOf(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY), listOf(HOME, CLASS_TABLE, SCHOOL_MAIL))
        for (bar in bars) for (moved in bar) for (place in (bar - moved).map { BAR_TAG + it.id } + SLOT_TAG) {
            rule.runOnIdle { edit = TabBarEdit(bar) }
            rule.waitForIdle()
            hold(BAR_TAG + moved.id, tile)
            val back = boundsOf(place).center

            rule.onRoot().performTouchInput { moveTo(back) }
            rule.waitForIdle()
            val shown = boundsOf(BAR_TAG + moved.id)
            val case = "$moved of $bar onto $place at $back, shown at $shown"
            // Past the last tab, over the slot, it is the bar's last: there is no tab's place further on.
            val isLast = (bar - moved).none { boundsOf(BAR_TAG + it.id).left > shown.left }
            assertTrue(case, back.x >= shown.left && (back.x <= shown.right || isLast))

            rule.onRoot().performTouchInput { up() }
            rule.waitForIdle()
            assertEquals(case, shown, boundsOf(BAR_TAG + moved.id))
            assertEquals(case, bar.toSet(), tabs().toSet())
        }
    }

    /**
     * With three tabs, the closed up bar's More reaches over the left where the slot was. Coming down
     * there, in one move, the finger is over the slot of the bar that opens again, not over More: the
     * tab is the bar's last before the finger lifts, as on iOS, whose More slides back as well.
     */
    @Test
    fun aTabBroughtDownOntoTheClosedUpBarsMoreIsOverTheOpenBarsSlotBeforeItIsLetGo() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL)
        fun more() = rule.onNodeWithContentDescription(text(MORE.displayNameRes), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        hold(BAR_TAG + HOME.id, boundsOf(TILE_TAG + CALENDAR.id).center)
        // More's cell starts where the slot's ends.
        val onMore = boundsOf(SLOT_TAG).let { Offset(it.right + 12f, it.center.y) }
        assertFalse("$onMore is still over the slot", boundsOf(SLOT_TAG).contains(onMore))

        rule.onRoot().performTouchInput { moveTo(onMore) }
        rule.waitForIdle()
        assertTrue("$onMore is not over the slot, ${boundsOf(SLOT_TAG)}", boundsOf(SLOT_TAG).contains(onMore))
        assertTrue("$onMore is not left of More, ${more()}", onMore.x < more().left)
        val shown = boundsOf(BAR_TAG + HOME.id)

        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf(CLASS_TABLE, SCHOOL_MAIL, HOME), tabs())
        assertEquals(shown, boundsOf(BAR_TAG + HOME.id))
    }

    @Test
    fun aTabLetGoOverTheGridLeavesTheBar_andTheNextDragFindsTheBarAsItIsNow() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val tile = boundsOf(TILE_TAG + CALENDAR.id).center
        hold(BAR_TAG + CLASS_TABLE.id, tile)
        val mailAt = boundsOf(BAR_TAG + SCHOOL_MAIL.id)
        val slotAt = boundsOf(SLOT_TAG)
        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf(HOME, SCHOOL_MAIL, LIBRARY), tabs())
        // The bar had closed up already: letting go moves nothing further than the gap beside the tab.
        assertEquals(mailAt.center.x, boundsOf(BAR_TAG + SCHOOL_MAIL.id).center.x, 12f)
        assertEquals(slotAt.center.x, boundsOf(SLOT_TAG).center.x, 12f)

        drag(BAR_TAG + LIBRARY.id, boundsOf(BAR_TAG + HOME.id).center)
        assertEquals(listOf(LIBRARY, HOME, SCHOOL_MAIL), tabs())
    }

    @Test
    fun theLastTabHeldOverTheGridSaysTheBarNeedsOneAndStays() {
        show(LIBRARY)
        val start = boundsOf(BAR_TAG + LIBRARY.id)
        val grid = boundsOf(TILE_TAG + CALENDAR.id).center
        rule.onNodeWithTag(REFUSAL_TAG).assertDoesNotExist()

        rule.onNodeWithTag(BAR_TAG + LIBRARY.id).performTouchInput {
            down(center)
            val end = grid - start.topLeft
            repeat(STEPS) { step -> moveTo(center + (end - center) * ((step + 1f) / STEPS)) }
        }
        rule.waitForIdle()
        rule.onNodeWithTag(REFUSAL_TAG).assertExists()

        rule.onNodeWithTag(BAR_TAG + LIBRARY.id).performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf(LIBRARY), tabs())
        assertEquals(emptyList<List<AppFeature>>(), stored)
    }

    @Test
    fun aTileTappedThenATabSwapsWithoutADrag() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)

        rule.onNodeWithTag(TILE_TAG + SCORE.id).performClick()
        rule.runOnIdle { assertEquals(SCORE, edit.selected) }
        rule.onNodeWithTag(BAR_TAG + CLASS_TABLE.id).performClick()

        assertEquals(listOf(HOME, SCORE, SCHOOL_MAIL, LIBRARY), tabs())
        rule.runOnIdle { assertEquals(null, edit.selected) }
    }

    @Test
    fun aTileTappedThenTheEmptySlotJoinsTheBar() {
        show(HOME, CLASS_TABLE)

        rule.onNodeWithTag(TILE_TAG + SCORE.id).performClick()
        rule.onNodeWithTag(SLOT_TAG).performClick()

        assertEquals(listOf(HOME, CLASS_TABLE, SCORE), tabs())
    }

    @Test
    fun aSelectedTabHasARemoveButtonForAKeyboardButNotTheLastTab() {
        show(HOME, LIBRARY)
        rule.onNodeWithTag(REMOVE_TAG + HOME.id, useUnmergedTree = true).assertDoesNotExist()

        rule.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }

        // By keyboard alone: Enter on Home selects it, then Enter on its remove button. The bar item
        // hides its icon from TalkBack, which has the tab's own Remove action instead.
        rule.onNodeWithTag(BAR_TAG + HOME.id).requestFocus().assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        rule.runOnIdle { assertEquals(HOME, edit.selected) }
        rule.onNodeWithTag(REMOVE_TAG + HOME.id, useUnmergedTree = true)
            .requestFocus()
            .assertIsFocused()
            .performKeyInput { pressKey(Key.Enter) }
        assertEquals(listOf(LIBRARY), tabs())
        rule.runOnIdle { assertEquals(null, edit.selected) }

        rule.onNodeWithTag(BAR_TAG + LIBRARY.id).performClick()
        rule.runOnIdle { assertEquals(LIBRARY, edit.selected) }
        rule.onNodeWithTag(REMOVE_TAG + LIBRARY.id, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun talkBackCanLetGoOfASelectedTab() {
        show(HOME, CLASS_TABLE)
        rule.onNodeWithTag(BAR_TAG + HOME.id).performClick()
        rule.runOnIdle { assertEquals(HOME, edit.selected) }

        // A selected tab is a selected Tab to TalkBack, which then offers no click on it.
        customAction(BAR_TAG + HOME.id, text(R.string.action_cancel))

        rule.runOnIdle { assertEquals(null, edit.selected) }
        assertEquals(listOf(HOME, CLASS_TABLE), tabs())
    }

    @Test
    fun talkBackAddsATileAndRemovesATab() {
        show(HOME, CLASS_TABLE)
        val add = text(R.string.action_add)
        val remove = text(R.string.action_remove)

        customAction(TILE_TAG + SCORE.id, add)
        assertEquals(listOf(HOME, CLASS_TABLE, SCORE), tabs())

        customAction(BAR_TAG + HOME.id, remove)
        assertEquals(listOf(CLASS_TABLE, SCORE), tabs())
    }

    private companion object {
        const val STEPS = 8
    }
}
