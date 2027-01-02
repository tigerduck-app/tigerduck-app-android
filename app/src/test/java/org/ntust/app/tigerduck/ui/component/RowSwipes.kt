package org.ntust.app.tigerduck.ui.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.performTouchInput

/**
 * Drags a row by [share] of its width and lets go: to the right, or for a negative share to the
 * left. In many small moves, the touch slop a drag starts with on top, so the row itself moves [share].
 */
internal fun SemanticsNodeInteraction.swipeAcross(share: Float): SemanticsNodeInteraction = performTouchInput {
    dragAcross(share)
    up()
}

/** [swipeAcross] with the finger still down. */
internal fun TouchInjectionScope.dragAcross(share: Float) {
    val sign = if (share < 0) -1 else 1
    down(if (share < 0) centerRight else centerLeft)
    moveBy(Offset(sign * viewConfiguration.touchSlop, 0f))
    repeat(20) { moveBy(Offset(share * width / 20, 0f)) }
}

/** Short of half way, and past it but not at the edge, and at the edge. */
internal const val SHORT_OF_HALF_WAY = 0.45f
internal const val PAST_HALF_WAY = 0.6f
internal const val TO_THE_EDGE = 0.8f
