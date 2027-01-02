package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.AppFeature.CLASS_TABLE
import org.ntust.app.tigerduck.data.model.AppFeature.HOME
import org.ntust.app.tigerduck.data.model.AppFeature.LIBRARY
import org.ntust.app.tigerduck.data.model.AppFeature.SCHOOL_MAIL
import org.ntust.app.tigerduck.ui.screen.settings.tabeditor.DropTarget.Tab

/**
 * The tab editor's gestures on a bar laid out by hand: the places a drag hits are the bar's as
 * stored, for the whole drag: not a preview's left on the layout for a frame, as one leaves or as
 * the example ends.
 */
class TabEditorGesturesTest {

    private val drag = TabDrag()
    private var edit = TabBarEdit(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY))
    private val gestures = TabEditorGestures(drag, { edit }, { edit = it }, {}, TestScope(), reach = 40f, slack = 16f)

    /** The bar laid out as [tabs], each in a 100-wide place from x = 0, as the bar's layout tells the drag. */
    private fun layOut(vararg tabs: AppFeature) {
        drag.cells.clear()
        tabs.forEachIndexed { i, tab -> drag.cells[Tab(tab)] = Rect(i * 100f, 1000f, i * 100f + 100f, 1080f) }
        drag.cellsTabs = tabs.toList()
    }

    @Test
    fun aDragBackOnItsOwnPlaceHitsTheStoredBarNotTheLastPreviewsLayout() {
        layOut(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val libraryAt = drag.cells.getValue(Tab(LIBRARY))
        val lift = Lift(LIBRARY, fromBar = true, bounds = libraryAt, grab = libraryAt.center - libraryAt.topLeft)
        gestures.lift(lift)

        // Library over Class table: the preview [Home, Library, Class table, Mail], laid out as such.
        gestures.move(lift, Offset(-200f, 0f))
        assertEquals(Tab(CLASS_TABLE), drag.target)
        layOut(HOME, LIBRARY, CLASS_TABLE, SCHOOL_MAIL)

        // Back on its own place: no target, so no preview, while the layout is a frame behind.
        gestures.move(lift, Offset(200f, 0f))
        assertNull(drag.target)
        assertNull(drag.preview)
        gestures.move(lift, Offset(4f, 0f))

        assertNull(drag.target)
        assertNull(drag.preview)
    }

    @Test
    fun aDragBegunWhileThePlacesAreAPreviewsHitsNothingUntilTheBarIsLaidOutAsStored() {
        // The example's preview [Home, Class table, Calendar, Library] is still laid out.
        layOut(HOME, CLASS_TABLE, AppFeature.CALENDAR, LIBRARY)
        val scoreAt = Rect(0f, 500f, 100f, 600f)
        val lift = Lift(AppFeature.SCORE, fromBar = false, bounds = scoreAt, grab = scoreAt.center - scoreAt.topLeft)
        gestures.lift(lift)

        // Onto Mail's place, where the preview has Calendar.
        gestures.move(lift, Offset(200f, 490f))
        assertNull(drag.target)

        // A frame on, the bar is laid out as stored; the finger lifts where it is.
        layOut(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        gestures.release(lift)
        assertEquals(listOf(HOME, CLASS_TABLE, AppFeature.SCORE, LIBRARY), edit.tabs)
    }

    @Test
    fun aBarThatMovesAsAWholeAfterTheDragTookItsPlacesIsMatchedWhereItIsNow() {
        // The page still sliding in: the bar 300 to the right of where it settles.
        layOut(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        drag.cells.replaceAll { _, cell -> cell.translate(300f, 0f) }
        drag.bar = Rect(300f, 1000f, 700f, 1080f)
        val scoreAt = Rect(0f, 500f, 100f, 600f)
        val lift = Lift(AppFeature.SCORE, fromBar = false, bounds = scoreAt, grab = scoreAt.center - scoreAt.topLeft)
        gestures.lift(lift)

        // Settled: the bar and its places 300 to the left. The finger goes to Mail where it is now.
        layOut(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        drag.bar = Rect(0f, 1000f, 400f, 1080f)
        gestures.move(lift, Offset(200f, 490f))

        assertEquals(Tab(SCHOOL_MAIL), drag.target)
    }

    @Test
    fun aTabIsLeavingOnlyWhileItIsHeldOverTheGrid() {
        layOut(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)
        val mailAt = drag.cells.getValue(Tab(SCHOOL_MAIL))
        val lift = Lift(SCHOOL_MAIL, fromBar = true, bounds = mailAt, grab = mailAt.center - mailAt.topLeft)
        gestures.lift(lift)
        assertNull(drag.leaving)

        gestures.move(lift, Offset(0f, -500f))
        assertEquals(SCHOOL_MAIL, drag.leaving)
        gestures.move(lift, Offset(0f, 500f))
        assertNull(drag.leaving)

        gestures.move(lift, Offset(0f, -500f))
        gestures.cancel(lift)
        assertNull(drag.leaving)
        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY), edit.tabs)
    }
}
