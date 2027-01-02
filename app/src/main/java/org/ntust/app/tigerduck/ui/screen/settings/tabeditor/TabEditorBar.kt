package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.ui.component.flashOnRequest
import org.ntust.app.tigerduck.ui.navigation.TabBarIcon
import org.ntust.app.tigerduck.ui.navigation.TabBarLabel
import org.ntust.app.tigerduck.ui.navigation.icon
import kotlin.math.min

internal const val BAR_TAG = "tab_editor_bar_"
internal const val SLOT_TAG = "tab_editor_bar_slot"
internal const val REMOVE_TAG = "tab_editor_remove_"

/** A place's share of the bar while its tab leaves it, next to the others' 1: a weight has to be over zero. */
private const val NO_ROOM = 0.0001f

/** A feature's place is empty while it is lifted: the one under the finger is the feature itself, not a copy. */
internal fun TabDrag.placeAlpha(feature: AppFeature): Float =
    if (lifted?.feature == feature || landing == feature || inExample == feature) 0f else 1f

/**
 * The bar as the app draws it, at the foot of the editor: [edit]'s tabs, the empty slot while there
 * is room, and More, locked, last. The place a drag would land on, or a tap's selection, takes the
 * accent frame; only the tab a tap selected shows the bar's own indicator, and has a remove button
 * if it may leave the bar. A tab held over the grid ([TabDrag.leaving]) has left already: the others
 * close up and the slot is there.
 */
@Composable
internal fun TabEditorBar(edit: TabBarEdit, gestures: TabEditorGestures) {
    // A tab that joins once the editor is on screen grows into its place; the first ones are there.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { settled = true }
    val leaving = gestures.drag.leaving
    // Laid out in this same frame: a drag reads the cells as this bar's.
    SideEffect { gestures.drag.cellsTabs = edit.tabs.filter { it != leaving } }
    Column {
        CurrentTabsHeader()
        NavigationBar(Modifier.onGloballyPositioned { gestures.drag.bar = it.boundsInRoot() }) {
            edit.tabs.forEach { feature -> key(feature) { EditorTab(feature, edit, gestures, settled) } }
            if (edit.hasRoom || leaving != null) key(DropTarget.Slot) { EditorSlot(gestures, settled, waiting = edit.selected != null) }
            LockedMore()
        }
    }
}

@Composable
private fun RowScope.EditorTab(feature: AppFeature, edit: TabBarEdit, gestures: TabEditorGestures, settled: Boolean) {
    val drag = gestures.drag
    val target = DropTarget.Tab(feature)
    DisposableEffect(target) { onDispose { drag.cells.remove(target) } }
    val remove = stringResource(R.string.action_remove)
    val cancel = stringResource(R.string.action_cancel)
    val canRemove = edit.canDrop(feature, DropTarget.Grid)
    val leaving = drag.leaving == feature
    val chosen = drag.landing == feature || edit.selected == feature
    NavigationBarItem(
        // Only a tap's selection is the bar's selected tab, with its indicator. A drag's target is
        // framed alone: the indicator there would read as that tab being open.
        selected = edit.selected == feature,
        onClick = { gestures.tap(feature, onBar = true) },
        icon = {
            if (edit.selected == feature && canRemove) {
                BadgedBox(badge = { RemoveBadge(feature) { gestures.remove(feature) } }) { TabBarIcon(feature) }
            } else {
                TabBarIcon(feature)
            }
        },
        label = { TabBarLabel(stringResource(feature.shortDisplayNameRes)) },
        alwaysShowLabel = true,
        modifier = Modifier
            // Kept while it leaves the bar, as its node holds the drag, but it takes no room there.
            .then(if (leaving) Modifier.weight(NO_ROOM) else Modifier)
            .onGloballyPositioned { if (!leaving) drag.cells[target] = it.boundsInRoot() }
            .animatePlacement()
            .arrival(settled)
            .then(if (leaving) Modifier.clipToBounds() else Modifier)
            .placeFrame(if (chosen) PlaceFrame.Chosen else PlaceFrame.Open)
            .graphicsLayer { alpha = drag.placeAlpha(feature) }
            .flashOnRequest(stringResource(feature.displayNameRes))
            .liftable(feature, fromBar = true, gestures)
            .semantics {
                // A selected Tab offers TalkBack no click, so Cancel lets go of it.
                customActions = listOfNotNull(
                    CustomAccessibilityAction(remove) { gestures.put(feature, DropTarget.Grid); true }.takeIf { canRemove },
                    CustomAccessibilityAction(cancel) { gestures.tap(feature, onBar = true); true }.takeIf { edit.selected == feature },
                )
            }
            .testTag(BAR_TAG + feature.id),
    )
}

/**
 * On the selected tab, while it may leave the bar: a minus that takes it off, as a drag up into
 * the grid does, for a keyboard (it takes focus) or a tap.
 */
@Composable
private fun RemoveBadge(feature: AppFeature, onRemove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Icon(
        Icons.Filled.Remove,
        contentDescription = stringResource(R.string.action_remove),
        tint = colors.onError,
        modifier = Modifier
            .offset(x = 6.dp)
            .size(20.dp)
            .clip(CircleShape)
            .background(colors.error)
            .clickable(role = Role.Button, onClick = onRemove)
            .padding(3.dp)
            .testTag(REMOVE_TAG + feature.id),
    )
}

/**
 * The empty slot: a plus in its dashed place, named as the add it does, in the accent while a
 * selection is [waiting] to be tapped into it. A drag over it shows the feature joining the bar
 * there ([TabDrag.preview]) instead.
 */
@Composable
private fun RowScope.EditorSlot(gestures: TabEditorGestures, settled: Boolean, waiting: Boolean) {
    val drag = gestures.drag
    DisposableEffect(Unit) { onDispose { drag.cells.remove(DropTarget.Slot) } }
    val add = stringResource(R.string.action_add)
    NavigationBarItem(
        selected = false,
        onClick = { gestures.tapSlot() },
        icon = { Icon(Icons.Filled.Add, contentDescription = null) },
        label = { TabBarLabel(add) },
        alwaysShowLabel = true,
        modifier = Modifier
            .onGloballyPositioned { drag.cells[DropTarget.Slot] = it.boundsInRoot() }
            .animatePlacement()
            .arrival(settled)
            .placeFrame(if (waiting) PlaceFrame.Chosen else PlaceFrame.Open)
            .testTag(SLOT_TAG),
    )
}

/** More, which never moves and takes nothing: dimmed, with a lock, in a faint frame. */
@Composable
private fun RowScope.LockedMore() {
    NavigationBarItem(
        selected = false,
        onClick = {},
        enabled = false,
        icon = {
            BadgedBox(
                badge = {
                    Badge(containerColor = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.offset(x = 6.dp)) {
                        Icon(
                            Icons.Filled.Lock,
                            contentDescription = stringResource(R.string.tab_editor_locked),
                            modifier = Modifier.size(10.dp),
                        )
                    }
                },
            ) { Icon(AppFeature.MORE.icon, contentDescription = stringResource(AppFeature.MORE.displayNameRes)) }
        },
        label = { TabBarLabel(stringResource(AppFeature.MORE.shortDisplayNameRes)) },
        alwaysShowLabel = true,
        modifier = Modifier.animatePlacement().placeFrame(PlaceFrame.Locked),
    )
}

/** How a place in the bar's frame looks: open for a tile, chosen as the target, or locked (More). */
internal enum class PlaceFrame { Open, Chosen, Locked }

/**
 * A dashed square around a place in the bar, with a tile's corners ([TileShape]), so each tab
 * reads as a place a tile from the grid fits into.
 */
@Composable
private fun Modifier.placeFrame(frame: PlaceFrame): Modifier {
    val colors = MaterialTheme.colorScheme
    val color = when (frame) {
        PlaceFrame.Open -> colors.onSurfaceVariant.copy(alpha = 0.5f)
        PlaceFrame.Chosen -> colors.primary
        PlaceFrame.Locked -> colors.onSurfaceVariant.copy(alpha = 0.2f)
    }
    return drawBehind {
        val inset = 3.dp.toPx()
        val side = min(size.width, size.height) - 2 * inset
        drawRoundRect(
            color = color,
            topLeft = Offset((size.width - side) / 2, (size.height - side) / 2),
            size = Size(side, side),
            cornerRadius = CornerRadius(16.dp.toPx()),
            style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
        )
    }
}

/** Slides to a new place in the bar from the old one, rather than jumping there. */
@Composable
internal fun Modifier.animatePlacement(): Modifier {
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf<IntOffset?>(null) }
    val moving = remember { arrayOfNulls<Animatable<IntOffset, AnimationVector2D>>(1) }
    return onPlaced { target = it.positionInParent().round() }
        .offset {
            val to = target ?: return@offset IntOffset.Zero
            val anim = moving[0] ?: Animatable(to, IntOffset.VectorConverter).also { moving[0] = it }
            if (anim.targetValue != to) {
                scope.launch { anim.animateTo(to, spring(stiffness = Spring.StiffnessMediumLow)) }
            }
            anim.value - to
        }
}

/** Grows in, with a little spring, unless the bar was [settled] not yet: the first tabs are just there. */
@Composable
internal fun Modifier.arrival(settled: Boolean): Modifier {
    val shown = remember { Animatable(if (settled) 0f else 1f) }
    LaunchedEffect(Unit) {
        shown.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
    }
    return graphicsLayer {
        val shownNow = shown.value
        scaleX = 0.5f + 0.5f * shownNow
        scaleY = scaleX
        alpha = shownNow.coerceIn(0f, 1f)
    }
}
