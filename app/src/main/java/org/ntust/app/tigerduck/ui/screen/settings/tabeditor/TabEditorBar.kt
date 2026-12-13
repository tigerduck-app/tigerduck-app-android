package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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

internal const val BAR_TAG = "tab_editor_bar_"
internal const val SLOT_TAG = "tab_editor_bar_slot"

/** How faint a feature's place stays while it is lifted. */
internal const val LIFTED_PLACE_ALPHA = 0.35f

/**
 * The bar as the app draws it, at the foot of the editor: [edit]'s tabs, the empty slot while there
 * is room, and More, locked, last. The tab or slot a drag is over, or the tab a tap selected, shows
 * the bar's own indicator.
 */
@Composable
internal fun TabEditorBar(edit: TabBarEdit, gestures: TabEditorGestures) {
    // A tab that joins once the editor is on screen grows into its place; the first ones are there.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { settled = true }
    Column {
        CurrentTabsHeader()
        NavigationBar(Modifier.onGloballyPositioned { gestures.drag.bar = it.boundsInRoot() }) {
            edit.tabs.forEach { feature -> key(feature) { EditorTab(feature, edit, gestures, settled) } }
            if (edit.hasRoom) key(DropTarget.Slot) { EditorSlot(gestures, settled, waiting = edit.selected != null) }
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
    val canRemove = edit.canDrop(feature, DropTarget.Grid)
    NavigationBarItem(
        selected = drag.target == target || drag.hint == target || edit.selected == feature,
        onClick = { gestures.tap(feature) },
        icon = { TabBarIcon(feature) },
        label = { TabBarLabel(stringResource(feature.shortDisplayNameRes)) },
        alwaysShowLabel = true,
        modifier = Modifier
            .onGloballyPositioned { drag.cells[target] = it.boundsInRoot() }
            .animatePlacement()
            .arrival(settled)
            .graphicsLayer { alpha = if (drag.lifted?.feature == feature) LIFTED_PLACE_ALPHA else 1f }
            .flashOnRequest(stringResource(feature.displayNameRes))
            .liftable(feature, fromBar = true, gestures)
            .semantics {
                customActions = if (canRemove) {
                    listOf(CustomAccessibilityAction(remove) { gestures.put(feature, DropTarget.Grid); true })
                } else {
                    emptyList()
                }
            }
            .testTag(BAR_TAG + feature.id),
    )
}

/**
 * The empty slot: a dashed outline where the bar's indicator would be, named as the add it does,
 * in the accent while a selection is [waiting] to be tapped into it.
 */
@Composable
private fun RowScope.EditorSlot(gestures: TabEditorGestures, settled: Boolean, waiting: Boolean) {
    val drag = gestures.drag
    DisposableEffect(Unit) { onDispose { drag.cells.remove(DropTarget.Slot) } }
    val colors = MaterialTheme.colorScheme
    val outline = if (waiting) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.6f)
    val add = stringResource(R.string.action_add)
    NavigationBarItem(
        selected = drag.target == DropTarget.Slot || drag.hint == DropTarget.Slot,
        onClick = { gestures.tapSlot() },
        icon = {
            Icon(
                Icons.Filled.Add,
                contentDescription = null,
                modifier = Modifier.drawBehind {
                    // The bar's indicator is 64 by 32 around the icon.
                    val pill = Size(64.dp.toPx(), 32.dp.toPx())
                    drawRoundRect(
                        color = outline,
                        topLeft = Offset((size.width - pill.width) / 2, (size.height - pill.height) / 2),
                        size = pill,
                        cornerRadius = CornerRadius(pill.height / 2),
                        style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
                    )
                },
            )
        },
        label = { TabBarLabel(add) },
        alwaysShowLabel = true,
        modifier = Modifier
            .onGloballyPositioned { drag.cells[DropTarget.Slot] = it.boundsInRoot() }
            .animatePlacement()
            .arrival(settled)
            .testTag(SLOT_TAG),
    )
}

/** More, which never moves and takes nothing: dimmed, with a lock. */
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
        modifier = Modifier.animatePlacement(),
    )
}

/** Slides to a new place in the bar from the old one, rather than jumping there. */
@Composable
private fun Modifier.animatePlacement(): Modifier {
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
private fun Modifier.arrival(settled: Boolean): Modifier {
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
