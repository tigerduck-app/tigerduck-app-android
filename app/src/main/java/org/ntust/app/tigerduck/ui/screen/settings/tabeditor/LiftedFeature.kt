package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.RemoveCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.zIndex
import org.ntust.app.tigerduck.ui.navigation.TabBarIcon
import org.ntust.app.tigerduck.ui.navigation.TabBarLabel
import kotlin.math.roundToInt

private const val LIFTED_SCALE = 1.08f

/** How much of the finger's way above or below the bar's middle a feature in its row goes, and the most it goes. */
private const val ACROSS_BAR = 0.25f
private val MOST_ACROSS_BAR = 8.dp

internal const val LIFTED_TAG = "tab_editor_lifted"

/**
 * The lifted feature, drawn over the whole editor ([origin] is the editor's place in the root), a
 * little larger and casting a shadow. Under the finger where it took it, it is a tile's face, or a
 * tab's icon and label. Over a tab or the slot it would land on, it turns into a tab of the
 * bar's size and joins the bar's row, following the finger along it and only a little up or down,
 * as iOS's (tigerduck-app#1363); its place in the row is empty meanwhile. Over the grid, a tab that would leave the bar
 * turns into its tile, as iOS's does into its card (tigerduck-app#1387), with the remove mark; the bar's last tab, which may not, shakes once and shows a block mark.
 */
@Composable
internal fun LiftedFeature(lift: Lift, drag: TabDrag, origin: Offset) {
    val lifting = remember(lift) { Animatable(1f) }
    LaunchedEffect(lift) { lifting.animateTo(LIFTED_SCALE, spring(stiffness = Spring.StiffnessMediumLow)) }
    val overBar = drag.target.let { it is DropTarget.Tab || it == DropTarget.Slot }
    val docked = animateFloatAsState(if (overBar) 1f else 0f, spring(stiffness = Spring.StiffnessMedium), label = "docked")
    // A tab held over the grid turns into the tile it will be there.
    val carded = animateFloatAsState(if (lift.fromBar && drag.target == DropTarget.Grid) 1f else 0f, spring(stiffness = Spring.StiffnessMedium), label = "carded")
    val shake = refusalShake(lift, drag.refused)
    val colors = MaterialTheme.colorScheme
    val chipColor = if (lift.fromBar) colors.surfaceContainer else colors.surface
    Box(
        Modifier
            .zIndex(1f)
            .layout { measurable, _ ->
                val chip = Rect(drag.pointer - lift.grab, lift.bounds.size)
                val cell = drag.cells.values.firstOrNull()?.size ?: lift.bounds.size
                val barTop = drag.cells.values.minOfOrNull { it.top } ?: drag.pointer.y
                val give = (drag.pointer.y - barTop - cell.height / 2) * ACROSS_BAR
                val most = MOST_ACROSS_BAR.toPx()
                val inBar = Rect(Offset(drag.pointer.x - cell.width / 2, barTop + give.coerceIn(-most, most)), cell)
                val tile = drag.tiles.values.firstOrNull()?.size ?: lift.bounds.size
                val card = Rect(drag.pointer - Offset(tile.width / 2, tile.height / 2), tile)
                val bounds = lerp(lerp(chip, card, carded.value), inBar, docked.value)
                val placeable = measurable.measure(Constraints.fixed(bounds.width.roundToInt(), bounds.height.roundToInt()))
                layout(placeable.width, placeable.height) { placeable.place((bounds.topLeft - origin).round()) }
            }
            .graphicsLayer {
                scaleX = lifting.value
                scaleY = lifting.value
                translationX = shake.value.dp.toPx()
                shadowElevation = 8.dp.toPx()
                shape = TileShape
                clip = true
            }
            .drawBehind { drawRect(lerp(lerp(chipColor, colors.surface, carded.value), colors.surfaceContainer, docked.value)) }
            .testTag(LIFTED_TAG),
    ) {
        if (!lift.fromBar || carded.value > 0f) {
            Column(
                Modifier.fillMaxSize().graphicsLayer { alpha = if (lift.fromBar) carded.value else 1f - docked.value }.padding(TILE_PADDING),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) { TileFace(lift.feature) }
        }
        Column(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = if (lift.fromBar) 1f - carded.value else docked.value }
                .padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            TabBarIcon(lift.feature)
            TabBarLabel(stringResource(lift.feature.shortDisplayNameRes))
        }
        if (drag.target == DropTarget.Grid || drag.refused) {
            Icon(
                if (drag.refused) Icons.Filled.Block else Icons.Filled.RemoveCircle,
                contentDescription = null,
                tint = colors.error,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp),
            )
        }
    }
}

/** A short shake, in dp, as the bar refuses the lifted feature (its last tab over the grid). */
@Composable
private fun refusalShake(lift: Lift, refused: Boolean): Animatable<Float, AnimationVector1D> {
    val shake = remember(lift) { Animatable(0f) }
    LaunchedEffect(refused) {
        if (refused) {
            shake.animateTo(
                0f,
                keyframes {
                    durationMillis = 360
                    -8f at 60
                    8f at 120
                    -6f at 180
                    6f at 240
                    -3f at 300
                },
            )
        }
    }
    return shake
}
