// What a drag on Home's edit page is: the section or shortcut card itself, held and moved freely with
// the finger, over a page that scrolls while the finger is near its top or bottom. A drag the system
// cancels puts it back. As iOS's ReorderDrag (tigerduck-app#1363).

package org.ntust.app.tigerduck.ui.screen.home

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

/** What a gesture does to the item it holds. [start] gets where the finger is in the root. */
internal class DragCalls(val start: (Offset) -> Unit, val move: (Offset) -> Unit, val end: () -> Unit, val cancel: () -> Unit)

/**
 * Drags the item [key] through [calls]: at once, or, [afterHold], once the finger has held still, so
 * that a swipe starting here scrolls the page.
 */
@Composable
internal fun Modifier.movedByDrag(key: Any, calls: DragCalls, afterHold: Boolean): Modifier {
    // The gesture is not restarted by the moves it makes, and the calls it began with hold the order from before.
    val latest by rememberUpdatedState(calls)
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return onGloballyPositioned { place[0] = it }.pointerInput(key, afterHold) {
        val start = { at: Offset -> latest.start(place[0]?.takeIf { it.isAttached }?.localToRoot(at) ?: at) }
        val end = { latest.end() }
        val cancel = { latest.cancel() }
        val move = { change: PointerInputChange, by: Offset ->
            change.consume()
            latest.move(by)
        }
        if (afterHold) detectDragGesturesAfterLongPress(start, end, cancel, move) else detectDragGestures(start, end, cancel, move)
    }
}

/**
 * Keeps the section this is in composed while [isDragging]: a move or a scroll can put its place off
 * the screen while the drag still draws it under the finger, and the list would drop it, and the drag with it.
 */
@Composable
internal fun PinnedWhile(isDragging: Boolean) {
    val pinnable = LocalPinnableContainer.current
    DisposableEffect(isDragging, pinnable) {
        val pinned = if (isDragging) pinnable?.pin() else null
        onDispose { pinned?.release() }
    }
}

/**
 * Scrolls [list] while the finger holding an item is within [zone] of its top or bottom, faster the
 * nearer it is, up to [perSecond]. Not before the finger has gone [toward] that edge, so an item
 * picked up there stays. All in px, in the root's coordinates.
 */
@Stable
internal class EdgeScroll(
    private val list: LazyListState,
    private val zone: Float,
    private val perSecond: Float,
    private val toward: Float,
) {
    var page = Rect.Zero
    private var finger by mutableStateOf<Float?>(null)
    private var highest = 0f
    private var lowest = 0f
    private var onScrolled: (Offset) -> Unit = {}

    /** [onScrolled] gets how far the page went under the finger, for the held item to go as far. */
    fun start(at: Offset, onScrolled: (Offset) -> Unit) {
        this.onScrolled = onScrolled
        highest = at.y
        lowest = at.y
        finger = at.y
    }

    fun move(by: Offset) {
        val at = (finger ?: return) + by.y
        highest = minOf(highest, at)
        lowest = maxOf(lowest, at)
        finger = at
    }

    fun stop() {
        finger = null
    }

    /** -1 to 1, up to down; 0 to stay. */
    private fun speed(): Float {
        val at = finger ?: return 0f
        val intoBottom = at - (page.bottom - zone)
        val intoTop = page.top + zone - at
        return when {
            intoBottom > 0 && at - highest > toward && list.canScrollForward -> (intoBottom / zone).coerceAtMost(1f)
            intoTop > 0 && lowest - at > toward && list.canScrollBackward -> -(intoTop / zone).coerceAtMost(1f)
            else -> 0f
        }
    }

    @Composable
    fun Scrolls() {
        LaunchedEffect(this) {
            // No frame is asked for while there is nothing to scroll.
            snapshotFlow { speed() != 0f }.collectLatest { scrolls ->
                if (!scrolls) return@collectLatest
                var last = withFrameNanos { it }
                while (true) {
                    val now = withFrameNanos { it }
                    val scrolled = list.dispatchRawDelta(speed() * perSecond * (now - last) / 1e9f)
                    last = now
                    if (scrolled != 0f) onScrolled(Offset(0f, scrolled))
                }
            }
        }
    }
}

@Composable
internal fun rememberEdgeScroll(list: LazyListState): EdgeScroll {
    val density = LocalDensity.current
    return remember(list, density) {
        with(density) { EdgeScroll(list, zone = 56.dp.toPx(), perSecond = 700.dp.toPx(), toward = 8.dp.toPx()) }
    }
}

/**
 * The section being dragged. [move] puts one in another's place, as soon as the held one is over half
 * of the step to it; [order] is the sections' order as shown, which follows a move a little later.
 */
@Stable
internal class SectionDrag(
    private val edges: EdgeScroll,
    private val gap: Float,
    private val order: () -> List<String>,
    private val move: (fromId: String, toId: String) -> Unit,
    private val haptic: () -> Unit,
) {
    var id by mutableStateOf<String?>(null)
        private set

    /** How far the held section is from its place in the order. */
    var offset by mutableStateOf(Offset.Zero)
        private set

    /** Each section's height, by its id. Not its position, which a move under way changes. */
    val heights = mutableMapOf<String, Float>()

    /** Where the held section was when it was lifted. */
    private var startedAt = 0

    fun calls(section: String) = DragCalls(
        start = { at ->
            id = section
            offset = Offset.Zero
            startedAt = order().indexOf(section)
            edges.start(at, ::shift)
            haptic()
        },
        move = { by ->
            edges.move(by)
            shift(by)
        },
        end = ::letGo,
        cancel = {
            val held = id
            val before = order().getOrNull(startedAt)
            if (held != null && before != null && before != held) move(held, before)
            letGo()
        },
    )

    fun letGo() {
        id = null
        offset = Offset.Zero
        edges.stop()
    }

    private fun shift(by: Offset) {
        val held = id ?: return
        offset += by
        val shown = order()
        val from = shown.indexOf(held)
        if (from < 0) return
        val way = if (offset.y > 0) 1 else -1
        val next = shown.getOrNull(from + way) ?: return
        // The neighbor's height and the gap after it. The same step both ways, or a move would land
        // past the point that moves it back.
        val step = (heights[next] ?: return) + gap
        if (abs(offset.y) <= step / 2f) return
        move(held, next)
        // Its place is that much further along, so it stays under the finger.
        offset -= Offset(0f, way * step)
        haptic()
    }
}
