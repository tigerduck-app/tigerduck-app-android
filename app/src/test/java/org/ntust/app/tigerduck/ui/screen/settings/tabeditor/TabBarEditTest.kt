package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.AppFeature.ANNOUNCEMENTS
import org.ntust.app.tigerduck.data.model.AppFeature.CALENDAR
import org.ntust.app.tigerduck.data.model.AppFeature.CLASS_TABLE
import org.ntust.app.tigerduck.data.model.AppFeature.COURSE_SELECTION
import org.ntust.app.tigerduck.data.model.AppFeature.HOME
import org.ntust.app.tigerduck.data.model.AppFeature.LIBRARY
import org.ntust.app.tigerduck.data.model.AppFeature.MORE
import org.ntust.app.tigerduck.data.model.AppFeature.SCHOOL_MAIL
import org.ntust.app.tigerduck.data.model.AppFeature.SCORE
import org.ntust.app.tigerduck.data.model.AppFeature.SETTINGS
import org.ntust.app.tigerduck.ui.screen.settings.tabeditor.DropTarget.Grid
import org.ntust.app.tigerduck.ui.screen.settings.tabeditor.DropTarget.Slot
import org.ntust.app.tigerduck.ui.screen.settings.tabeditor.DropTarget.Tab

/**
 * The tab editor's rules, apart from its screen: a feature dropped or tapped onto the bar takes a
 * tab's place, the empty slot, or another tab's position; a tab dropped on the grid leaves the bar,
 * never its last; More is never a target and never moves; the bar holds at most four.
 */
class TabBarEditTest {

    private val full = TabBarEdit(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY))
    private val three = TabBarEdit(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL))

    @Test
    fun `the grid offers every pinnable feature not on the bar, in the pinnable order`() {
        assertEquals(AppFeature.pinnableFeatures - full.tabs.toSet(), full.available)
        assertEquals(listOf(CALENDAR, ANNOUNCEMENTS, LIBRARY), three.available.take(3))
    }

    @Test
    fun `the bar shows its empty slot only while it holds fewer than four`() {
        assertTrue(three.hasRoom)
        assertFalse(full.hasRoom)
        assertEquals(AppFeature.MAX_CUSTOM_TABS, full.tabs.size)
    }

    @Test
    fun `a feature dropped on a tab takes its place, and the tab goes back to the grid where it was`() {
        val edited = full.drop(CALENDAR, Tab(SCHOOL_MAIL))

        assertEquals(listOf(HOME, CLASS_TABLE, CALENDAR, LIBRARY), edited.tabs)
        assertTrue(SCHOOL_MAIL in edited.available)
        assertFalse(CALENDAR in edited.available)
        assertEquals(AppFeature.pinnableFeatures.filter { it in edited.available }, edited.available)
    }

    @Test
    fun `a feature dropped on the empty slot joins the bar at its end`() {
        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, SCORE), three.drop(SCORE, Slot).tabs)
    }

    @Test
    fun `a full bar has no slot to drop on`() {
        assertSame(full, full.drop(SCORE, Slot))
        assertFalse(full.canDrop(SCORE, Slot))
    }

    @Test
    fun `a tab dropped on another tab moves to its place, the tabs between shifting over`() {
        // [A B C D], D dragged back two onto B: [A D B C].
        assertEquals(listOf(HOME, LIBRARY, CLASS_TABLE, SCHOOL_MAIL), full.drop(LIBRARY, Tab(CLASS_TABLE)).tabs)
        assertEquals(listOf(CLASS_TABLE, SCHOOL_MAIL, LIBRARY, HOME), full.drop(HOME, Tab(LIBRARY)).tabs)
        // Neighbors trade places.
        assertEquals(listOf(HOME, SCHOOL_MAIL, CLASS_TABLE, LIBRARY), full.drop(SCHOOL_MAIL, Tab(CLASS_TABLE)).tabs)
    }

    @Test
    fun `a tab dropped on itself changes nothing`() {
        assertSame(full, full.drop(HOME, Tab(HOME)))
        assertFalse(full.canDrop(HOME, Tab(HOME)))
    }

    @Test
    fun `a tab dropped on the empty slot moves to the bar's end`() {
        assertEquals(listOf(CLASS_TABLE, SCHOOL_MAIL, HOME), three.drop(HOME, Slot).tabs)
        assertSame(three, three.drop(SCHOOL_MAIL, Slot))
    }

    @Test
    fun `a tab dropped on the grid leaves the bar and goes back to the grid`() {
        val edited = full.drop(CLASS_TABLE, Grid)

        assertEquals(listOf(HOME, SCHOOL_MAIL, LIBRARY), edited.tabs)
        assertTrue(CLASS_TABLE in edited.available)
        assertTrue(edited.hasRoom)
    }

    @Test
    fun `the last tab never leaves the bar`() {
        val one = TabBarEdit(listOf(LIBRARY))

        assertSame(one, one.drop(LIBRARY, Grid))
        assertFalse(one.canDrop(LIBRARY, Grid))
        assertTrue(TabBarEdit(listOf(HOME, LIBRARY)).canDrop(LIBRARY, Grid))
    }

    @Test
    fun `a feature from the grid dropped back on the grid changes nothing`() {
        assertSame(full, full.drop(CALENDAR, Grid))
    }

    @Test
    fun `More is never a target and never moves`() {
        assertSame(full, full.drop(CALENDAR, Tab(MORE)))
        assertSame(full, full.drop(HOME, Tab(MORE)))
        listOf(Tab(HOME), Slot, Grid).forEach { target ->
            assertSame(three, three.drop(MORE, target))
        }
    }

    @Test
    fun `only a pinnable feature joins the bar`() {
        assertSame(three, three.drop(SETTINGS, Slot))
        assertSame(three, three.drop(COURSE_SELECTION, Tab(HOME)))
    }

    @Test
    fun `a tap selects a feature, and a second tap on it lets it go`() {
        val picked = full.tap(SCORE)
        assertEquals(SCORE, picked.selected)
        assertNull(picked.tap(SCORE).selected)
        assertEquals(full.tabs, picked.tap(SCORE).tabs)
    }

    @Test
    fun `a selected feature tapped onto a tab takes its place`() {
        val edited = full.tap(SCORE).tap(CLASS_TABLE)

        assertEquals(listOf(HOME, SCORE, SCHOOL_MAIL, LIBRARY), edited.tabs)
        assertNull(edited.selected)
    }

    @Test
    fun `a selected feature tapped onto the empty slot joins the bar`() {
        val edited = three.tap(SCORE).tapSlot()

        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, SCORE), edited.tabs)
        assertNull(edited.selected)
    }

    @Test
    fun `tapping another feature in the grid moves the selection to it`() {
        assertEquals(CALENDAR, full.tap(SCORE).tap(CALENDAR).selected)
        assertEquals(full.tabs, full.tap(SCORE).tap(CALENDAR).tabs)
    }

    @Test
    fun `a selected tab tapped onto another tab moves to its place`() {
        val edited = full.tap(HOME).tap(SCHOOL_MAIL)

        assertEquals(listOf(CLASS_TABLE, SCHOOL_MAIL, HOME, LIBRARY), edited.tabs)
        assertNull(edited.selected)
    }

    @Test
    fun `a feature in the grid tapped while a tab is selected takes the tab's place`() {
        val edited = full.tap(LIBRARY).tap(CALENDAR)

        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, CALENDAR), edited.tabs)
        assertNull(edited.selected)
    }

    @Test
    fun `the empty slot tapped with nothing selected changes nothing`() {
        assertSame(three, three.tapSlot())
    }

    @Test
    fun `More can't be selected, nor be tapped onto`() {
        assertSame(full, full.tap(MORE))
        val picked = full.tap(SCORE)
        assertSame(picked, picked.tap(MORE))
    }

    @Test
    fun `a drop that changes the bar lets the selection go`() {
        assertNull(full.tap(SCORE).drop(CALENDAR, Tab(HOME)).selected)
        assertEquals(SCORE, full.tap(SCORE).drop(CALENDAR, Grid).selected)
    }

    @Test
    fun `a selected tab that leaves the bar by a drop is no longer selected`() {
        assertNull(full.tap(LIBRARY).drop(LIBRARY, Grid).selected)
    }

    private val cells = mapOf<DropTarget, Rect>(
        Tab(HOME) to Rect(0f, 1000f, 100f, 1080f),
        Tab(CLASS_TABLE) to Rect(100f, 1000f, 200f, 1080f),
        Slot to Rect(200f, 1000f, 300f, 1080f),
    )

    @Test
    fun `the point over a cell of the bar picks its tab or the slot`() {
        assertEquals(Tab(HOME), targetAt(Offset(50f, 1040f), cells, reach = 40f))
        assertEquals(Tab(CLASS_TABLE), targetAt(Offset(150f, 1001f), cells, reach = 40f))
        assertEquals(Slot, targetAt(Offset(250f, 1079f), cells, reach = 40f))
    }

    @Test
    fun `a point just above a cell still picks it, as the finger covers what it drags`() {
        assertEquals(Tab(CLASS_TABLE), targetAt(Offset(150f, 970f), cells, reach = 40f))
    }

    @Test
    fun `a point well above the bar is the grid`() {
        assertEquals(Grid, targetAt(Offset(150f, 900f), cells, reach = 40f))
        assertEquals(Grid, targetAt(Offset(350f, 10f), cells, reach = 40f))
    }

    @Test
    fun `a point over More's cell or below the bar is no target`() {
        assertNull(targetAt(Offset(350f, 1040f), cells, reach = 40f))
        assertNull(targetAt(Offset(50f, 1200f), cells, reach = 40f))
        assertNull(targetAt(Offset(50f, 500f), emptyMap(), reach = 40f))
    }

    @Test
    fun `the grid keeps a feature from it in its place while a preview has it on the bar`() {
        val edit = TabBarEdit(listOf(AppFeature.HOME, AppFeature.SCHOOL_MAIL))
        val preview = edit.drop(AppFeature.CALENDAR, DropTarget.Tab(AppFeature.SCHOOL_MAIL))

        val grid = preview.gridKeeping(AppFeature.CALENDAR)

        assertTrue(AppFeature.CALENDAR in grid)
        assertTrue(AppFeature.SCHOOL_MAIL in grid)
        assertEquals(edit.available.size + 1, grid.size)
        assertEquals(preview.available, preview.gridKeeping(null))
    }

    // The bar's cells with an 8-wide gap between each, as NavigationBar spaces its items.
    private val gapped = mapOf<DropTarget, Rect>(
        Tab(HOME) to Rect(0f, 1000f, 96f, 1080f),
        Tab(CLASS_TABLE) to Rect(104f, 1000f, 200f, 1080f),
    )

    private fun held(at: Offset, holding: DropTarget?) =
        heldTarget(targetAt(at, gapped, reach = 40f), holding, at, gapped, reach = 40f, slack = 16f)

    @Test
    fun `a drag keeps the tab it is over through the gap to the next, over More and below the bar`() {
        assertEquals(Tab(HOME), held(Offset(100f, 1040f), holding = Tab(HOME)))
        assertEquals(Tab(CLASS_TABLE), held(Offset(300f, 1040f), holding = Tab(CLASS_TABLE)))
        assertEquals(Tab(HOME), held(Offset(50f, 1200f), holding = Tab(HOME)))
        // Into the next cell, it takes that one.
        assertEquals(Tab(CLASS_TABLE), held(Offset(150f, 1040f), holding = Tab(HOME)))
    }

    @Test
    fun `a drag leaves the bar for the grid only past the slack above the reach`() {
        // The reach ends at 960: up to 16 above that it still holds the tab.
        assertEquals(Tab(HOME), held(Offset(50f, 950f), holding = Tab(HOME)))
        assertEquals(Grid, held(Offset(50f, 940f), holding = Tab(HOME)))
    }

    @Test
    fun `with nothing held, a drag takes what is under the finger`() {
        assertNull(held(Offset(100f, 1040f), holding = null))
        assertEquals(Grid, held(Offset(50f, 950f), holding = null))
        assertNull(held(Offset(100f, 1040f), holding = Grid))
    }
}
