// A pen pal's card on its way to another place among them.

package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

internal class PenPalCardDrag {
    /** The order while a drag is under way, null until it moves a card; the page's own again once it ends. */
    var order by mutableStateOf<List<String>?>(null)
        private set

    /** The card that is held. */
    var id by mutableStateOf<String?>(null)
        private set

    /** How far the held card is from its place in the order. */
    var offset by mutableFloatStateOf(0f)
        private set

    /** Each card's height, by its pen pal's id. */
    val heights = mutableMapOf<String, Float>()

    /** Whether the finger moved since it lifted the card, which may have lain past the edge already. */
    private var hasMoved by mutableStateOf(false)

    fun lift(card: String) {
        id = card
        offset = 0f
        hasMoved = false
    }

    /** Moves the held card by [delta], past its neighbor in [shown] once over half of it. */
    fun move(delta: Float, shown: List<String>) {
        val card = id ?: return
        hasMoved = true
        offset += delta
        val step = if (offset > 0) 1 else -1
        val past = shown.getOrNull(shown.indexOf(card) + step)?.let { heights[it] } ?: return
        if (abs(offset) > past / 2) {
            order = moved(shown, card, step)
            offset -= step * past
        }
    }

    /** Ends the drag, and answers the order it left, null when it moved no card past another. */
    fun letGo(): List<String>? = order.also {
        order = null
        id = null
    }

    /** While a card is held past an edge of [list], scrolls it, the card staying under the finger. */
    @Composable
    fun ScrollsAtEdges(list: LazyListState, itemKey: Any, shown: List<String>) {
        val current by rememberUpdatedState(shown)
        LaunchedEffect(id) {
            val card = id ?: return@LaunchedEffect
            // No frame is asked for while the card is within the list, or the list is at its end.
            snapshotFlow { toScroll(card, list, itemKey, current) != 0f }.collectLatest { scrolls ->
                var last = if (scrolls) withFrameNanos { it } else return@collectLatest
                while (true) {
                    val now = withFrameNanos { it }
                    val by = toScroll(card, list, itemKey, current) * SCROLL_PER_SECOND * (now - last) / 1e9f
                    last = now
                    val scrolled = list.dispatchRawDelta(by)
                    if (scrolled != 0f) move(scrolled, current)
                }
            }
        }
    }

    /** How far [card] is held past an edge of [list] that it can scroll to, zero when it is not. */
    private fun toScroll(card: String, list: LazyListState, itemKey: Any, shown: List<String>): Float {
        val layout = list.layoutInfo
        val cards = layout.visibleItemsInfo.firstOrNull { it.key == itemKey }
        if (!hasMoved || cards == null) return 0f
        val top = cards.offset + offset + shown.takeWhile { it != card }.fold(0f) { sum, before -> sum + (heights[before] ?: 0f) }
        val past = pastEdge(top, top + (heights[card] ?: 0f), layout.viewportStartOffset.toFloat(), layout.viewportEndOffset.toFloat())
        return if (if (past > 0) list.canScrollForward else list.canScrollBackward) past else 0f
    }

    private companion object {
        /** How many times as far as the card is past the edge the list scrolls in a second. */
        const val SCROLL_PER_SECOND = 10f
    }
}

/** How far what spans [top] to [bottom] is past the edges [start] and [end]: below zero past the start, zero within both. */
internal fun pastEdge(top: Float, bottom: Float, start: Float, end: Float): Float = when {
    top < start && bottom > end -> 0f
    top < start -> top - start
    bottom > end -> bottom - end
    else -> 0f
}

/** [ids] with [id] moved by [step], one place up or down; unchanged at either end. */
internal fun moved(ids: List<String>, id: String, step: Int): List<String> {
    val at = ids.indexOf(id)
    val to = at + step
    if (at < 0 || to !in ids.indices) return ids
    return ids.toMutableList().apply { add(to, removeAt(at)) }
}
