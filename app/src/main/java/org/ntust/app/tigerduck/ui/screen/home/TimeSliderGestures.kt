package org.ntust.app.tigerduck.ui.screen.home

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.util.fastFirstOrNull

/**
 * The time machine track's gestures: a drag across it moves the time ([onDrag], in pixels, from
 * [onDragStart] to [onDragEnd]), and a quick double tap goes back to now ([onDoubleTap]), as the
 * 現在 button does. A tap moves nothing, so the second tap of a double tap is never a drag's start.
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
    onDoubleTap: () -> Unit,
): Modifier = pointerInput(key) {
    // When the last tap lifted, while a second one may still make it a double tap.
    var tapUp: Long? = null
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val second = tapUp?.let { down.uptimeMillis - it <= viewConfiguration.doubleTapTimeoutMillis } == true
        tapUp = null
        var overSlop = 0f
        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
            change.consume()
            overSlop = over
        }
        if (drag == null) {
            // A tap, if the finger lifted with nobody else taking it; else the page took the gesture.
            val up = currentEvent.changes.fastFirstOrNull { it.id == down.id }?.takeIf { it.changedToUp() }
            when {
                up == null -> Unit
                second -> onDoubleTap()
                else -> tapUp = up.uptimeMillis
            }
            return@awaitEachGesture
        }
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
