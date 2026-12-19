package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.data.model.AppFeature.CALENDAR
import org.ntust.app.tigerduck.data.model.AppFeature.CLASS_TABLE
import org.ntust.app.tigerduck.data.model.AppFeature.HOME
import org.ntust.app.tigerduck.data.model.AppFeature.LIBRARY
import org.ntust.app.tigerduck.data.model.AppFeature.SCHOOL_MAIL

/**
 * Where the editor's hints point: the example lands on what sits at the bar's middle, and the
 * arrow under the bar's title runs from the title to that middle.
 */
class TabEditorHintsTest {

    private fun cell(left: Float) = Rect(left, 500f, left + 80f, 580f)

    private val bar = Rect(0f, 500f, 400f, 580f)

    @Test
    fun theExampleLandsOnTheTabAtTheBarsMiddle() {
        val edit = TabBarEdit(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY))
        // Four tabs and More, which takes nothing and has no cell, each 80 wide.
        val cells = mapOf<DropTarget, Rect>(
            DropTarget.Tab(HOME) to cell(0f),
            DropTarget.Tab(CLASS_TABLE) to cell(80f),
            DropTarget.Tab(SCHOOL_MAIL) to cell(160f),
            DropTarget.Tab(LIBRARY) to cell(240f),
        )

        assertEquals(DropTarget.Tab(SCHOOL_MAIL), exampleTarget(CALENDAR, edit, cells, bar))
    }

    @Test
    fun theExampleLandsInTheEmptySlotWhenItIsAtTheMiddle() {
        val edit = TabBarEdit(listOf(HOME, CLASS_TABLE))
        val cells = mapOf<DropTarget, Rect>(
            DropTarget.Tab(HOME) to Rect(0f, 500f, 100f, 580f),
            DropTarget.Tab(CLASS_TABLE) to Rect(100f, 500f, 200f, 580f),
            DropTarget.Slot to Rect(200f, 500f, 300f, 580f),
        )

        assertEquals(DropTarget.Slot, exampleTarget(CALENDAR, edit, cells, bar))
    }

    @Test
    fun withNothingAtTheMiddleTheExampleTakesTheNearestTab() {
        val edit = TabBarEdit(listOf(HOME))
        val cells = mapOf<DropTarget, Rect>(DropTarget.Tab(HOME) to cell(0f))
        val full = TabBarEdit(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY))

        assertEquals(DropTarget.Tab(HOME), exampleTarget(CALENDAR, full, cells, bar))
        // A bar with room but no slot on screen yet: the tab is still a place it can land.
        assertEquals(DropTarget.Tab(HOME), exampleTarget(CALENDAR, edit, cells, bar))
    }

    @Test
    fun theExampleNeedsABarOnScreen() {
        val edit = TabBarEdit(listOf(HOME))

        assertEquals(null, exampleTarget(CALENDAR, edit, emptyMap(), bar))
    }

    @Test
    fun theArrowRunsFromAfterTheTitleToTheBarsMiddle() {
        val (start, end) = arrowEnds(titleEnd = 120f, titleMidY = 20f, titleBottom = 32f, width = 400f, bottom = 70f, gap = 8f)

        assertEquals(Offset(128f, 20f), start)
        assertEquals(Offset(200f, 70f), end)
    }

    @Test
    fun aTitleReachingPastTheMiddleHasTheArrowStartUnderIt() {
        val (start, end) = arrowEnds(titleEnd = 260f, titleMidY = 20f, titleBottom = 32f, width = 400f, bottom = 70f, gap = 8f)

        assertEquals(Offset(224f, 36f), start)
        assertEquals(Offset(200f, 70f), end)
    }
}
