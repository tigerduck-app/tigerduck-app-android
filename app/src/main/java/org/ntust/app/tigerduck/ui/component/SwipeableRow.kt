package org.ntust.app.tigerduck.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** What a [SwipeableRow] does when it is swiped one way, and the [icon] that comes out from under it as it goes. */
internal class RowSwipe(val icon: ImageVector, val label: String, val tint: Color, val onSwipe: () -> Unit) {
    companion object {
        /** Read and unread, on a mail and on a bulletin. */
        val ReadTint = Color(0xFF34C759)
    }
}

/**
 * A row swiped to the right for [leading] and to the left for [trailing], as the iPhone's lists
 * are: School Mail's and the bulletins'. Past 100dp of a drag that moves the row 0.6 of the finger's
 * way, the row flies out, does what that side does, and is back in place; short of it, it springs
 * back. With no [trailing] the row does not move to the left.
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
    leading: RowSwipe,
    trailing: RowSwipe?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val latestLeading by rememberUpdatedState(leading)
    val latestTrailing by rememberUpdatedState(trailing)
    val thresholdPx = with(LocalDensity.current) { 100.dp.toPx() }
    val offset = remember(key) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // The drag handler below starts again whenever `enabled` changes, and a drag it was in the
    // middle of ends without its onDragEnd or onDragCancel. So the row is put back at rest here,
    // which also stops a fling-out still running before it acts on a row that no longer offers it.
    LaunchedEffect(enabled) { offset.snapTo(0f) }

    Box(modifier.fillMaxWidth()) {
        val uncovered = if (offset.value > 0f) leading else trailing
        if (offset.value != 0f && uncovered != null) {
            val progress = (abs(offset.value) / thresholdPx).coerceIn(0f, 1f)
            Box(
                Modifier.matchParentSize().padding(horizontal = 20.dp),
                contentAlignment = if (offset.value > 0f) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Icon(
                    uncovered.icon,
                    uncovered.label,
                    tint = uncovered.tint,
                    modifier = Modifier.size(26.dp).alpha(progress).scale(0.5f + 0.5f * progress),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .pointerInput(key, enabled) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            scope.launch {
                                val swipe = if (offset.value > 0f) latestLeading else latestTrailing
                                if (abs(offset.value) >= thresholdPx && swipe != null) {
                                    offset.animateTo(if (offset.value > 0f) 2000f else -2000f, tween(200))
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
                                val moved = offset.value + delta * 0.6f
                                offset.snapTo(if (latestTrailing == null) moved.coerceAtLeast(0f) else moved)
                            }
                        },
                    )
                },
            content = content,
        )
    }
}
