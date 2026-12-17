package org.ntust.app.tigerduck.ui.screen.home

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.util.fastFirstOrNull

/**
 * The time machine track's drag: a drag across it moves the time ([onDrag], in pixels, from
 * [onDragStart] to [onDragEnd]).
 *
 * A drag starts once the finger has gone the touch slop across; until then a swipe up or down is
 * the page's. From then on the finger is the track's alone until it lifts: every move of it is
 * taken, one straight up or down too, which moves no time. Foundation's horizontal drag leaves
 * such a move to whoever wants it, and Home's list, which lost the gesture at the slop, picks a
 * gesture back up at a move nobody took: it would scroll, or pull to refresh, by the whole way the
 * finger had come down since it touched, the page jumping down at once.
 */
internal fun Modifier.timeSliderGestures(
    key: Any?,
    onDragStart: () -> Unit,
    onDrag: (dx: Float) -> Unit,
    onDragEnd: () -> Unit,
): Modifier = pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var overSlop = 0f
        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
            change.consume()
            overSlop = over
        } ?: return@awaitEachGesture
        onDragStart()
        onDrag(overSlop)
        holdDrag(drag.id, onDrag)
        onDragEnd()
    }
}

/**
 * Follows the drag's finger [id], or the next one down once it lifts, until the last one lifts or
 * another handler takes a move first. Every change of it is consumed, a move with nothing across
 * in it and the lift included, so no one under the track picks the gesture up; each move across
 * goes to [onDrag].
 */
private suspend fun AwaitPointerEventScope.holdDrag(id: PointerId, onDrag: (Float) -> Unit) {
    var pointer = id
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.fastFirstOrNull { it.id == pointer } ?: return
        if (change.isConsumed) return
        val dx = change.positionChange().x
        change.consume()
        if (change.changedToUpIgnoreConsumed()) {
            pointer = event.changes.fastFirstOrNull { it.pressed }?.id ?: return
        } else if (dx != 0f) {
            onDrag(dx)
        }
    }
}
