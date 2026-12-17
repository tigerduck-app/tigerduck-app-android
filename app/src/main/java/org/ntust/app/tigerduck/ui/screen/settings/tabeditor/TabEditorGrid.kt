package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.ui.component.SectionHeader
import org.ntust.app.tigerduck.ui.component.flashOnRequest
import org.ntust.app.tigerduck.ui.navigation.icon
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import kotlin.math.max

internal const val TILE_TAG = "tab_editor_tile_"
internal const val REFUSAL_TAG = "tab_editor_refusal"

internal val TileShape = RoundedCornerShape(16.dp)

/** The accent over a selected tile, as faint as a pressed row's. */
private const val SELECTED_TINT_ALPHA = 0.16f

/**
 * How to use the editor ([TabEditorHowTo], with Show me as [onShowExample]), then the features to
 * add, above the bar, each a tile to lift onto it or to tap: [committed]'s, as stored, whatever a
 * drag's preview ([edit]) shows on the bar. While a tab dragged up here would
 * leave the bar, the area takes a faint tint of the error color; the bar's last tab held here
 * says the bar needs one ([RefusalNote]).
 */
@Composable
internal fun TabEditorGrid(
    edit: TabBarEdit,
    committed: TabBarEdit,
    gestures: TabEditorGestures,
    onShowExample: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val removing = gestures.drag.target == DropTarget.Grid
    val tint by animateColorAsState(
        if (removing) MaterialTheme.colorScheme.error.copy(alpha = 0.08f) else Color.Transparent,
        label = "remove_tint",
    )
    Box(modifier.fillMaxSize()) {
        GridColumn(edit, committed, gestures, onShowExample, tint)
        RefusalNote(gestures.drag.refused, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

/**
 * The page above the bar, scrolled as one: on a short screen (a phone on its side) every tile can
 * still be reached. The tiles are laid out whole, not lazily, so a tile a drag holds is never
 * dropped as it scrolls out of view; the grid holds a dozen features at most.
 */
@Composable
private fun GridColumn(edit: TabBarEdit, committed: TabBarEdit, gestures: TabEditorGestures, onShowExample: (() -> Unit)?, tint: Color) {
    // A tile that joins once the page is on screen grows into its place; the first ones are there.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { settled = true }
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().background(tint).verticalScroll(scroll).padding(top = 12.dp)) {
        TabEditorHowTo(onShowExample, Modifier.padding(bottom = 12.dp))
        SectionHeader(title = stringResource(R.string.tab_editor_section_available_tabs))
        // The grid as stored: a preview changes the bar alone. A tile it put on the bar stays, as the
        // drag still holds it, and the tab it took the place of joins only once the tile lands there.
        TileGrid(committed.available, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { feature ->
            EditorTile(feature, edit, gestures, { scroll.canScrollForward }, Modifier.animatePlacement().arrival(settled))
        }
        Text(
            stringResource(R.string.tab_editor_max_items_note, AppFeature.MAX_CUSTOM_TABS + 1),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun EditorTile(feature: AppFeature, edit: TabBarEdit, gestures: TabEditorGestures, scrollsUp: () -> Boolean, modifier: Modifier) {
    val selected = edit.selected == feature
    val colors = MaterialTheme.colorScheme
    val add = stringResource(R.string.action_add)
    val canAdd = edit.canDrop(feature, DropTarget.Slot)
    val tiles = gestures.drag.tiles
    DisposableEffect(feature) { onDispose { tiles.remove(feature) } }
    Column(
        modifier = modifier
            .aspectRatio(1f)
            // Its whole square, where it is in the root, also while the page clips part of it.
            .onGloballyPositioned { tiles[feature] = Rect(it.positionInRoot(), it.size.toSize()) }
            .graphicsLayer {
                val drag = gestures.drag
                alpha = if (drag.lifted?.feature == feature || drag.landing == feature) LIFTED_PLACE_ALPHA else 1f
            }
            .clip(TileShape)
            .background(colors.surface)
            .then(if (selected) Modifier.background(colors.primary.copy(alpha = SELECTED_TINT_ALPHA)) else Modifier)
            .then(if (selected) Modifier.border(2.dp, colors.primary, TileShape) else Modifier)
            .flashOnRequest(stringResource(feature.displayNameRes), shape = TileShape)
            .liftable(feature, fromBar = false, gestures, scrollsUp)
            .selectable(selected = selected, role = Role.Button, onClick = { gestures.tap(feature, onBar = false) })
            .semantics {
                customActions = if (canAdd) {
                    listOf(CustomAccessibilityAction(add) { gestures.put(feature, DropTarget.Slot); true })
                } else {
                    emptyList()
                }
            }
            .testTag(TILE_TAG + feature.id)
            .padding(TILE_PADDING),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        TileFace(feature)
    }
}

/** A tile's least width: four across on a phone, its height the same, so each tile is a square. */
private val TILE_MIN_SIZE = 80.dp
private val TILE_GAP = 8.dp

/**
 * [features] as square [tile]s, in rows of as many as fit at least [TILE_MIN_SIZE] wide, each
 * keyed, so a tile keeps its node (and a drag it holds) as the rows change around it.
 */
@Composable
private fun TileGrid(features: List<AppFeature>, modifier: Modifier = Modifier, tile: @Composable (AppFeature) -> Unit) {
    Layout(content = { features.forEach { key(it) { tile(it) } } }, modifier = modifier) { measurables, constraints ->
        val gap = TILE_GAP.roundToPx()
        val width = constraints.maxWidth
        val columns = max(1, (width + gap) / (TILE_MIN_SIZE.roundToPx() + gap))
        val side = (width - gap * (columns - 1)) / columns
        val placeables = measurables.map { it.measure(Constraints.fixed(side, side)) }
        val rows = (placeables.size + columns - 1) / columns
        layout(width, max(0, rows * (side + gap) - gap)) {
            placeables.forEachIndexed { i, it -> it.placeRelative((i % columns) * (side + gap), (i / columns) * (side + gap)) }
        }
    }
}

internal val TILE_PADDING = 8.dp

/**
 * A tile's icon over its short name, the bar's, centered in a square: in its place in the grid and
 * lifted under the finger alike.
 */
@Composable
internal fun TileFace(feature: AppFeature) {
    val colors = MaterialTheme.colorScheme
    Icon(feature.icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(28.dp))
    Spacer(Modifier.height(6.dp))
    // The name the bar shows, on one line, a little smaller rather than broken inside a word.
    val style = MaterialTheme.typography.labelMedium
    BasicText(
        stringResource(feature.shortDisplayNameRes),
        style = style.copy(color = colors.onSurface, textAlign = TextAlign.Center),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.75f, maxFontSize = style.fontSize, stepSize = 0.5.sp),
    )
}
