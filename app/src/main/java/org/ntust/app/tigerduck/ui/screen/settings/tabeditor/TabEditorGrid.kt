package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.ui.component.SectionHeader
import org.ntust.app.tigerduck.ui.component.flashOnRequest
import org.ntust.app.tigerduck.ui.navigation.icon
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

internal const val TILE_TAG = "tab_editor_tile_"
internal const val REFUSAL_TAG = "tab_editor_refusal"

internal val TileShape = RoundedCornerShape(16.dp)

/** The accent over a selected tile, as faint as a pressed row's. */
private const val SELECTED_TINT_ALPHA = 0.16f

/**
 * How to use the editor ([TabEditorHowTo], with Show me as [onShowExample]), then the features to
 * add, above the bar, each a tile to lift onto it or to tap. While a tab dragged up here would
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

@Composable
private fun GridColumn(edit: TabBarEdit, committed: TabBarEdit, gestures: TabEditorGestures, onShowExample: (() -> Unit)?, tint: Color) {
    Column(Modifier.fillMaxSize().background(tint).padding(top = 12.dp)) {
        TabEditorHowTo(onShowExample, Modifier.padding(bottom = 12.dp))
        SectionHeader(title = stringResource(R.string.tab_editor_section_available_tabs))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = TILE_MIN_SIZE),
            modifier = Modifier.weight(1f, fill = false),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // A tile the bar's preview took stays in its place, as the drag still holds it.
            val kept = gestures.drag.landing?.takeIf { it !in committed.tabs }
            items(edit.gridKeeping(kept), key = { it.id }) { feature ->
                EditorTile(feature, edit, gestures, Modifier.animateItem())
            }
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
private fun EditorTile(feature: AppFeature, edit: TabBarEdit, gestures: TabEditorGestures, modifier: Modifier) {
    val selected = edit.selected == feature
    val colors = MaterialTheme.colorScheme
    val add = stringResource(R.string.action_add)
    val canAdd = edit.canDrop(feature, DropTarget.Slot)
    val tiles = gestures.drag.tiles
    DisposableEffect(feature) { onDispose { tiles.remove(feature) } }
    Column(
        modifier = modifier
            .aspectRatio(1f)
            .onGloballyPositioned { tiles[feature] = it.boundsInRoot() }
            .graphicsLayer {
                val drag = gestures.drag
                alpha = if (drag.lifted?.feature == feature || drag.landing == feature) LIFTED_PLACE_ALPHA else 1f
            }
            .clip(TileShape)
            .background(colors.surface)
            .then(if (selected) Modifier.background(colors.primary.copy(alpha = SELECTED_TINT_ALPHA)) else Modifier)
            .then(if (selected) Modifier.border(2.dp, colors.primary, TileShape) else Modifier)
            .flashOnRequest(stringResource(feature.displayNameRes), shape = TileShape)
            .liftable(feature, fromBar = false, gestures)
            .selectable(selected = selected, role = Role.Button, onClick = { gestures.tap(feature) })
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
