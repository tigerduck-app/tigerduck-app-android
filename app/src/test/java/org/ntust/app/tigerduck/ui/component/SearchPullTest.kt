package org.ntust.app.tigerduck.ui.component

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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

        assertEquals("left past half way, it settles open", 60f, drawer.revealPx, 0.01f)
    }

    /**
     * A drawer left past half way, its settle stepped a frame at a time by the test; a finger's
     * drag comes in mid-spring, and must own the drawer from then on.
     */
    private fun dragMidSettle(settle: suspend () -> Unit) = runTest {
        pull.onPostScroll(Offset.Zero, Offset(0f, 60f), NestedScrollSource.UserInput)
        pull.onPreScroll(Offset(0f, -25f), NestedScrollSource.UserInput)
        val clock = BroadcastFrameClock()
        var time = 0L
        fun frame() {
            time += 16_000_000L
            clock.sendFrame(time)
            runCurrent()
        }
        val settling = launch(clock) { settle() }
        runCurrent()
        repeat(4) { frame() }
        val midSpring = drawer.revealPx
        assertTrue("the settle is under way at $midSpring", midSpring > 35f && midSpring < 60f)

        val used = pull.onPreScroll(Offset(0f, -10f), NestedScrollSource.UserInput)
        repeat(40) { frame() }

        assertEquals(-10f, used.y, 0.01f)
        assertEquals("the drag's deltas win", midSpring - 10f, drawer.revealPx, 0.01f)
        settling.cancel()
    }

    @Test
    fun `a drag that comes in while a fling's settle springs owns the drawer`() =
        dragMidSettle { pull.onPostFling(Velocity.Zero, Velocity.Zero) }

    @Test
    fun `a drag that comes in while a release's settle springs owns the drawer`() =
        dragMidSettle { pull.onPreFling(Velocity.Zero) }

    @Test
    fun `a drawer already at rest after a fling stays where it is`() = runBlocking(InstantFrames()) {
        pull.onPostScroll(Offset.Zero, Offset(0f, 60f), NestedScrollSource.UserInput)
        pull.onPreFling(Velocity.Zero)
        pull.onPostFling(Velocity.Zero, Velocity.Zero)

        assertEquals(60f, drawer.revealPx, 0.01f)
    }
}
