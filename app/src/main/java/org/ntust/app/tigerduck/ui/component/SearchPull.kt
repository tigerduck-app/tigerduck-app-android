package org.ntust.app.tigerduck.ui.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity

/**
 * Pulls a [SearchDrawer] open, as iOS pulls its search field down: a drag past the top of the list
 * this is set on opens it, and the list scrolling on shuts it first while [drawerInView]. A finger
 * let go part way, or a fling that ends with it part way, sends it the rest of the way, and a pinned
 * drawer stays ([SearchRevealState.pinned]).
 *
 * It takes only as much of a pull as the drawer has left to open: the rest goes on to whatever
 * pulls around the list, so under a pull to refresh one long pull opens the field and refreshes,
 * as on iOS.
 */
class SearchPull(
    private val reveal: SearchRevealState,
    /** Whether the drawer is on screen: always for one above the list, only near its top for one in it. */
    private val drawerInView: () -> Boolean = { true },
) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
        if (available.y < 0f && drawerInView()) Offset(0f, reveal.consume(available.y)) else Offset.Zero

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (available.y > 0f && source == NestedScrollSource.UserInput) Offset(0f, reveal.consume(available.y)) else Offset.Zero

    override suspend fun onPreFling(available: Velocity): Velocity {
        reveal.settle()
        return Velocity.Zero
    }

    /**
     * Settles it again once the fling is over: the fling scrolls on after the release settled it,
     * and a list that cannot move hands those deltas to the drawer, which would otherwise be left
     * part way shut, clipping the field.
     */
    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        reveal.settle()
        return Velocity.Zero
    }
}
