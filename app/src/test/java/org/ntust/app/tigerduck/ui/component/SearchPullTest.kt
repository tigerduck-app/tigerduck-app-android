package org.ntust.app.tigerduck.ui.component

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pull that opens a search drawer at a list's top leaves it open or shut, never part way, once
 * a gesture ends or a wheel goes quiet, and never settles it from under a finger.
 */
class SearchPullTest {

    /** Frames at once, so a settle runs to its end inside the test. */
    private class InstantFrames : MonotonicFrameClock {
        private var time = 0L

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            time += 16_000_000L
            return onFrame(time)
        }
    }

    /** A frame clock the test steps, 16 ms a frame, running what each frame resumes. */
    private class SteppedFrames(private val test: TestScope) {
        val clock = BroadcastFrameClock()
        private var time = 0L

        fun run(frames: Int) = repeat(frames) {
            time += 16_000_000L
            clock.sendFrame(time)
            test.runCurrent()
        }
    }

    private val drawer = SearchRevealState(initialMaxPx = 60f)

    @Test
    fun `a fling's own scroll that shuts a drawer part way is settled once the fling ends`() = runBlocking(InstantFrames()) {
        val pull = SearchPull(drawer, this)
        // Revealed by a pull at the top, then a short flick up, less than half the drawer.
        pull.pressed = true
        pull.onPostScroll(Offset.Zero, Offset(0f, 60f), NestedScrollSource.UserInput)
        pull.onPreScroll(Offset(0f, -20f), NestedScrollSource.UserInput)
        pull.pressed = false
        pull.onPreFling(Velocity(0f, -3_000f))
        assertEquals("the finger's release settles it open", 60f, drawer.revealPx, 0.01f)

        // The fling scrolls on: a list that cannot move hands its deltas to the drawer.
        pull.onPreScroll(Offset(0f, -25f), NestedScrollSource.SideEffect)
        pull.onPostFling(Velocity.Zero, Velocity(0f, -1_000f))

        assertEquals("left past half way, it settles open", 60f, drawer.revealPx, 0.01f)
    }

    @Test
    fun `a drawer already at rest after a fling stays where it is`() = runBlocking(InstantFrames()) {
        val pull = SearchPull(drawer, this)
        pull.onPostScroll(Offset.Zero, Offset(0f, 60f), NestedScrollSource.UserInput)
        pull.onPreFling(Velocity.Zero)
        pull.onPostFling(Velocity.Zero, Velocity.Zero)

        assertEquals(60f, drawer.revealPx, 0.01f)
    }

    /**
     * A drawer a finger left past half way, its settle stepped a frame at a time by the test; a
     * finger's drag comes in mid-spring, and must own the drawer from then on.
     */
    private fun dragMidSettle(settle: suspend (SearchPull) -> Unit) = runTest {
        val frames = SteppedFrames(this)
        val pull = SearchPull(drawer, backgroundScope + frames.clock)
        pull.pressed = true
        pull.onPostScroll(Offset.Zero, Offset(0f, 60f), NestedScrollSource.UserInput)
        pull.onPreScroll(Offset(0f, -25f), NestedScrollSource.UserInput)
        pull.pressed = false
        backgroundScope.launch(frames.clock) { settle(pull) }
        runCurrent()
        frames.run(4)
        val midSpring = drawer.revealPx
        assertTrue("the settle is under way at $midSpring", midSpring > 35f && midSpring < 60f)

        pull.pressed = true
        val used = pull.onPreScroll(Offset(0f, -10f), NestedScrollSource.UserInput)
        frames.run(40)

        assertEquals(-10f, used.y, 0.01f)
        assertEquals("the drag's deltas win", midSpring - 10f, drawer.revealPx, 0.01f)
    }

    @Test
    fun `a drag that comes in while a fling's settle springs owns the drawer`() =
        dragMidSettle { it.onPostFling(Velocity.Zero, Velocity.Zero) }

    @Test
    fun `a drag that comes in while a release's settle springs owns the drawer`() =
        dragMidSettle { it.onPreFling(Velocity.Zero) }

    /** An open drawer, a pull on it, and the test's frames, for scrolls with no press and no fling after them: a wheel's. */
    private fun wheel(test: suspend TestScope.(SearchPull, SteppedFrames) -> Unit) = runTest {
        val frames = SteppedFrames(this)
        val pull = SearchPull(drawer, backgroundScope + frames.clock)
        drawer.consume(60f)
        test(pull, frames)
    }

    private fun SearchPull.notch(deltaPx: Float) = onPreScroll(Offset(0f, deltaPx), NestedScrollSource.UserInput)

    /**
     * A release whose settle runs to its end at once, before any of the test's own frames: a wait it
     * left running is still to come, for the test to see.
     */
    private fun TestScope.flingSettlesAtOnce(pull: SearchPull) {
        backgroundScope.launch(InstantFrames()) { pull.onPreFling(Velocity.Zero) }
        runCurrent()
    }

    @Test
    fun `a wheel's scroll that leaves the drawer part way settles it once the wheel goes quiet`() = wheel { pull, frames ->
        pull.notch(-20f)
        frames.run(6)
        assertEquals("left alone while the wheel may turn again", 40f, drawer.revealPx, 0.01f)

        frames.run(60)

        assertEquals("past half way, it settles open", 60f, drawer.revealPx, 0.01f)
    }

    @Test
    fun `each notch restarts the wait, and the drawer settles the way the last one left it`() = wheel { pull, frames ->
        pull.notch(-20f)
        frames.run(6)
        pull.notch(-15f)
        // 144 ms after the second notch and 240 after the first: a wait the first one left running
        // would have the drawer visibly on its way by now.
        frames.run(9)
        assertEquals("the second notch's wait is not over", 25f, drawer.revealPx, 0.01f)

        frames.run(60)

        assertEquals("short of half way, it settles shut", 0f, drawer.revealPx, 0.01f)
    }

    @Test
    fun `a finger held still part way is not settled from under it`() = wheel { pull, frames ->
        pull.pressed = true
        pull.notch(-20f)

        frames.run(60)

        assertEquals(40f, drawer.revealPx, 0.01f)
    }

    /** A wheel's notch at the list's top: the list cannot move, so it comes after the list as well as before it. */
    private fun SearchPull.pullDownNotch(deltaPx: Float) {
        onPreScroll(Offset(0f, deltaPx), NestedScrollSource.UserInput)
        onPostScroll(Offset.Zero, Offset(0f, deltaPx), NestedScrollSource.UserInput)
    }

    /** A drawer shut at a list's top, and the test's frames, for wheel notches that pull it down. */
    private fun pullDown(test: suspend TestScope.(SearchPull, SteppedFrames) -> Unit) = runTest {
        val frames = SteppedFrames(this)
        test(SearchPull(drawer, backgroundScope + frames.clock), frames)
    }

    @Test
    fun `pull-down notches leave no settle running until the wheel has been quiet after the last`() = pullDown { pull, frames ->
        var opened = 0f
        repeat(4) { notch ->
            pull.pullDownNotch(8f)
            opened += 8f
            // 112 ms to the next notch; 128 after the last, short of the wait.
            repeat(if (notch < 3) 7 else 8) { frame ->
                frames.run(1)
                assertEquals("notch ${notch + 1}, frame ${frame + 1}", opened, drawer.revealPx, 0.01f)
            }
        }

        frames.run(60)

        assertEquals("past half way once quiet, it settles open", 60f, drawer.revealPx, 0.01f)
    }

    @Test
    fun `a drag after pull-down notches ends every wait they started`() = pullDown { pull, frames ->
        pull.pullDownNotch(10f)
        frames.run(2)
        pull.pullDownNotch(10f)
        frames.run(3)
        pull.pressed = true
        pull.onPreScroll(Offset(0f, -5f), NestedScrollSource.UserInput)

        frames.run(60)

        assertEquals("the finger holds it where it left it", 15f, drawer.revealPx, 0.01f)
    }

    @Test
    fun `a fling after pull-down notches ends every wait they started`() = pullDown { pull, frames ->
        pull.pullDownNotch(10f)
        frames.run(2)
        pull.pullDownNotch(10f)
        frames.run(2)
        flingSettlesAtOnce(pull)
        assertEquals("the release settles it shut from 20", 0f, drawer.revealPx, 0.01f)

        // The fling's own scroll, not a finger's: nothing but its end may settle what it moves.
        pull.onPostScroll(Offset.Zero, Offset(0f, 40f), NestedScrollSource.SideEffect)
        drawer.consume(40f)
        frames.run(60)

        assertEquals(40f, drawer.revealPx, 0.01f)
    }

    @Test
    fun `a finger that comes down during a wheel's wait is not settled from under`() = wheel { pull, frames ->
        pull.notch(-20f)
        frames.run(5)
        // Down, and still within the touch slop: no scroll of its own has reached the pull yet.
        pull.pressed = true

        frames.run(60)

        assertEquals(40f, drawer.revealPx, 0.01f)
    }

    @Test
    fun `a press let go without a drag settles what a wheel left part way`() = wheel { pull, frames ->
        pull.notch(-20f)
        frames.run(3)
        pull.pressed = true
        frames.run(15)
        assertEquals("held past the wait, the drawer stays where the wheel left it", 40f, drawer.revealPx, 0.01f)

        // Let go where it came down: no drag, so no fling follows.
        pull.pressed = false
        frames.run(60)

        assertEquals("past half way, it settles open", 60f, drawer.revealPx, 0.01f)
    }

    @Test
    fun `a drag's release leaves the settle to its fling, which ends the release's wait`() = wheel { pull, frames ->
        pull.pressed = true
        pull.notch(-20f)
        pull.pressed = false
        flingSettlesAtOnce(pull)
        assertEquals("the fling's release settles it open", 60f, drawer.revealPx, 0.01f)

        // The fling's own scroll, not a finger's: nothing but its end may settle what it moves.
        drawer.consume(-30f)
        frames.run(60)

        assertEquals(30f, drawer.revealPx, 0.01f)
    }

    @Test
    fun `a press during a wheel's settle stops it, and settles the drawer once let go`() = wheel { pull, frames ->
        pull.notch(-35f)
        // Past the wait and a few frames into the spring, which is shutting the drawer.
        frames.run(15)
        val midSpring = drawer.revealPx
        assertTrue("the settle is under way at $midSpring", midSpring > 0f && midSpring < 25f)

        pull.pressed = true
        frames.run(60)
        assertEquals("held under the press", midSpring, drawer.revealPx, 0.01f)

        pull.pressed = false
        frames.run(60)
        assertEquals("let go, it settles shut", 0f, drawer.revealPx, 0.01f)
    }

    @Test
    fun `a fling that ends under a new press leaves the settle to that press's release`() = wheel { pull, frames ->
        drawer.consume(-20f)
        pull.pressed = true
        backgroundScope.launch(frames.clock) { pull.onPostFling(Velocity.Zero, Velocity.Zero) }
        frames.run(60)
        assertEquals("held under the press", 40f, drawer.revealPx, 0.01f)

        pull.pressed = false
        frames.run(60)
        assertEquals("let go, it settles open", 60f, drawer.revealPx, 0.01f)
    }
}
