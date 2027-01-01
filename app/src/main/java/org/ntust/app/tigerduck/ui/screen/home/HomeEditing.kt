// Whether Home is being arranged, and what leaving it in the middle does.

package org.ntust.app.tigerduck.ui.screen.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.ntust.app.tigerduck.ui.component.PageLeftEffect

/**
 * Whether Home is being arranged. HomeViewModel holds it rather than the page, because leaving
 * Home in the middle has to end editing and also reach the page the next time it shows: the
 * page's own saved state is written before it hears that it left. A rotation keeps editing on.
 */
@Stable
class HomeEditing {
    var isEditing by mutableStateOf(false)
        private set

    private var placeForgotten = false

    fun start() {
        isEditing = true
    }

    /** Done, or the system back: editing ends and the page stays where it was scrolled to. */
    fun finish() {
        isEditing = false
    }

    /**
     * Home left for another page while being arranged ends editing as Done does, and forgets the
     * place it was scrolled to, so Home comes back at its top, as iOS's does
     * (tigerduck-app/tigerduck-app#852). Leaving it while browsing keeps the place.
     */
    fun onPageLeft() {
        if (!isEditing) return
        isEditing = false
        placeForgotten = true
    }

    /** Whether the page should open at its top; true once after [onPageLeft] ended editing. */
    fun takeForgottenPlace(): Boolean = placeForgotten.also { placeForgotten = false }
}

/**
 * Hands Home's leaving to [editing], and opens [listState] at its top when editing ended that way.
 * The request is made when the page is first applied, before its first layout, so the place its
 * saved state brought back never draws.
 */
@Composable
internal fun HomeEditingLeaveEffect(editing: HomeEditing, listState: LazyListState) {
    PageLeftEffect(editing::onPageLeft)
    DisposableEffect(editing, listState) {
        if (editing.takeForgottenPlace()) listState.requestScrollToItem(0)
        onDispose {}
    }
}

/**
 * Keeps Home's place as its sections, in [order], change. A LazyColumn keeps its first visible
 * item where it is, by key, which is wrong twice:
 *
 * - A drag moving that item would scroll the page along with it, out from under the finger. A move
 *   during one keeps the page where it was by position instead.
 * - Arranged, Home also lists what it hides while browsed. One that stood at its first section
 *   starts at its top, or a section coming in above that would be out of view (#1063).
 *
 * Asked for when the new order is applied, which comes after the drag callback that caused it,
 * because the request holds for the next measure only.
 */
@Composable
internal fun KeepPlaceEffect(order: List<String>, isEditing: Boolean, isDragging: () -> Boolean, listState: LazyListState) {
    val applied = remember { arrayOf(order) }
    SideEffect {
        val before = applied[0]
        applied[0] = order
        when {
            order == before -> Unit
            isDragging() -> listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
            // More sections, not the same ones in another order: that is a move.
            isEditing && order.size > before.size && order.indexOf(before.firstOrNull()) > 0 && listState.firstVisibleKey == before.first() ->
                listState.requestScrollToItem(0)
        }
    }
}

private val LazyListState.firstVisibleKey: Any?
    get() = layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstVisibleItemIndex }?.key
