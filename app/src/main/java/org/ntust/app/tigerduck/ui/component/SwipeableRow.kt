package org.ntust.app.tigerduck.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What a [SwipeableRow] does when it is swiped one way, and the [icon] that comes out from under it
 * as it goes, on [fill] where the row leaves a color behind.
 *
 * How far across the row the swipe has to go is the iPhone's rule (RowSwipeButton), the same on every
 * screen: what [isHardToUndo], as deleting is, runs only near the row's other edge, the rest half way.
 */
internal class RowSwipe(
    val icon: ImageVector,
    val label: String,
    val tint: Color,
    val isHardToUndo: Boolean = false,
    val fill: Color = Color.Unspecified,
    val onSwipe: () -> Unit,
) {
    /** How far a row [width] wide that has moved by [moved] is on the way to where the swipe runs, 1 once it is there. */
    fun progress(moved: Float, width: Int): Float {
        if (width <= 0) return 0f
        return (abs(moved) / (width * if (isHardToUndo) EDGE else HALF_WAY)).coerceIn(0f, 1f)
    }

    fun runs(moved: Float, width: Int): Boolean = progress(moved, width) >= 1f

    companion object {
        /** Read and unread, on a mail and on a bulletin. */
        val ReadTint = Color(0xFF34C759)

        private const val HALF_WAY = 0.5f

        /** As near the other edge as a thumb gets that starts on the row, clear of the system's back gesture. */
        private const val EDGE = 0.75f

        /** A delete: the outlined trash can, and hard to undo unless the caller says it is not. */
        fun delete(
            label: String,
            tint: Color,
            isHardToUndo: Boolean = true,
            fill: Color = Color.Unspecified,
            onSwipe: () -> Unit,
        ) = RowSwipe(Icons.Outlined.Delete, label, tint, isHardToUndo, fill, onSwipe)
    }
}

/**
 * A row swiped toward its end for [leading] and toward its start for [trailing], as the iPhone's
 * lists are, mirrored right to left. The row follows the finger. Let go where the swipe
 * runs ([RowSwipe.runs]), it flies out, does what that side does, and is back in place; anywhere short of
 * it, it springs back, however fast the finger was. It does not move to a side that has nothing.
 *
 * [key] is whose row it is: a swipe in progress must not carry over to another's. Disabled, the row
 * takes no swipe, and one under way ends with the row back in place.
 *
 * An accessibility service cannot perform a drag, so [content] offers each side's action as a custom
 * accessibility action of its own, under the same label.
 */
@Composable
internal fun SwipeableRow(
    key: Any,
    leading: RowSwipe?,
    trailing: RowSwipe?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val latestLeading by rememberUpdatedState(leading)
    val latestTrailing by rememberUpdatedState(trailing)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var width by remember { mutableIntStateOf(0) }
    // Toward the row's end, whichever side that is on.
    val offset = remember(key) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // The drag handler below starts again whenever `enabled` changes, and a drag it was in the
    // middle of ends without its onDragEnd or onDragCancel. So the row is put back at rest here,
    // which also stops a fling-out still running before it acts on a row that no longer offers it.
    LaunchedEffect(enabled) { offset.snapTo(0f) }

    Box(modifier.fillMaxWidth().onSizeChanged { width = it.width }) {
        val uncovered = if (offset.value > 0f) leading else trailing
        if (offset.value != 0f && uncovered != null) UncoveredIcon(uncovered, offset.value, width)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .pointerInput(key, enabled, isRtl) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            scope.launch {
                                val swipe = if (offset.value > 0f) latestLeading else latestTrailing
                                if (swipe?.runs(offset.value, width) == true) {
                                    offset.animateTo(if (offset.value > 0f) width.toFloat() else -width.toFloat(), tween(200))
                                    swipe.onSwipe()
                                    offset.snapTo(0f)
                                } else {
                                    offset.animateTo(0f, spring())
                                }
                            }
                        },
                        onDragCancel = { scope.launch { offset.animateTo(0f, spring()) } },
                        onHorizontalDrag = { _, delta ->
                            scope.launch {
                                val moved = offset.value + if (isRtl) -delta else delta
                                offset.snapTo(
                                    moved.coerceIn(
                                        if (latestTrailing == null) 0f else Float.NEGATIVE_INFINITY,
                                        if (latestLeading == null) 0f else Float.POSITIVE_INFINITY,
                                    ),
                                )
                            }
                        },
                    )
                },
            content = content,
        )
    }
}

/** The icon of [swipe] on the side the row uncovers, growing in until the swipe runs. */
@Composable
private fun BoxScope.UncoveredIcon(swipe: RowSwipe, moved: Float, width: Int) {
    val progress = swipe.progress(moved, width)
    Box(
        Modifier.matchParentSize().background(swipe.fill).padding(horizontal = 20.dp),
        contentAlignment = if (moved > 0f) Alignment.CenterStart else Alignment.CenterEnd,
    ) {
        Icon(
            swipe.icon,
            swipe.label,
            tint = swipe.tint,
            modifier = Modifier.size(26.dp).alpha(progress).scale(0.5f + 0.5f * progress),
        )
    }
}
