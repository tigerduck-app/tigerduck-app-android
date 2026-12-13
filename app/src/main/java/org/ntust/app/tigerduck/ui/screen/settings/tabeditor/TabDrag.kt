package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.data.model.AppFeature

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
    var lifted by mutableStateOf<Lift?>(null)
    var pointer by mutableStateOf(Offset.Zero)
    var target by mutableStateOf<DropTarget?>(null)
    val cells = mutableMapOf<DropTarget, Rect>()

    /** The grid's tiles by their bounds, and the whole bar's, where the example starts and lands. */
    val tiles = mutableMapOf<AppFeature, Rect>()
    var bar = Rect.Zero

    /**
     * The bar's places as they were when the drag began, which the finger is matched against
     * while the preview moves the tabs about under it, so a swap shown never undoes itself.
     */
    var frozen: Map<DropTarget, Rect> = emptyMap()

    /**
     * The bar as it would be if the feature were let go now, shown live while a drag (or the
     * example) is over a tab or the slot, and [landing], the feature whose place in it shows the
     * bar's indicator; null with nowhere to land.
     */
    var preview by mutableStateOf<TabBarEdit?>(null)
    var landing by mutableStateOf<AppFeature?>(null)

    /** Shows [over], [feature] let go there, or nothing with no target. */
    fun previewDrop(edit: TabBarEdit, feature: AppFeature, over: DropTarget?) {
        preview = over?.takeIf { it != DropTarget.Grid }?.let { edit.drop(feature, it) }
        landing = if (preview != null) feature else null
    }

    /** A tab that may not leave the bar (the last one) is held over the grid, where it would. */
    var refused by mutableStateOf(false)

    /**
     * The lift a finger holds now, from its lift to its release: one at a time, so a second finger
     * neither lifts another nor moves, lets go or cancels this one, not even from another place of
     * the same feature (its tile and its tab in the preview). [lifted] outlasts it while it glides back.
     */
    var held: Lift? = null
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
     * and [cancel] to name. A preview left on the bar (the example's) goes first.
     */
    fun lift(lift: Lift, moved: Offset = Offset.Zero): Boolean {
        if (drag.held != null) return false
        drag.held = lift
        drag.lifted = lift
        drag.pointer = lift.bounds.topLeft + lift.grab + moved
        drag.target = null
        drag.previewDrop(edit(), lift.feature, null)
        drag.frozen = drag.cells.toMap()
        onHaptic()
        return true
    }

    fun move(lift: Lift, by: Offset) {
        if (drag.held !== lift) return
        drag.pointer += by
        // Until it is over a target, the bar is as stored: take its places again, as a preview
        // that was on it when the drag began (the example's) may have moved them for a frame.
        if (drag.target == null && drag.preview == null) drag.frozen = drag.cells.toMap()
        val at = heldTarget(targetAt(drag.pointer, drag.frozen, reach), drag.target, drag.pointer, drag.frozen, reach, slack)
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

    fun tap(feature: AppFeature) = tapped { it.tap(feature) }

    fun tapSlot() = tapped { it.tapSlot() }

    /** The selected tab's remove button: [feature] off the bar, as a drag up into the grid. */
    fun remove(feature: AppFeature) = tapped { it.drop(feature, DropTarget.Grid) }

    /** TalkBack's actions: [feature] put on [target] at once. */
    fun put(feature: AppFeature, target: DropTarget) {
        onEdit(edit().drop(feature, target))
    }

    private fun tapped(change: (TabBarEdit) -> TabBarEdit) {
        if (drag.lifted != null) return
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
 * Lifts [feature] once the finger moves past the touch slop, with no hold first, and drags it
 * through [gestures]: from the bar when [fromBar], else from the grid.
 */
@Composable
internal fun Modifier.liftable(feature: AppFeature, fromBar: Boolean, gestures: TabEditorGestures): Modifier {
    val bounds = remember { arrayOf(Rect.Zero) }
    val latest by rememberUpdatedState(gestures)
    // Its whole bounds where it is in the root, also while a scrolled page clips part of it.
    return onGloballyPositioned { bounds[0] = Rect(it.positionInRoot(), it.size.toSize()) }
        .pointerInput(feature, fromBar) {
            // What this node's finger lifted, if it took one: only that is moved, let go or cancelled here.
            var mine: Lift? = null
            try {
                detectDragGestures(
                    orientationLock = null,
                    // Taken where the finger first came down; onDrag then adds the move past the slop.
                    onDragStart = { down, slopReached, overSlop ->
                        val lift = Lift(feature, fromBar, bounds[0], down.position)
                        mine = lift.takeIf { latest.lift(it, slopReached.position - overSlop - down.position) }
                    },
                    onDrag = { change, by ->
                        change.consume()
                        mine?.let { latest.move(it, by) }
                    },
                    onDragEnd = { _ -> mine?.let(latest::release); mine = null },
                    onDragCancel = { mine?.let(latest::cancel); mine = null },
                )
            } finally {
                // A node that goes away mid-drag hears neither its end nor its cancel.
                mine?.let(latest::cancel)
            }
        }
}
