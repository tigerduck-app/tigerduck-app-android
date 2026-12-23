package org.ntust.app.tigerduck.ui.component

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Velocity
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Pulls a [SearchDrawer] open, as iOS pulls its search field down: a drag past the top of the list
 * this is set on opens it, and the list scrolling on shuts it first while [drawerInView]. A finger
 * let go part way, or a fling that ends with it part way, sends it the rest of the way, and a pinned
 * drawer stays ([SearchRevealState.pinned]). A press or a scroll that comes while it is on its way stops it.
 * A scroll with no press behind it and no fling after it, a mouse wheel's, that leaves it part way
 * settles it once scrolling has been quiet for [QUIET_MS]; a finger held still is never fought.
 *
 * It takes only as much of a pull as the drawer has left to open: the rest goes on to whatever
 * pulls around the list, so under a pull to refresh one long pull opens the field and refreshes,
 * as on iOS.
 */
class SearchPull(
    private val reveal: SearchRevealState,
    /** The composition's, whose frame clock times a settle. */
    private val scope: CoroutineScope,
    /** Whether the drawer is on screen: always for one above the list, only near its top for one in it. */
    private val drawerInView: () -> Boolean = { true },
) : NestedScrollConnection {
    /**
     * Whether a finger, a pen or a mouse button is down on the list, as [searchPull] watches it.
     * A press stops a settle still springing, before any drag of its own: the drawer must not shut
     * from under it. The last press let go restarts the quiet wait: one that never dragged sends no
     * fling to settle a drawer left part way, while a drag's fling, which follows its release, ends
     * the wait and settles the drawer itself.
     */
    internal var pressed = false
        set(value) {
            if (field == value) return
            field = value
            if (value) settling?.cancel() else settleWhenQuiet()
        }

    /** The settle running, which the next press or scroll stops: from then on that owns the drawer. */
    private var settling: Job? = null

    /** The wait for scrolling to go quiet before a settle, which each scroll restarts and a fling ends. */
    private var quietSettle: Job? = null

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        val user = source == NestedScrollSource.UserInput
        // Before the drawer moves: a settle still springing would write over the finger's deltas.
        if (user) {
            settling?.cancel()
            quietSettle?.cancel()
        }
        val used = if (available.y < 0f && drawerInView()) reveal.consume(available.y) else 0f
        if (user) settleWhenQuiet()
        return Offset(0f, used)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (available.y <= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
        val used = reveal.consume(available.y)
        settleWhenQuiet()
        return Offset(0f, used)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        quietSettle?.cancel()
        settle()
        return Velocity.Zero
    }

    /**
     * Settles it again once the fling is over: the fling scrolls on after the release settled it,
     * and a list that cannot move hands those deltas to the drawer, which would otherwise be left
     * part way shut, clipping the field.
     */
    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        quietSettle?.cancel()
        settle()
        return Velocity.Zero
    }

    /**
     * Settles the drawer a scroll left part way once scrolling has been quiet for [QUIET_MS], timed
     * on the frame clock: a wheel sends no fling to settle it. Not while a press is down, which
     * owns the drawer and settles it with its fling.
     *
     * Each call ends the wait before it, so there is only ever one: a scroll at the list's top
     * calls this before the list and again after it, which the list could not move. A press that
     * comes down during the wait ends it too, though no scroll of its own has come yet.
     */
    private fun settleWhenQuiet() {
        quietSettle?.cancel()
        if (pressed || searchDrawerSettleTarget(reveal.revealPx, reveal.maxPx, reveal.pinned) == reveal.revealPx) return
        quietSettle = scope.launch {
            val start = withFrameNanos { it }
            while (withFrameNanos { it } - start < QUIET_MS * 1_000_000L) Unit
            settle()
        }
    }

    /**
     * [SearchRevealState.settle] as a job of its own, kept in [settling] for a press or a scroll to
     * stop. Not under a press, which owns the drawer, even one still within its touch slop: its
     * release settles it.
     */
    private suspend fun settle() = coroutineScope {
        if (pressed) return@coroutineScope
        val job = launch { reveal.settle() }
        settling = job
        try {
            job.join()
        } finally {
            // Only if it is still ours: a later settle has taken the slot over.
            if (settling === job) settling = null
        }
    }
}

/** How long scrolling stays quiet before a drawer it left part way settles, as `TigerPullToRefresh` waits for its chrome. */
private const val QUIET_MS = 150L

/**
 * [pull] on this list, with the presses on it watched, so [SearchPull] tells a finger held still
 * from a mouse wheel gone quiet. Watched on the Initial pass, consuming nothing.
 */
fun Modifier.searchPull(pull: SearchPull): Modifier = this
    .pointerInput(pull) {
        try {
            awaitPointerEventScope {
                while (true) pull.pressed = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
            }
        } finally {
            pull.pressed = false
        }
    }
    .nestedScroll(pull)
