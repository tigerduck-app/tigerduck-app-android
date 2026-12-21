package org.ntust.app.tigerduck.ui.component

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pull that opens a search drawer at a list's top leaves it open or shut, never part way, once a gesture ends. */
class SearchPullTest {

    /** Frames at once, so a settle runs to its end inside the test. */
    private class InstantFrames : MonotonicFrameClock {
        private var time = 0L

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            time += 16_000_000L
            return onFrame(time)
        }
    }

    private val drawer = SearchRevealState(initialMaxPx = 60f)
    private val pull = SearchPull(drawer)

    private fun assertAtRest() =
        assertTrue("drawer at ${drawer.revealPx}", drawer.revealPx == 0f || drawer.revealPx == 60f)

    @Test
    fun `a fling's own scroll that shuts a drawer part way is settled once the fling ends`() = runBlocking(InstantFrames()) {
        // Revealed by a pull at the top, then a short flick up, less than half the drawer.
        pull.onPostScroll(Offset.Zero, Offset(0f, 60f), NestedScrollSource.UserInput)
        pull.onPreScroll(Offset(0f, -20f), NestedScrollSource.UserInput)
        pull.onPreFling(Velocity(0f, -3_000f))
        assertEquals("the finger's release settles it open", 60f, drawer.revealPx, 0.01f)

        // The fling scrolls on: a list that cannot move hands its deltas to the drawer.
        pull.onPreScroll(Offset(0f, -25f), NestedScrollSource.SideEffect)
        pull.onPostFling(Velocity.Zero, Velocity(0f, -1_000f))

        assertAtRest()
    }

    @Test
    fun `a drawer already at rest after a fling stays where it is`() = runBlocking(InstantFrames()) {
        pull.onPostScroll(Offset.Zero, Offset(0f, 60f), NestedScrollSource.UserInput)
        pull.onPreFling(Velocity.Zero)
        pull.onPostFling(Velocity.Zero, Velocity.Zero)

        assertEquals(60f, drawer.revealPx, 0.01f)
    }
}
