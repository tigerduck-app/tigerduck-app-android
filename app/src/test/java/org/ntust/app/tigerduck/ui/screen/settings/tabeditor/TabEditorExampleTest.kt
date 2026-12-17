package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import android.app.Application
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import org.ntust.app.tigerduck.R
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.AppFeature.CALENDAR
import org.ntust.app.tigerduck.data.model.AppFeature.CLASS_TABLE
import org.ntust.app.tigerduck.data.model.AppFeature.HOME
import org.ntust.app.tigerduck.data.model.AppFeature.LIBRARY
import org.ntust.app.tigerduck.data.model.AppFeature.SCHOOL_MAIL
import org.ntust.app.tigerduck.data.model.AppFeature.SCORE
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The example the editor plays as it opens: a feature lifts from the grid onto the bar's middle,
 * whose indicator shows, and is dragged back to its place, the bar as it was; a touch ends it at
 * once, and Show me plays it again, from the start if it is playing; it stops once the system wants
 * none (animations off, TalkBack exploring by touch).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp")
class TabEditorExampleTest {

    @get:Rule
    val rule = createComposeRule()

    private var edit by mutableStateOf(TabBarEdit(emptyList()))
    private val stored = mutableListOf<List<AppFeature>>()
    private var haptics = 0

    private fun show(vararg tabs: AppFeature) {
        edit = TabBarEdit(tabs.toList())
        rule.mainClock.autoAdvance = false
        rule.setContent {
            MaterialTheme {
                TabBarEditor(
                    edit = edit,
                    onEdit = { next ->
                        edit = next
                        stored += next.tabs
                    },
                    onHaptic = { haptics++ },
                    onBack = {},
                )
            }
        }
    }

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun boundsOf(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun advance(ms: Long) {
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    /** From the editor's opening to the example resting on its target. */
    private val toRest = EXAMPLE_START_MS + EXAMPLE_HOLD_MS + EXAMPLE_GLIDE_MS + 100L

    /** From the example on its target to the end of it: the rest, the way back and the fade. */
    private val toEnd = EXAMPLE_REST_MS + EXAMPLE_RETURN_MS + EXAMPLE_FADE_MS + 200L

    @Test
    fun theExampleDragsAFeatureOntoTheBarsMiddleAndBackAndChangesNothing() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)

        advance(EXAMPLE_START_MS + 100L)
        rule.onNodeWithTag(EXAMPLE_TAG).assertExists()

        // On the bar's middle, the swap shows at once: Calendar in Mail's place. Mail stays out of
        // the grid, as nothing lands.
        advance(toRest - EXAMPLE_START_MS - 100L)
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertIsSelected()
        rule.onNodeWithTag(BAR_TAG + SCHOOL_MAIL.id).assertDoesNotExist()
        rule.onNodeWithTag(TILE_TAG + SCHOOL_MAIL.id).assertDoesNotExist()

        // On its way back up, the bar is as it was.
        advance(EXAMPLE_REST_MS + EXAMPLE_RETURN_MS / 2L)
        rule.onNodeWithTag(EXAMPLE_TAG).assertExists()
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertDoesNotExist()
        rule.onNodeWithTag(BAR_TAG + SCHOOL_MAIL.id).assertIsNotSelected()

        advance(EXAMPLE_RETURN_MS / 2L + EXAMPLE_FADE_MS + 200L)
        rule.onNodeWithTag(EXAMPLE_TAG).assertDoesNotExist()
        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY), rule.runOnIdle { edit.tabs })
        assertEquals(emptyList<List<AppFeature>>(), stored)
    }

    @Test
    fun aTouchEndsTheExampleAtOnce() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        advance(toRest)
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertIsSelected()

        rule.onNodeWithTag(TILE_TAG + SCORE.id).performTouchInput { down(center) }
        advance(32L)

        rule.onNodeWithTag(EXAMPLE_TAG).assertDoesNotExist()
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertDoesNotExist()
        rule.onNodeWithTag(BAR_TAG + SCHOOL_MAIL.id).assertIsNotSelected()
    }

    @Test
    fun theExamplePlaysOnceAVisitUntilShowMeIsTapped() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        advance(toRest + toEnd)

        advance(toRest)
        rule.onNodeWithTag(EXAMPLE_TAG).assertDoesNotExist()

        rule.onNodeWithTag(SHOW_EXAMPLE_TAG).performClick()
        advance(EXAMPLE_REPLAY_START_MS + EXAMPLE_HOLD_MS + EXAMPLE_GLIDE_MS + 100L)
        rule.onNodeWithTag(EXAMPLE_TAG).assertExists()
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertIsSelected()

        advance(toEnd)
        rule.onNodeWithTag(EXAMPLE_TAG).assertDoesNotExist()
        assertEquals(emptyList<List<AppFeature>>(), stored)
    }

    @Test
    fun showMeWhileItPlaysStartsItOver() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        advance(toRest)
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertIsSelected()

        // By keyboard or TalkBack, with no touch to end the run first.
        rule.onNodeWithTag(SHOW_EXAMPLE_TAG).performSemanticsAction(SemanticsActions.OnClick)
        advance(EXAMPLE_REPLAY_START_MS + 50L)

        // Begun again: lifted from its place, not on the bar yet.
        rule.onNodeWithTag(EXAMPLE_TAG).assertExists()
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertDoesNotExist()
    }

    @Test
    fun theExampleStopsOnceTalkBackExploresByTouch() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        advance(EXAMPLE_START_MS + 100L)
        rule.onNodeWithTag(EXAMPLE_TAG).assertExists()

        val manager = context.getSystemService(AccessibilityManager::class.java)
        rule.runOnIdle { shadowOf(manager).setTouchExplorationEnabled(true) }
        advance(32L)

        rule.onNodeWithTag(EXAMPLE_TAG).assertDoesNotExist()
        rule.onNodeWithTag(SHOW_EXAMPLE_TAG).assertDoesNotExist()
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertDoesNotExist()
    }

    @Test
    fun theExampleStopsOnceAnimationsAreTurnedOff() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        advance(EXAMPLE_START_MS + 100L)
        rule.onNodeWithTag(EXAMPLE_TAG).assertExists()

        val resolver = context.contentResolver
        rule.runOnIdle {
            Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            resolver.notifyChange(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), null)
        }
        shadowOf(Looper.getMainLooper()).idle()
        advance(32L)

        rule.onNodeWithTag(EXAMPLE_TAG).assertDoesNotExist()
        rule.onNodeWithTag(SHOW_EXAMPLE_TAG).assertDoesNotExist()
    }

    @Test
    fun aTapOnATabTheExampleShowsChangesNothing() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        // Home selected without a touch, which would end the example.
        rule.onNodeWithTag(BAR_TAG + HOME.id).performSemanticsAction(SemanticsActions.OnClick)
        advance(toRest)
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertIsSelected()

        // Down and up before the example's swap leaves the bar: a tap on its Calendar, not the bar's.
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).performTouchInput {
            down(center)
            up()
        }
        advance(600L)

        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY), rule.runOnIdle { edit.tabs })
        assertEquals(emptyList<List<AppFeature>>(), stored.filter { it != listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY) })
    }

    @Test
    fun aTabTheExampleShowsCannotBeDraggedOffTheBar() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        advance(toRest)
        // Calendar's tab is the example's: Calendar is still in the grid as stored.
        val calendar = boundsOf(BAR_TAG + CALENDAR.id).center
        val score = boundsOf(TILE_TAG + SCORE.id).center

        rule.onRoot().performTouchInput {
            down(calendar)
            moveTo(score)
            up()
        }
        advance(600L)

        // It never lifted: no tick, nothing on the bar changed.
        assertEquals(0, haptics)
        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY), rule.runOnIdle { edit.tabs })
        assertEquals(emptyList<List<AppFeature>>(), stored)
    }

    @Test
    fun aTileTakenAsTheExampleEndsLandsOnTheTabUnderTheFinger() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        advance(toRest)
        val score = boundsOf(TILE_TAG + SCORE.id).center
        val library = boundsOf(BAR_TAG + LIBRARY.id).center

        // One move onto Library while the bar is still the example's; the finger lifts a frame on, still.
        rule.onRoot().performTouchInput {
            down(score)
            moveTo(library, delayMillis = 0L)
        }
        advance(32L)
        rule.onRoot().performTouchInput { up() }
        advance(600L)

        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, SCORE), rule.runOnIdle { edit.tabs })
    }

    @Test
    fun aQuickTapOnARealTabWhileTheExampleShowsSelectsIt() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        advance(toRest)

        rule.onNodeWithTag(BAR_TAG + CLASS_TABLE.id).performTouchInput {
            down(center)
            up()
        }
        advance(100L)

        rule.runOnIdle { assertEquals(CLASS_TABLE, edit.selected) }
    }

    @Test
    fun resetByKeyboardWhileTheExampleShowsItsSwapShowsTheDefaultsAtOnce() {
        show(HOME, CLASS_TABLE, SCORE, LIBRARY)
        advance(toRest)
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertIsSelected()

        // No touch: the example is not ended by one.
        rule.onNodeWithTag(RESET_TAG).performSemanticsAction(SemanticsActions.OnClick)
        advance(100L)

        assertEquals(AppFeature.defaultTabs, rule.runOnIdle { edit.tabs })
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertDoesNotExist()
        rule.onNodeWithTag(BAR_TAG + SCHOOL_MAIL.id).assertExists()
        rule.onNodeWithTag(EXAMPLE_TAG).assertDoesNotExist()
    }

    @Test
    fun showMeAfterATabLeftTheBarLandsOnTheNewMiddle() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        advance(toRest + toEnd)

        // Mail leaves the bar: Home, Class table, Library, the slot and More, Library in the middle.
        val remove = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.action_remove)
        val actions = rule.onNodeWithTag(BAR_TAG + SCHOOL_MAIL.id).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        rule.runOnIdle { actions.single { it.label == remove }.action() }
        advance(100L)
        rule.onNodeWithTag(SHOW_EXAMPLE_TAG).performClick()
        advance(EXAMPLE_REPLAY_START_MS + EXAMPLE_HOLD_MS + EXAMPLE_GLIDE_MS + 100L)

        // Calendar shows in Library's place.
        rule.onNodeWithTag(BAR_TAG + CALENDAR.id).assertIsSelected()
        rule.onNodeWithTag(BAR_TAG + LIBRARY.id).assertDoesNotExist()
    }

    @Test
    fun aDragStartedOverTheExamplesSwapLandsOnTheRealBar() {
        show(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        advance(toRest)
        // Calendar rests in Mail's place; the finger goes for that place with Score.
        val place = boundsOf(BAR_TAG + CALENDAR.id).center
        val start = boundsOf(TILE_TAG + SCORE.id)

        rule.onNodeWithTag(TILE_TAG + SCORE.id).performTouchInput {
            down(center)
            moveTo(center + Offset(0f, 80f))
        }
        advance(48L)
        rule.onNodeWithTag(TILE_TAG + SCORE.id).performTouchInput {
            val end = place - start.topLeft
            repeat(8) { step -> moveTo(center + (end - center) * ((step + 1f) / 8)) }
            up()
        }
        advance(600L)

        assertEquals(listOf(HOME, CLASS_TABLE, SCORE, LIBRARY), rule.runOnIdle { edit.tabs })
    }
}
