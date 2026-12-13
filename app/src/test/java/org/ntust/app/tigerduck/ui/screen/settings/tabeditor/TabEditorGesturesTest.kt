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
 * The tab editor's gestures on a bar laid out by hand: the places a drag hits stay the bar's as
 * stored for the whole drag, also for the frame after a preview leaves, when the layout still
 * shows it.
 */
class TabEditorGesturesTest {

    private val drag = TabDrag()
    private var edit = TabBarEdit(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY))
    private val gestures = TabEditorGestures(drag, { edit }, { edit = it }, {}, TestScope(), reach = 40f, slack = 16f)

    /** [tabs] in a row of 100-wide places on the bar, from x = 0. */
    private fun laidOut(vararg tabs: AppFeature): Map<DropTarget, Rect> =
        tabs.mapIndexed { i, tab -> Tab(tab) to Rect(i * 100f, 1000f, i * 100f + 100f, 1080f) }.toMap()

    @Test
    fun aDragBackOnItsOwnPlaceHitsTheStoredBarNotTheLastPreviewsLayout() {
        drag.cells.putAll(laidOut(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY))
        val libraryAt = drag.cells.getValue(Tab(LIBRARY))
        val lift = Lift(LIBRARY, fromBar = true, bounds = libraryAt, grab = libraryAt.center - libraryAt.topLeft)
        gestures.lift(lift)

        // Library over Class table: the preview [Home, Library, Class table, Mail], laid out as such.
        gestures.move(lift, Offset(-200f, 0f))
        assertEquals(Tab(CLASS_TABLE), drag.target)
        drag.cells.clear()
        drag.cells.putAll(laidOut(HOME, LIBRARY, CLASS_TABLE, SCHOOL_MAIL))

        // Back on its own place: no target, so no preview, while the layout is a frame behind.
        gestures.move(lift, Offset(200f, 0f))
        assertNull(drag.target)
        assertNull(drag.preview)
        gestures.move(lift, Offset(4f, 0f))

        assertNull(drag.target)
        assertNull(drag.preview)
    }
}
