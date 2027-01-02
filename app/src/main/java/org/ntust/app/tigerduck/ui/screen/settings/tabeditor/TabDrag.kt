package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.data.model.AppFeature
import kotlin.math.abs

/**
 * A feature a drag lifted: from the bar or the grid ([fromBar]), its place there
 * ([bounds], in the root's coordinates) and where on it the finger took it ([grab]).
 */
internal data class Lift(val feature: AppFeature, val fromBar: Boolean, val bounds: Rect, val grab: Offset)

/**
 * What the tab editor's drag shows: the feature [lifted], the finger at [pointer] (both in the
 * root's coordinates), and the [target] it would land on, only ever one it can land on. [cells]
 * are the bar's targets by their bounds, which each tab and the slot keep up to date.
 */
@Stable
internal class TabDrag {
    var lifted by mutableStateOf<Lift?>(null, referentialEqualityPolicy())
    var pointer by mutableStateOf(Offset.Zero)
    var target by mutableStateOf<DropTarget?>(null)
    val cells = mutableMapOf<DropTarget, Rect>()

    /** The grid's tiles by their bounds, and the whole bar's, where the example starts and lands. */
    val tiles = mutableMapOf<AppFeature, Rect>()
    var bar = Rect.Zero

    /** The tabs the bar showed in the layout that gave [cells]: the stored bar's, or a preview's. */
    var cellsTabs: List<AppFeature>? = null

    /**
     * The bar's places as stored, taken once in a drag from [cells] laid out for the stored bar,
     * which the finger is matched against while the preview moves the tabs about under it, so a
     * swap shown never undoes itself. Null until the bar is laid out as stored: as a drag begins,
     * the example's preview may still be up for a frame.
     */
    var frozen: Map<DropTarget, Rect>? = null

    /** Where the bar was ([bar]'s corner) as [frozen] was taken: the bar may move as a whole after (the page sliding in). */
    var frozenAt = Offset.Zero

    /**
     * The bar as it would be if the feature were let go now, shown live on the bar alone while a
     * drag (or the example) is over a tab or the slot, and [landing], the feature whose place in it
     * takes the accent frame; null with nowhere to land. The grid stays as stored: a tab a
     * feature would take the place of joins it only once the feature lands.
     */
    var preview by mutableStateOf<TabBarEdit?>(null)
    var landing by mutableStateOf<AppFeature?>(null)

    /** The feature the example has lifted from its place here, with a drag of its own. */
    var inExample by mutableStateOf<AppFeature?>(null)

    /** Shows [over], [feature] let go there, or nothing with no target. */
    fun previewDrop(edit: TabBarEdit, feature: AppFeature, over: DropTarget?) {
        preview = over?.takeIf { it != DropTarget.Grid }?.let { edit.drop(feature, it) }
        landing = if (preview != null) feature else null
    }

    /** The tab held over the grid, where letting go takes it off the bar, which closes up meanwhile; null for none. */
    val leaving: AppFeature? get() = lifted?.takeIf { it.fromBar && target == DropTarget.Grid }?.feature

    /** A tab that may not leave the bar (the last one) is held over the grid, where it would. */
    var refused by mutableStateOf(false)

    /**
     * The lift a finger holds now, from its lift to its release: one at a time, so a second finger
     * neither lifts another nor moves, lets go or cancels this one, not even from another place of
     * the same feature (its tile and its tab in the preview). [lifted] outlasts it while it glides back.
     */
    var held by mutableStateOf<Lift?>(null, referentialEqualityPolicy())
}

/**
 * The tab editor's gestures, on [edit] as it is now, each change through [onEdit]: a drag lifts
 * a feature as soon as the finger moves, which then follows the finger and, let go over a target,
 * lands there, else goes back to its place. Over a tab or the slot, the bar shows the change at
 * once ([TabDrag.preview]), kept only when the finger lifts there. One finger drags at a time
 * ([TabDrag.held]). A tap selects, or puts the selection where it was tapped ([TabBarEdit.tap]);
 * none while something is lifted. [onHaptic] marks the
 * lift, each new target, and a tap that changed the bar. [reach] is how far above the bar a target
 * still answers ([targetAt]), and [slack] how much further a held one lasts ([heldTarget]).
 */
internal class TabEditorGestures(
    val drag: TabDrag,
    private val edit: () -> TabBarEdit,
    private val onEdit: (TabBarEdit) -> Unit,
    private val onHaptic: () -> Unit,
    private val scope: CoroutineScope,
    private val reach: Float,
    private val slack: Float,
) {
    /**
     * Lifts [lift], the finger [moved] from where it took it so far (the drag's slop), unless
     * another finger already holds one: true when it took it, for this finger's [move], [release]
     * and [cancel] to name; nor a place only a preview shows (the example's), whose feature is not
     * where it stands on the bar as stored. A preview left on the bar (the example's) goes first;
     * with none, what is under the finger is its target at once, for a finger already there.
     */
    fun lift(lift: Lift, moved: Offset = Offset.Zero): Boolean {
        if (drag.held != null || !asStored(lift.feature, lift.fromBar)) return false
        drag.held = lift
        drag.lifted = lift
        drag.pointer = lift.bounds.topLeft + lift.grab + moved
        drag.target = null
        drag.previewDrop(edit(), lift.feature, null)
        drag.frozen = null
        onHaptic()
        move(lift, Offset.Zero)
        return true
    }

    /** Whether [feature] stands on the bar ([onBar]) or in the grid as stored, not only in a preview. */
    private fun asStored(feature: AppFeature, onBar: Boolean) = (feature in edit().tabs) == onBar

    fun move(lift: Lift, by: Offset) {
        if (drag.held !== lift) return
        drag.pointer += by
        if (drag.frozen == null && drag.cellsTabs == edit().tabs) {
            drag.frozen = drag.cells.toMap()
            drag.frozenAt = drag.bar.topLeft
        }
        val frozen = drag.frozen ?: return
        // The finger on the bar as it was when its places were taken, however far the whole bar has moved since.
        val on = drag.pointer - (drag.bar.topLeft - drag.frozenAt)
        val at = heldTarget(targetAt(on, frozen, reach), drag.target, on, frozen, reach, slack)
        val over = at?.takeIf { edit().canDrop(lift.feature, it) }
        val refused = lift.fromBar && at == DropTarget.Grid && over == null
        if (refused != drag.refused) {
            drag.refused = refused
            if (refused) onHaptic()
        }
        if (over == drag.target) return
        drag.target = over
        drag.previewDrop(edit(), lift.feature, over)
        if (over != null) onHaptic()
    }

    fun release(lift: Lift) {
        if (drag.held !== lift) return
        // A drag that never had the bar's places (the example's were up) is matched once now.
        if (drag.frozen == null) move(lift, Offset.Zero)
        drag.held = null
        val target = drag.target
        drag.target = null
        drag.refused = false
        drag.previewDrop(edit(), lift.feature, null)
        if (target == null) return goBack(lift)
        onEdit(edit().drop(lift.feature, target))
        drag.lifted = null
    }

    fun cancel(lift: Lift) {
        if (drag.held !== lift) return
        drag.held = null
        drag.target = null
        drag.refused = false
        drag.previewDrop(edit(), lift.feature, null)
        goBack(lift)
    }

    /** Ends the drag a finger holds, if one does, as if it went back: before Reset or Back acts. */
    fun letGo() {
        drag.held?.let(::cancel)
    }

    /** A tap on [feature]'s tab ([onBar]) or tile, unless that place is only a preview's. */
    fun tap(feature: AppFeature, onBar: Boolean) {
        if (asStored(feature, onBar)) tapped { it.tap(feature) }
    }

    fun tapSlot() = tapped { it.tapSlot() }

    /** The selected tab's remove button: [feature] off the bar, as a drag up into the grid. */
    fun remove(feature: AppFeature) = tapped { it.drop(feature, DropTarget.Grid) }

    /** TalkBack's actions: [feature] put on [target] at once, from where it stands as stored. */
    fun put(feature: AppFeature, target: DropTarget) {
        // Remove takes a tab into the grid, Add a tile onto the bar; not a preview's.
        if (asStored(feature, onBar = target == DropTarget.Grid)) onEdit(edit().drop(feature, target))
    }

    private fun tapped(change: (TabBarEdit) -> TabBarEdit) {
        // Not while a finger holds a drag; one let go may still glide back.
        if (drag.held != null) return
        val before = edit()
        val after = change(before)
        onEdit(after)
        if (after.tabs != before.tabs) onHaptic()
    }

    /** The lifted feature, let go over no target, glides back to its place before it settles there. */
    private fun goBack(lift: Lift) {
        scope.launch {
            animate(
                typeConverter = Offset.VectorConverter,
                initialValue = drag.pointer,
                targetValue = lift.bounds.topLeft + lift.grab,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            ) { value, _ -> if (drag.lifted === lift) drag.pointer = value }
            if (drag.lifted === lift) drag.lifted = null
        }
    }
}

/**
 * Lifts [feature] once its finger moves past the touch slop, with no hold first, and drags it
 * through [gestures] with that finger alone, to where it lifts: from the bar when [fromBar], else
 * from the grid. A swipe up (away from the bar) is left to the page while [scrollsUp] and no drag
 * is held.
 */
@Composable
internal fun Modifier.liftable(
    feature: AppFeature,
    fromBar: Boolean,
    gestures: TabEditorGestures,
    scrollsUp: () -> Boolean = { false },
): Modifier {
    val bounds = remember { arrayOf(Rect.Zero) }
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val latest by rememberUpdatedState(gestures)
    val pageScrollsUp by rememberUpdatedState(scrollsUp)
    // Its whole bounds where it is in the root, also while a scrolled page clips part of it.
    return onGloballyPositioned {
        place[0] = it
        bounds[0] = Rect(it.positionInRoot(), it.size.toSize())
    }
        .pointerInput(feature, fromBar) {
            // What this node's finger lifted, if it took one: only that is moved, let go or cancelled here.
            var mine: Lift? = null
            try {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val slop = awaitTouchSlopOrCancellation(down.id) { change, _ ->
                        val moved = change.position - down.position
                        val up = moved.y < 0f && abs(moved.y) > abs(moved.x)
                        // Its own finger only: one that took over as the first lifted is not this drag's.
                        if (change.id == down.id && !(up && latest.drag.held == null && pageScrollsUp())) change.consume()
                    } ?: return@awaitEachGesture
                    if (slop.id != down.id) return@awaitEachGesture
                    // The finger in the root's coordinates: the node itself may be growing in or sliding over.
                    val root = { local: Offset -> place[0]?.takeIf { it.isAttached }?.localToRoot(local) ?: (bounds[0].topLeft + local) }
                    val downAt = root(down.position)
                    var last = root(slop.position)
                    val lift = Lift(feature, fromBar, bounds[0], downAt - bounds[0].topLeft)
                    if (!latest.lift(lift, last - downAt)) {
                        // Another finger holds one: this one's moves are still the drag's, not the page's.
                        follow(down.id) {}
                        return@awaitEachGesture
                    }
                    mine = lift
                    val lifted = follow(down.id) { at ->
                        val now = root(at)
                        if (now != last) latest.move(lift, now - last)
                        last = now
                    }
                    mine = null
                    if (lifted) latest.release(lift) else latest.cancel(lift)
                }
            } finally {
                // A node that goes away mid-drag hears neither its end nor its cancel.
                mine?.let(latest::cancel)
            }
        }
}

/**
 * Follows the finger [id] alone until it lifts (true) or another takes its moves (false), each of
 * its places (in this node's coordinates) to [onMove], the one where it lifts included.
 */
private suspend fun AwaitPointerEventScope.follow(id: PointerId, onMove: (Offset) -> Unit): Boolean {
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == id } ?: return false
        if (change.isConsumed) return false
        onMove(change.position)
        change.consume()
        if (!change.pressed) return true
    }
}
