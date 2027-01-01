@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * [PullChromeConnection]'s own rules, on the JVM.
 *
 * Nothing in here needs a device: the connection was hoisted out of [TigerPullToRefresh]'s
 * composition precisely so that it could be built from a plain constructor, and [Animatable],
 * [AppBarState] and [SearchRevealState] are all pure Kotlin. The one thing that genuinely needed
 * a `Context` -- the threshold haptic -- is a lambda, so here it is a counter.
 *
 * The scope handed to the connection is the test's own, which runs on a `StandardTestDispatcher`.
 * That is deliberate: `onPreScroll` launches its `snapTo` and then reads `dragY.value` again in
 * the same call, and on a standard dispatcher the launch is queued rather than run eagerly --
 * which is exactly what the Android UI dispatcher does. An unconfined dispatcher would resume the
 * `snapTo` mid-call and quietly measure something the app never does.
 */
class PullChromeConnectionTest {

    private class Rig(
        scope: CoroutineScope,
        val appBar: AppBarState? = null,
        val drawer: SearchRevealState? = null,
        val thresholdPx: Float = 100f,
        val maxPx: Float = 200f,
    ) {
        val dragY = Animatable(0f)
        val fingerDown = mutableStateOf(false)
        val gesture = mutableIntStateOf(0)
        val isUserPulling = mutableStateOf(false)
        val releaseHandledByFling = mutableStateOf(false)
        var refreshing = false
        var refreshCalls = 0
        var hapticCalls = 0
        var stepCalls = 0
        var nowMs = 0L
        val limit = RefreshLimit { nowMs }

        val connection = PullChromeConnection(
            dragY = dragY,
            fingerDown = fingerDown,
            gesture = gesture,
            isUserPulling = isUserPulling,
            releaseHandledByFling = releaseHandledByFling,
            thresholdPx = thresholdPx,
            maxPx = maxPx,
            appBar = appBar,
            searchReveal = drawer,
            scope = scope,
            isRefreshing = { refreshing },
            onRefresh = { refreshCalls++ },
            onThresholdHaptic = { hapticCalls++ },
            onStepHaptic = { stepCalls++ },
            limit = limit,
        )

        /** A finger lifts and comes down again: what the composable's pointer handler reports. */
        fun newTouch() {
            fingerDown.value = false
            gesture.intValue++
            fingerDown.value = true
        }

        fun pull(delta: Float, source: NestedScrollSource = NestedScrollSource.UserInput): Offset =
            connection.onPostScroll(Offset.Zero, Offset(0f, delta), source)

        fun scroll(delta: Float, source: NestedScrollSource = NestedScrollSource.UserInput): Offset =
            connection.onPreScroll(Offset(0f, delta), source)

        /** What the list reports after its own turn: [consumed] it moved, [available] it could not. */
        fun afterList(
            consumed: Float,
            available: Float = 0f,
            source: NestedScrollSource = NestedScrollSource.UserInput,
        ): Offset = connection.onPostScroll(Offset(0f, consumed), Offset(0f, available), source)
    }

    private fun bar(height: Float = 200f) = AppBarState().apply { heightPx = height }

    private fun drawer(maxPx: Float = 56f, open: Float = 0f) =
        SearchRevealState(maxPx).apply { consume(open) }

    // --- the hang fix ------------------------------------------------------------------------

    @Test
    fun `the pull grows only while a finger is actually down`() = runTest {
        // This is the whole of the refresh hang: dragY used to be reset in exactly one place --
        // onPreFling -- so anything that grew it without ending in a fling (a bring-into-view
        // under a focused search field, say) left the content translated down with nothing to
        // bring it back. Requiring a finger closes that class, and this is the only thing that
        // pins the requirement.
        val rig = Rig(this)

        assertEquals(Offset.Zero, rig.pull(50f))
        advanceUntilIdle()
        assertEquals(0f, rig.dragY.value, 0.01f)
        assertFalse(rig.isUserPulling.value)

        rig.fingerDown.value = true
        assertEquals(50f, rig.pull(50f).y, 0.01f)
        advanceUntilIdle()
        assertEquals(50f, rig.dragY.value, 0.01f)
        assertTrue(rig.isUserPulling.value)
    }

    @Test
    fun `a fingerless scroll leaves the whole delta to the list`() = runTest {
        // The return value matters as much as dragY: reporting the delta consumed while refusing
        // to act on it would stall the list instead of the chrome.
        val rig = Rig(this, drawer = drawer())
        assertEquals(Offset.Zero, rig.pull(80f))
        advanceUntilIdle()
        assertEquals(0f, rig.drawer!!.revealPx, 0.01f)
    }

    // --- the source gate ---------------------------------------------------------------------

    @Test
    fun `only a user's own scroll reaches the pull, in either direction`() = runTest {
        val appBar = bar()
        val rig = Rig(this, appBar = appBar)
        rig.fingerDown.value = true

        // Downward, during a fling: nothing arms.
        assertEquals(Offset.Zero, rig.pull(60f, NestedScrollSource.SideEffect))
        advanceUntilIdle()
        assertEquals(0f, rig.dragY.value, 0.01f)

        // Upward, during a fling: the pull is left alone -- but the bar deliberately still
        // follows the list, which is what keeps the header with content that is still travelling.
        rig.dragY.snapTo(80f)
        val used = rig.scroll(-30f, NestedScrollSource.SideEffect)
        rig.afterList(consumed = -30f, source = NestedScrollSource.SideEffect)
        advanceUntilIdle()
        assertEquals(80f, rig.dragY.value, 0.01f)
        assertEquals(0f, used.y, 0.01f)
        assertEquals(-30f, appBar.offsetPx, 0.01f)
    }

    // --- the unwind order --------------------------------------------------------------------

    @Test
    fun `an upward scroll unwinds the pull, then the drawer, then moves the list and bar together`() = runTest {
        // LIFO: the pull is the last thing the finger raised, so it is the first thing given
        // back. Draining the drawer first would make the gesture irreversible -- the field would
        // shut while the content still hung below the bar.
        val appBar = bar()
        val open = drawer(open = 56f)
        val rig = Rig(this, appBar = appBar, drawer = open)
        rig.fingerDown.value = true
        rig.dragY.snapTo(40f)

        val used = rig.scroll(-120f)
        advanceUntilIdle()

        assertEquals(-96f, used.y, 0.01f)
        assertEquals(0f, rig.dragY.value, 0.01f)     // the first 40
        assertEquals(0f, open.revealPx, 0.01f)       // the next 56
        assertEquals(0f, appBar.offsetPx, 0.01f)     // the bar waits for the list

        rig.afterList(consumed = -24f)               // which scrolls the last 24
        assertEquals(-24f, appBar.offsetPx, 0.01f)   // and the bar goes with it
    }

    // --- the bar follows the content, and only the content ---------------------------------

    @Test
    fun `an upward drag on a page that cannot scroll leaves the bar put`() = runTest {
        // An empty page: the finger travels, the list has nothing to move, so neither does the bar.
        val appBar = bar()
        val rig = Rig(this, appBar = appBar)
        rig.fingerDown.value = true

        assertEquals(0f, rig.scroll(-80f).y, 0.01f)
        rig.afterList(consumed = 0f, available = -80f)
        advanceUntilIdle()

        assertEquals(0f, appBar.offsetPx, 0.01f)
    }

    @Test
    fun `at the end of the list the bar stops when the content does`() = runTest {
        // Ten pixels of list left and a fifty pixel drag: the bar goes ten and no further.
        val appBar = bar()
        val rig = Rig(this, appBar = appBar)
        rig.fingerDown.value = true

        rig.scroll(-50f)
        rig.afterList(consumed = -10f, available = -40f)
        rig.scroll(-50f)
        rig.afterList(consumed = 0f, available = -50f)
        advanceUntilIdle()

        assertEquals(-10f, appBar.offsetPx, 0.01f)
    }

    @Test
    fun `a short upward scroll comes out of the pull alone`() = runTest {
        val appBar = bar()
        val open = drawer(open = 56f)
        val rig = Rig(this, appBar = appBar, drawer = open)
        rig.fingerDown.value = true
        rig.dragY.snapTo(40f)

        val used = rig.scroll(-20f)
        advanceUntilIdle()

        assertEquals(-20f, used.y, 0.01f)
        assertEquals(20f, rig.dragY.value, 0.01f)
        assertEquals(56f, open.revealPx, 0.01f)      // untouched
        assertEquals(0f, appBar.offsetPx, 0.01f)     // untouched
    }

    // --- the consumption invariant -----------------------------------------------------------

    @Test
    fun `onPreScroll never reports more than it was offered, whatever the state`() = runTest {
        // The contract the list rests on: what comes back is a share of what was offered, with
        // the same sign, so the caller can report it consumed and every unclaimed pixel still
        // reaches the content. Over-reporting stalls the list; a sign flip scrolls it backwards.
        for (available in listOf(-500f, -120f, -37f, -1f, 0f, 1f, 60f, 500f)) {
            for (drag in listOf(0f, 25f, 140f)) {
                for (open in listOf(0f, 30f, 56f)) {
                    for (finger in listOf(true, false)) {
                        for (source in listOf(NestedScrollSource.UserInput, NestedScrollSource.SideEffect)) {
                            val rig = Rig(this, appBar = bar(), drawer = drawer(open = open))
                            rig.fingerDown.value = finger
                            rig.dragY.snapTo(drag)

                            val used = rig.scroll(available, source)
                            advanceUntilIdle()

                            val where = "available=$available drag=$drag open=$open finger=$finger source=$source"
                            assertEquals(where, 0f, used.x, 0f)
                            assertTrue(where, abs(used.y) <= abs(available) + 0.01f)
                            assertTrue(where, used.y == 0f || (used.y > 0f) == (available > 0f))
                        }
                    }
                }
            }
        }
    }

    // --- the drawer-first split ----------------------------------------------------------------

    @Test
    fun `a first pull only opens the drawer, however far it goes`() = runTest {
        val open = drawer()
        val rig = Rig(this, drawer = open)
        rig.newTouch()

        assertEquals(40f, rig.pull(40f).y, 0.01f)
        advanceUntilIdle()
        assertEquals(40f, open.revealPx, 0.01f)

        // Well past the drawer and past the refresh threshold: all of it swallowed.
        for (i in 1..10) assertEquals(40f, rig.pull(40f).y, 0.01f)
        advanceUntilIdle()
        assertEquals(56f, open.revealPx, 0.01f)
        assertEquals(0f, rig.dragY.value, 0.01f)
        assertFalse(rig.isUserPulling.value)
        assertEquals(0, rig.hapticCalls)
    }

    @Test
    fun `a second pull, with the drawer open, arms the refresh`() = runTest {
        val open = drawer()
        val rig = Rig(this, drawer = open)
        rig.newTouch()
        rig.pull(80f)
        advanceUntilIdle()

        rig.newTouch()
        rig.pull(120f)
        advanceUntilIdle()

        assertEquals(56f, open.revealPx, 0.01f)
        assertTrue(rig.dragY.value > 0f)
        assertTrue(rig.connection.crossedThreshold)
        assertEquals(1, rig.hapticCalls)
    }

    @Test
    fun `a pull that left the drawer part way is still a drawer pull next time`() = runTest {
        // Short of half way the drawer settles shut, so the next pull is for search again.
        val open = drawer(open = 20f)
        val rig = Rig(this, drawer = open)
        rig.newTouch()

        rig.pull(200f)
        advanceUntilIdle()

        assertEquals(0f, rig.dragY.value, 0.01f)
        assertEquals(56f, open.revealPx, 0.01f)
    }

    @Test
    fun `a pinned drawer is already open, so the pull goes to the refresh`() = runTest {
        // A focused field, or one holding a search: the drawer is where it belongs already.
        val open = drawer().apply { pinned = true }
        val rig = Rig(this, drawer = open)
        rig.newTouch()

        rig.pull(60f)
        advanceUntilIdle()

        assertEquals(60f, rig.dragY.value, 0.01f)
    }

    @Test
    fun `the whole downward delta is reported consumed, drawer or no drawer`() = runTest {
        // onPostScroll reports available.y whatever the split was: the list is already at the
        // top, so nothing below has any use for it.
        val rig = Rig(this)
        rig.fingerDown.value = true
        assertEquals(70f, rig.pull(70f).y, 0.01f)
    }

    // --- a refresh ends the retries' waits (#882) -------------------------------------------

    /** Frames every 16 ms of the test's own clock, for the rebound a release animates. */
    private fun TestScope.frames() = object : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            delay(16)
            return onFrame(currentTime * 1_000_000)
        }
    }

    @Test
    fun `a release past the threshold ends every retry still waiting, and refreshes`() = runTest {
        val rig = Rig(this)
        val waited = async { RetryWaits.await(5_000); currentTime }
        runCurrent()

        rig.fingerDown.value = true
        rig.pull(150f)
        runCurrent()
        val release = async(frames()) { rig.connection.onPreFling(Velocity.Zero) }
        runCurrent()

        assertEquals(1, rig.refreshCalls)
        assertEquals("the retry waiting runs at once", 0L, waited.await())
        release.await()
    }

    @Test
    fun `a pull past the threshold while the page refreshes ends the waits and starts nothing more`() = runTest {
        val rig = Rig(this)
        rig.refreshing = true
        val waited = async { RetryWaits.await(5_000); currentTime }
        runCurrent()

        rig.fingerDown.value = true
        rig.pull(150f)
        runCurrent()
        val release = async(frames()) { rig.connection.onPreFling(Velocity.Zero) }
        runCurrent()

        assertEquals(0, rig.refreshCalls)
        assertEquals(0L, waited.await())
        release.await()
    }

    @Test
    fun `a release short of the threshold leaves the retries waiting`() = runTest {
        val rig = Rig(this)
        val waited = async { RetryWaits.await(5_000); currentTime }
        runCurrent()

        rig.fingerDown.value = true
        rig.pull(50f)
        runCurrent()
        val release = async(frames()) { rig.connection.onPreFling(Velocity.Zero) }
        runCurrent()

        assertEquals(0, rig.refreshCalls)
        assertEquals(5_000L, waited.await())
        release.await()
    }

    // --- the steps of a pull -------------------------------------------------------------------

    @Test
    fun `a pull is felt along its way, and again once it went back and on`() = runTest {
        val rig = Rig(this)
        rig.newTouch()
        // Half way to the threshold, a hundredth at a time.
        repeat(50) {
            rig.pull(rig.thresholdPx / 100)
            advanceUntilIdle()
        }
        assertEquals(PULL_STEPS / 2, rig.stepCalls)
        assertEquals(0, rig.hapticCalls)

        rig.scroll(-rig.thresholdPx / 10)
        advanceUntilIdle()
        assertEquals(PULL_STEPS / 2, rig.stepCalls)
        rig.pull(rig.thresholdPx / 50)
        advanceUntilIdle()
        assertEquals(PULL_STEPS / 2 + 1, rig.stepCalls)
    }

    @Test
    fun `a pull that only trembles on a step is felt once`() {
        assertEquals(10, pullStep(after = 9, progress = 0.2001f))
        assertEquals(10, pullStep(after = 10, progress = 0.1999f))
        assertEquals(9, pullStep(after = 10, progress = 0.185f))
        assertEquals(PULL_STEPS, pullStep(after = 0, progress = 1.4f))
    }

    // --- the threshold haptic ------------------------------------------------------------------

    @Test
    fun `crossing the threshold buzzes once, and can be re-armed by letting it back up`() = runTest {
        val rig = Rig(this)
        rig.fingerDown.value = true

        rig.pull(120f)
        advanceUntilIdle()
        assertTrue(rig.connection.crossedThreshold)
        assertEquals(1, rig.hapticCalls)

        rig.pull(10f)
        advanceUntilIdle()
        assertEquals(1, rig.hapticCalls)

        rig.scroll(-rig.dragY.value)
        advanceUntilIdle()
        assertFalse(rig.connection.crossedThreshold)
        assertEquals(0f, rig.dragY.value, 0.01f)

        rig.pull(120f)
        advanceUntilIdle()
        assertEquals(2, rig.hapticCalls)
    }

    /** A pull past the threshold, let go. */
    private fun TestScope.pullAndRelease(rig: Rig) {
        rig.newTouch()
        rig.pull(150f)
        runCurrent()
        val release = async(frames()) { rig.connection.onPreFling(Velocity.Zero) }
        advanceUntilIdle()
        assertTrue(release.isCompleted)
    }

    /** #1050: the sixth refresh within 30 seconds is refused as it is pulled, once, and starts nothing. */
    @Test
    fun `a pull one too many starts nothing, until the first is thirty seconds old`() = runTest {
        val rig = Rig(this)
        repeat(5) { pullAndRelease(rig) }
        assertEquals(5 to 5, rig.refreshCalls to rig.hapticCalls)

        rig.nowMs = 29_999
        pullAndRelease(rig)
        assertEquals("no refresh, nor the usual tick", 5 to 5, rig.refreshCalls to rig.hapticCalls)
        assertEquals(1, rig.limit.refusals.value)

        rig.nowMs = 30_000
        pullAndRelease(rig)
        assertEquals(6, rig.refreshCalls)
    }

    @Test
    fun `a pull refused is not felt as it goes back and on`() = runTest {
        val rig = Rig(this)
        repeat(5) { pullAndRelease(rig) }
        rig.newTouch()
        while (rig.dragY.value < rig.thresholdPx) {
            rig.pull(rig.thresholdPx / 10)
            advanceUntilIdle()
        }
        assertEquals(1, rig.limit.refusals.value)
        val felt = rig.stepCalls

        rig.scroll(-rig.thresholdPx / 2)
        advanceUntilIdle()
        rig.pull(rig.thresholdPx / 4)
        advanceUntilIdle()
        assertEquals(felt, rig.stepCalls)
    }

    @Test
    fun `pulls while the page refreshes do not count`() = runTest {
        val rig = Rig(this)
        rig.refreshing = true
        repeat(8) { pullAndRelease(rig) }
        rig.refreshing = false
        pullAndRelease(rig)
        assertEquals(1, rig.refreshCalls)
        assertEquals(0, rig.limit.refusals.value)
    }
}
