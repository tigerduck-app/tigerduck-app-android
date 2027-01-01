// A single row the user reorders by holding one of its items and dragging it: the item itself moves,
// sideways under the finger and a little up or down with it. Only how far along the row it is sets its
// place, so a finger above or below the row goes on dragging it. The row scrolls while the item is held
// past its edge, and a drag the system cancels puts the item back. As iOS's ReorderDrag(.row)
// (tigerduck-app#1363).

package org.ntust.app.tigerduck.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.haptics.HapticScenario
import org.ntust.app.tigerduck.ui.haptics.Haptics
import kotlin.math.abs

/**
 * [item]s of [ids], which a hold and drag reorders; [onReorder] gets the whole new order as the item
 * is let go. Each item is given the moves TalkBack offers for it, to put among its own semantics.
 */
@Composable
internal fun ReorderableRow(
    ids: List<String>,
    onReorder: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
    scroll: ScrollState = rememberScrollState(),
    padding: Dp = 16.dp,
    gap: Dp = 8.dp,
    haptic: () -> Unit = reorderHaptic(),
    item: @Composable (id: String, isLifted: Boolean, moves: List<CustomAccessibilityAction>) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val tick by rememberUpdatedState(haptic)
    val drag = remember(scroll, density) { RowDrag(scroll, scope, with(density) { padding.toPx() }, with(density) { gap.toPx() }) }
    // Items that came or went under a drag end it: what it would leave is no order of these.
    LaunchedEffect(ids.toSet()) { val _ = drag.letGo() }
    val order = drag.order?.takeIf { it.size == ids.size && it.containsAll(ids) } ?: ids
    val shown by rememberUpdatedState(order)
    val reorder by rememberUpdatedState(onReorder)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    drag.ScrollsAtEdges { shown }
    Row(
        modifier = modifier
            .horizontalScroll(scroll)
            .pointerInput(drag) {
                // Ends the drag before the item under the finger hears of it, so letting a held one go presses nothing.
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (drag.id == null || event.changes.any { !it.changedToUp() }) continue
                        event.changes.forEach { it.consume() }
                        drag.letGo()?.takeIf { it.toSet() == shown.toSet() }?.let(reorder)
                    }
                }
            }
            .pointerInput(drag, isRtl) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { at -> if (drag.lift(if (isRtl) size.width - at.x else at.x, shown)) tick() },
                    onDrag = { change, by ->
                        change.consume()
                        if (drag.move(if (isRtl) -by.x else by.x, by.y, shown)) tick()
                    },
                    onDragCancel = { val _ = drag.letGo() },
                )
            }
            .padding(horizontal = padding),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (id in order) {
            key(id) {
                val isLifted = drag.id == id
                Box(
                    Modifier
                        .zIndex(if (isLifted) 1f else 0f)
                        .graphicsLayer {
                            val along = drag.shift(id)
                            translationX = if (isRtl) -along else along
                            translationY = if (isLifted) drag.rise else 0f
                            val scale = if (isLifted) LIFTED_SCALE else 1f
                            scaleX = scale
                            scaleY = scale
                        }
                        .onSizeChanged { drag.widths[id] = it.width.toFloat() },
                ) {
                    item(id, isLifted, rowMoves(order, id, onReorder))
                }
            }
        }
    }
}

/** What a lifted item, and each one it passes, is felt as. */
@Composable
internal fun reorderHaptic(): () -> Unit {
    val context = LocalContext.current
    return { Haptics.perform(context, HapticScenario.TabReorder) }
}

private const val LIFTED_SCALE = 1.06f

@Composable
private fun rowMoves(order: List<String>, id: String, onReorder: (List<String>) -> Unit): List<CustomAccessibilityAction> =
    listOfNotNull(
        rowMove(stringResource(R.string.desktop_settings_sidebar_move_up), order, id, -1, onReorder),
        rowMove(stringResource(R.string.desktop_settings_sidebar_move_down), order, id, 1, onReorder),
    )

private fun rowMove(label: String, order: List<String>, id: String, step: Int, onReorder: (List<String>) -> Unit): CustomAccessibilityAction? {
    val after = movedInRow(order, id, step)
    return if (after == order) null else CustomAccessibilityAction(label) { onReorder(after); true }
}

/** [ids] with [id] moved by [step], one place along or back; unchanged at either end. */
internal fun movedInRow(ids: List<String>, id: String, step: Int): List<String> {
    val at = ids.indexOf(id)
    val to = at + step
    if (at < 0 || to !in ids.indices) return ids
    return ids.toMutableList().apply { add(to, removeAt(at)) }
}

/** The drag itself. Every distance is in px along the row from its start, whichever side that is on. */
@Stable
internal class RowDrag(
    private val scroll: ScrollState,
    private val scope: CoroutineScope,
    private val padding: Float,
    private val gap: Float,
) {
    /** The order while a drag is under way, null until it moves an item. */
    var order by mutableStateOf<List<String>?>(null)
        private set

    /** The item that is held. */
    var id by mutableStateOf<String?>(null)
        private set

    /** How far above or below the row the held item is. */
    var rise by mutableFloatStateOf(0f)
        private set

    /** How far along the row the held item is from its place in the order. */
    private var offset by mutableFloatStateOf(0f)
    private var hasMoved by mutableStateOf(false)
    private var fingerRise = 0f

    /** Each item's width, by its id. */
    val widths = mutableMapOf<String, Float>()

    /** What is left of the way of an item gliding to its place: one the held item passed, or that one once let go. */
    private val glides = mutableMapOf<String, Animatable<Float, *>>()

    fun shift(item: String): Float = if (item == id) offset else glides[item]?.value ?: 0f

    /** Lifts the item of [shown] at [at], if there is one. */
    fun lift(at: Float, shown: List<String>): Boolean {
        val under = shown.firstOrNull { item -> start(item, shown).let { at >= it && at <= it + width(item) } } ?: return false
        id = under
        offset = 0f
        rise = 0f
        fingerRise = 0f
        hasMoved = false
        return true
    }

    /** Moves the held item, past each neighbor in [shown] it is over half of. True when it passed one. */
    fun move(along: Float, across: Float, shown: List<String>): Boolean {
        val held = id ?: return false
        hasMoved = true
        offset += along
        fingerRise += across
        rise = (fingerRise * RISE).coerceIn(-MOST_RISE * gap, MOST_RISE * gap)
        val before = order ?: shown
        var now = before
        while (true) {
            val step = if (offset > 0) 1 else -1
            val passed = now.getOrNull(now.indexOf(held) + step) ?: break
            val way = width(passed) + gap
            if (abs(offset) <= way / 2) break
            now = movedInRow(now, held, step)
            offset -= step * way
            glide(passed, from = step * (width(held) + gap))
        }
        if (now == before) return false
        order = now
        return true
    }

    /** Ends the drag, and answers the order it left, null when it moved no item past another. */
    fun letGo(): List<String>? {
        id?.let { glide(it, from = offset) }
        id = null
        return order.also { order = null }
    }

    private fun glide(item: String, from: Float) {
        val way = Animatable(from)
        glides[item] = way
        scope.launch { way.animateTo(0f) }
    }

    private fun width(item: String): Float = widths[item] ?: 0f

    private fun start(item: String, shown: List<String>): Float =
        shown.takeWhile { it != item }.fold(padding) { sum, before -> sum + width(before) + gap }

    /** While the held item is past an edge of the row, scrolls it, the item staying under the finger. */
    @Composable
    fun ScrollsAtEdges(shown: () -> List<String>) {
        LaunchedEffect(id) {
            val held = id ?: return@LaunchedEffect
            // No frame is asked for while the item is within the row, or the row is at its end.
            snapshotFlow { toScroll(held, shown()) != 0f }.collectLatest { scrolls ->
                if (!scrolls) return@collectLatest
                var last = withFrameNanos { it }
                while (true) {
                    val now = withFrameNanos { it }
                    val scrolled = scroll.dispatchRawDelta(toScroll(held, shown()) * SCROLL_PER_SECOND * (now - last) / 1e9f)
                    last = now
                    if (scrolled != 0f) move(scrolled, 0f, shown())
                }
            }
        }
    }

    private fun toScroll(held: String, shown: List<String>): Float {
        if (!hasMoved) return 0f
        val start = start(held, shown) + offset - scroll.value
        val past = when {
            start < 0f -> start
            start + width(held) > scroll.viewportSize -> start + width(held) - scroll.viewportSize
            else -> 0f
        }
        return if (if (past > 0) scroll.canScrollForward else scroll.canScrollBackward) past else 0f
    }

    private companion object {
        /** How much of the finger's way up or down the item goes, and the most it goes, in gaps of the row. */
        const val RISE = 0.25f
        const val MOST_RISE = 1f

        /** How many times as far as the item is past the edge the row scrolls in a second. */
        const val SCROLL_PER_SECOND = 10f
    }
}
