package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import org.ntust.app.tigerduck.data.model.AppFeature
import kotlin.math.abs

internal const val EXAMPLE_TAG = "tab_editor_example"
internal const val SHOW_EXAMPLE_TAG = "tab_editor_show_example"

/**
 * The example's beats: the wait for the screen to be seen (shorter for Show me), the lift held,
 * the glide down, the rest on the target, the glide back to its place, the fade.
 */
internal const val EXAMPLE_START_MS = 600L
internal const val EXAMPLE_REPLAY_START_MS = 150L
internal const val EXAMPLE_HOLD_MS = 250L
internal const val EXAMPLE_GLIDE_MS = 1000
internal const val EXAMPLE_REST_MS = 600L
internal const val EXAMPLE_RETURN_MS = 900
internal const val EXAMPLE_FADE_MS = 250

/** The finger the example draws under what it drags. */
private val FINGER_SIZE = 36.dp

/**
 * Where the example lands [feature]: what sits at the [bar]'s middle, under the arrow, if
 * [feature] can land there; else the place nearest the middle it can land on. Null with no bar.
 */
internal fun exampleTarget(feature: AppFeature, edit: TabBarEdit, cells: Map<DropTarget, Rect>, bar: Rect): DropTarget? {
    val middle = bar.center.x
    val open = cells.filterKeys { edit.canDrop(feature, it) }
    return open.entries.firstOrNull { (_, cell) -> middle >= cell.left && middle < cell.right }?.key
        ?: open.minByOrNull { (_, cell) -> abs(cell.center.x - middle) }?.key
}

/**
 * The example the editor plays as it opens, and again on Show me ([replay]): the grid's first
 * feature lifts, glides onto the bar's middle ([exampleTarget]) as a drag would, shows the swap
 * there, and is dragged back to its place, the bar left as it was. It draws with a drag
 * of its own ([drag]); the editor's shows its preview of the swap ([TabDrag.preview]).
 */
@Stable
internal class TabEditorExample {
    val drag = TabDrag()
    var alpha by mutableFloatStateOf(1f)

    /** Played, or ended by a touch ([stop]): it waits for [replay]. */
    var over by mutableStateOf(false)
        private set

    /** Whether Show me asked for it, which starts it sooner than as the editor opens. */
    var replayed = false
        private set

    /** Show me's count: each press starts it over, also while it plays. */
    var replays by mutableIntStateOf(0)
        private set

    fun stop() {
        over = true
    }

    fun replay() {
        replayed = true
        over = false
        replays++
    }

    suspend fun play(edit: TabBarEdit, bar: TabDrag) {
        val feature = edit.available.firstOrNull() ?: return stop()
        val from = bar.tiles[feature] ?: return stop()
        val target = exampleTarget(feature, edit, bar.cells, bar.bar) ?: return stop()
        val to = bar.cells[target] ?: return stop()
        val run = replays
        drag.cells.clear()
        drag.cells.putAll(bar.cells)
        drag.pointer = from.center
        alpha = 1f
        drag.lifted = Lift(feature, fromBar = false, bounds = from, grab = from.center - from.topLeft)
        bar.inExample = feature
        try {
            delay(EXAMPLE_HOLD_MS)
            glide(from.center, to.center, EXAMPLE_GLIDE_MS, Glide(edit, feature, target), bar)
            delay(EXAMPLE_REST_MS)
            glide(to.center, from.center, EXAMPLE_RETURN_MS, Glide(edit, feature, target), bar)
            bar.inExample = null
            animate(1f, 0f, animationSpec = tween(EXAMPLE_FADE_MS)) { value, _ -> alpha = value }
        } finally {
            bar.inExample = null
            drag.lifted = null
            drag.target = null
            // A real drag that began over the swap has cleared it already, and may show its own.
            if (bar.lifted == null) bar.previewDrop(edit, feature, null)
            // Cut short by Show me, the next run plays on.
            if (replays == run) stop()
        }
    }

    /** What a glide carries: [feature] from [edit], and the [target] it shows the swap on. */
    private class Glide(val edit: TabBarEdit, val feature: AppFeature, val target: DropTarget)

    /** The finger moves [from] → [to]; over the glide's target, the bar shows the swap, as for a drag. */
    private suspend fun glide(from: Offset, to: Offset, millis: Int, glide: Glide, bar: TabDrag) {
        animate(Offset.VectorConverter, from, to, animationSpec = tween(millis, easing = FastOutSlowInEasing)) { at, _ ->
            drag.pointer = at
            // Stopped, or a finger holds a drag of its own: the bar's preview is no longer the example's.
            if (over || bar.held != null) return@animate
            val onTarget = targetAt(at, drag.cells, 0f)?.takeIf { it == glide.target }
            if (onTarget == drag.target) return@animate
            drag.target = onTarget
            bar.previewDrop(glide.edit, glide.feature, onTarget)
        }
    }
}

/** Ends [example] at the first touch or key anywhere under this, which still goes on to what it was for. */
internal fun Modifier.endsExampleOnTouch(example: TabEditorExample): Modifier = onPreviewKeyEvent {
    if (it.type == KeyEventType.KeyDown) example.stop()
    false
}.pointerInput(example) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        example.stop()
    }
}

/** Plays [example] over the editor ([origin] is its place in the root), on the [bar]'s drag state. */
@Composable
internal fun TabEditorExampleOverlay(example: TabEditorExample, edit: TabBarEdit, bar: TabDrag, origin: Offset) {
    val latestEdit by rememberUpdatedState(edit)
    LaunchedEffect(example, example.over, example.replays) {
        if (example.over) return@LaunchedEffect
        delay(if (example.replayed) EXAMPLE_REPLAY_START_MS else EXAMPLE_START_MS)
        if (bar.lifted == null) example.play(latestEdit, bar) else example.stop()
    }
    val lift = example.drag.lifted ?: return
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = example.alpha }
            .clearAndSetSemantics { testTag = EXAMPLE_TAG },
    ) {
        LiftedFeature(lift, example.drag, origin)
        val finger = MaterialTheme.colorScheme.onSurface
        // Over the lifted feature, which [LiftedFeature] draws a layer up.
        Box(
            Modifier
                .zIndex(2f)
                .offset {
                    val half = FINGER_SIZE.toPx() / 2
                    (example.drag.pointer - origin - Offset(half, half)).round()
                }
                .size(FINGER_SIZE)
                .background(finger.copy(alpha = 0.22f), CircleShape)
                .border(1.5.dp, finger.copy(alpha = 0.45f), CircleShape),
        )
    }
}

/**
 * Where the arrow under the bar's title runs: from just after the title ([titleEnd], at
 * [titleMidY]) to the bar's middle at the foot of the header ([bottom]). A title reaching past the
 * middle has it start from under the title instead, just right of the middle.
 */
internal fun arrowEnds(titleEnd: Float, titleMidY: Float, titleBottom: Float, width: Float, bottom: Float, gap: Float): Pair<Offset, Offset> {
    val end = Offset(width / 2, bottom)
    val start = if (titleEnd + gap < end.x - 2 * gap) Offset(titleEnd + gap, titleMidY) else Offset(end.x + 3 * gap, titleBottom + gap / 2)
    return start to end
}
