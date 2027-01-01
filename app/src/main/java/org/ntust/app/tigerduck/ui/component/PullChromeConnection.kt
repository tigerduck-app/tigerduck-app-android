package org.ntust.app.tigerduck.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.runtime.IntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * The nested-scroll connection behind [TigerPullToRefresh]: the refresh pull, the hiding app bar
 * and the search drawer, sharing one gesture between them.
 *
 * A named class rather than an anonymous object inside the composable, so that every rule in here
 * -- the finger-down gate that is the whole of the refresh-hang fix, the source gate, and the
 * order the three consumers unwind in -- can be exercised from a plain JVM unit test. None of it
 * needs a Context, a frame clock or a composition: [Animatable] is pure Kotlin, and the one thing
 * that did need a Context (the threshold haptic) arrives as [onThresholdHaptic].
 *
 * Everything the composable used to capture is passed in instead, and [TigerPullToRefresh] still
 * builds exactly one of these per (appBar, searchReveal) pair, in the same `remember`.
 *
 * @param isRefreshing read on every call rather than captured once: the caller's own
 *   `isRefreshing` changes while a pull is still in flight.
 * @param onThresholdHaptic fired once each time a pull crosses [thresholdPx] on the way up.
 */
internal class PullChromeConnection(
    private val dragY: Animatable<Float, AnimationVector1D>,
    private val fingerDown: MutableState<Boolean>,
    /** Bumped on every touch-down; see [pullOpensDrawerOnly]. */
    private val gesture: IntState,
    private val isUserPulling: MutableState<Boolean>,
    private val releaseHandledByFling: MutableState<Boolean>,
    private val thresholdPx: Float,
    private val maxPx: Float,
    private val appBar: AppBarState?,
    private val searchReveal: SearchRevealState?,
    private val scope: CoroutineScope,
    private val isRefreshing: () -> Boolean,
    private val onRefresh: () -> Unit,
    private val onThresholdHaptic: () -> Unit,
    /** Felt at each step of a pull on its way to the threshold, where [onThresholdHaptic] takes over. */
    private val onStepHaptic: () -> Unit = {},
    private val limit: RefreshLimit?,
) : NestedScrollConnection {
    var crossedThreshold = false

    /** The gesture whose pull was told it is one refresh too many: it starts none, and is told once. */
    private var refusedGesture = -1

    private var decidedGesture = -1
    private var decidedDrawerOnly = false

    /**
     * Whether this gesture's pull at the top is for the search drawer rather than the refresh:
     * decided at its first overscroll, from whether the drawer was shut then, and held for the
     * rest of the gesture. Holding it is the point -- a pull that has just filled the drawer would
     * otherwise find it open and go straight on to a refresh nobody asked for.
     */
    private fun pullOpensDrawerOnly(): Boolean {
        val current = gesture.intValue
        if (current != decidedGesture) {
            decidedGesture = current
            decidedDrawerOnly = searchReveal != null && searchReveal.revealPx < searchReveal.maxPx
        }
        return decidedDrawerOnly
    }

    /** The settle currently running, for the next scroll to take the chrome back from. */
    var settleJob: Job? = null

    override fun onPreScroll(
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        // The first delta of a real gesture takes the chrome off whatever spring was
        // settling it. Here rather than on the touch that began the gesture, because this
        // is the moment something else is about to write the same value — and because a
        // tap, a long press or a horizontal swipe on a row produces no delta, no fling
        // and so no second settle, and cancelling on those would leave the chrome frozen
        // part way with nothing coming to finish it. The spring runs on through the
        // touch-slop interval, which is right: that is not yet a scroll.
        if (source == NestedScrollSource.UserInput) settleJob?.cancel()
        var used = 0f
        // The refresh pull unwinds first: it is the last thing the finger raised, so it
        // is the first thing an upward move takes back. Draining the drawer ahead of it
        // would make the gesture irreversible — the drawer would shut while the content
        // still hung below the bar.
        //
        // Only ever under a real finger. The two guards are the hang fix and they stay
        // exactly as strict as they were: a programmatic bring-into-view, a wheel, an
        // accessibility scroll or a fling must never grow dragY, because none of them is
        // followed by a release that would bring it back down.
        if (source == NestedScrollSource.UserInput && fingerDown.value &&
            available.y < 0f && dragY.value > 0f
        ) {
            val consumed = maxOf(available.y, -dragY.value)
            scope.launch { dragY.snapTo(dragY.value + consumed) }
            if (crossedThreshold && dragY.value + consumed < thresholdPx) {
                crossedThreshold = false
            }
            step = pullStep(after = step, progress = (dragY.value + consumed) / thresholdPx)
            used += consumed
        }
        // Then the optional chrome takes its share of whatever is left over: an open
        // drawer shuts on the way up, and the bar comes back on the way down, both before
        // the list moves. Hiding the bar is not in here -- it waits for onPostScroll, to
        // move only as far as the list actually did.
        //
        // With both null this returns 0 and `used` is exactly what the block above
        // produced, which is exactly what this returned before any of it existed.
        used += chromeConsumption(available.y, used, appBar, searchReveal)
        return Offset(0f, used)
    }

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        // The bar hides by what the list scrolled and not a pixel more, so a list at its
        // end, or an empty page with nothing to scroll, leaves it where it is. From a fling
        // too, deliberately, where the pull below does not: the bar has to keep tracking
        // content that is still moving, or a flick that had hidden it a third of the way
        // would spring the header back down over a list still travelling hundreds of
        // pixels. It comes to rest in onPostFling, once the scrolling has actually stopped.
        chromeFollow(consumed.y, appBar)
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        if (!fingerDown.value) return Offset.Zero
        if (available.y > 0f) {
            // The list is at the top and still being pulled. A pull that began with the
            // drawer shut is for the drawer alone: it opens, and the rest of the pull goes
            // nowhere, however long it runs. Only a new pull, with the drawer already open,
            // arms a refresh.
            var used = 0f
            val drawerOnly = pullOpensDrawerOnly()
            searchReveal?.let { used += it.consume(available.y) }
            if (drawerOnly) return Offset(0f, available.y)
            val remaining = available.y - used
            val delta = dampDelta(remaining, dragY.value, thresholdPx)
            val newY = (dragY.value + delta).coerceIn(0f, maxPx)
            scope.launch { dragY.snapTo(newY) }
            if (newY > 0f) isUserPulling.value = true
            if (!isRefreshing()) {
                feelStep(newY)
                if (!crossedThreshold && newY >= thresholdPx) {
                    crossedThreshold = true
                    if (refusedGesture != gesture.intValue) {
                        if (limit?.refuses() == true) refusedGesture = gesture.intValue else onThresholdHaptic()
                    }
                } else if (crossedThreshold && newY < thresholdPx) {
                    crossedThreshold = false
                }
            }
            return Offset(0f, available.y)
        }
        return Offset.Zero
    }

    /** How many of a pull's [PULL_STEPS] it has passed. */
    private var step = 0

    private fun feelStep(pulled: Float) {
        // A pull that starts anew, also after one that no fling ended.
        val before = if (dragY.value == 0f) 0 else step
        step = pullStep(after = before, progress = pulled / thresholdPx)
        if (step in (before + 1) until PULL_STEPS && refusedGesture != gesture.intValue) onStepHaptic()
    }

    /** A pull let go past the threshold. */
    private fun release() {
        val refreshing = isRefreshing()
        // A retry it would hurry is a request too, so none once the refreshes are used up.
        if (if (refreshing) limit?.isSpent == true else limit?.start() == false) return
        RetryWaits.hurry() // Refreshing or not, a retry waiting runs now (#882).
        if (!refreshing) onRefresh()
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        releaseHandledByFling.value = true
        if (dragY.value > 0f) {
            if (dragY.value >= thresholdPx && refusedGesture != gesture.intValue) release()
            isUserPulling.value = false
            dragY.animateTo(
                targetValue = 0f,
                animationSpec = spring(stiffness = 400f, dampingRatio = 0.9f),
            )
            crossedThreshold = false
            return available
        }
        isUserPulling.value = false
        return Velocity.Zero
    }

    /**
     * Where the chrome comes to rest. This is the one hook that means "the scrolling has
     * actually stopped": it arrives after the fling has decayed, and after a drag that
     * ended with no fling at all, because a release with no velocity still runs a fling of
     * zero length and still reports here.
     *
     * The next gesture has to be able to take the chrome back, and nothing does that for
     * us. Only `doFlingAnimation` runs inside `scroll(MutatePriority.Default)`; the
     * post-fling dispatch is launched beside it, on the dispatcher's own scope. So this
     * settle holds no mutex — it blocks nothing — and no mutex cancels it either. Left at
     * that, a spring and a finger would write `offsetPx` on alternate frames for a third
     * of a second while `onScroll` reported those pixels consumed and the list stood
     * still; flick, flick, flick is all it takes to see that.
     *
     * So the job is published here for `onPreScroll` to cancel on the next gesture's
     * first delta. `onPostScroll`'s drawer is covered by the same cancel, pre-scroll
     * running first in the same dispatch.
     *
     * A mouse wheel never arrives here at all: for wheel input `onScrollStopped` returns
     * before any fling is dispatched, so a wheel scroll moves the chrome and nothing
     * settles it. On a tablet, ChromeOS or DeX the bar can strand part way — one notch
     * moves it far less than its own height, and no touch gesture takes that path, so it
     * is left as it is.
     *
     * With no chrome it returns on the first line, leaving the four screens that pass
     * none with exactly the default implementation's behaviour.
     */
    /**
     * Settles the chrome from somewhere that is not a fling, publishing the job in the same slot
     * [onPreScroll] cancels so the next gesture still takes it back.
     *
     * This exists for the mouse wheel, which moves the chrome and then reports nothing: for wheel
     * input `onScrollStopped` returns before any fling is dispatched, so [onPostFling] never runs
     * and a notch -- far less than the bar's own height -- used to leave it clipped until some
     * touch gesture happened along. The source cannot be told apart here (in this version
     * `NestedScrollSource.Wheel` *is* `UserInput`), so the caller instead waits for the chrome to
     * stop moving with no finger down, which is true of a wheel and of nothing a finger does.
     */
    fun settleFromIdle() {
        if (appBar == null && searchReveal == null) return
        if (!chromeNeedsSettling(appBar, searchReveal)) return
        settleJob?.cancel()
        val settles = scope.launch {
            searchReveal?.let { launch { it.settle() } }
            appBar?.let { launch { it.settle() } }
        }
        settleJob = settles
        scope.launch {
            settles.join()
            if (settleJob === settles) settleJob = null
        }
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (appBar == null && searchReveal == null) return Velocity.Zero
        coroutineScope {
            val settles = launch {
                searchReveal?.let { launch { it.settle() } }
                appBar?.let { launch { it.settle() } }
            }
            settleJob = settles
            try {
                settles.join()
            } finally {
                // Only if it is still ours: a settle already replaced by a later one has
                // handed the field over, and clearing it then would hide that one from
                // the scroll that needs to cancel it.
                if (settleJob === settles) settleJob = null
            }
        }
        return Velocity.Zero
    }
}

/** The steps a pull is felt in, as on iOS (tigerduck-app#1376). */
internal const val PULL_STEPS = 50

/**
 * The step a pull is at, which was at step [after] before. It falls back only once the pull is half a
 * step below, so a finger trembling on one is not felt over and over.
 */
internal fun pullStep(after: Int, progress: Float): Int {
    val exact = progress.coerceIn(0f, 1f) * PULL_STEPS
    return maxOf(exact.toInt(), minOf(after, (exact + 0.5f).toInt()))
}
