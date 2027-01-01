// The body of a Home section that holds shortcuts (Quick widgets, or a
// custom section): a two-column grid of cards that open a feature, the
// iPhone's WidgetGridView. In edit mode each card loses its tap, gains a
// remove button and, held, can be dragged to another slot.

package org.ntust.app.tigerduck.ui.screen.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.zIndex
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.WidgetItem
import org.ntust.app.tigerduck.ui.navigation.icon

private const val COLUMNS = 2
private val CardGap = 12.dp
private val CardHeight = 88.dp

/**
 * A drag of a shortcut card. [onMove] puts the card at a slot, as soon as it is the nearest one;
 * [shown] is the cards' order as the page shows it.
 */
@Stable
private class ShortcutDrag(
    private val gap: Float,
    private val edges: EdgeScroll?,
    shown: () -> List<String>,
    private val onMove: (id: String, toIndex: Int) -> Unit,
    private val haptic: () -> Unit,
) {
    var id by mutableStateOf<String?>(null)
        private set

    /** How far the held card is from its slot. */
    var offset by mutableStateOf(Offset.Zero)
        private set

    /** Every card's size, as all are the same: the last one measured. Until one is, a drag moves nothing. */
    var cell = IntSize.Zero

    private val order = OrderWhileHeld(shown)

    /** The held card's slot when it was lifted. */
    private var startedAt = 0

    fun calls(card: String) = DragCalls(
        start = { at ->
            if (id == null && edges?.start(at, ::shift) != false) {
                id = card
                offset = Offset.Zero
                order.start()
                startedAt = order.now().indexOf(card)
                haptic()
            }
        },
        move = { by, at ->
            if (id == card) {
                edges?.move(at)
                shift(by)
            }
        },
        end = { if (id == card) letGo() },
        cancel = {
            if (id == card) {
                if (order.now().indexOf(card) != startedAt) onMove(card, startedAt)
                letGo()
            }
        },
    )

    fun letGo() {
        if (id == null) return
        id = null
        offset = Offset.Zero
        edges?.stop()
    }

    private fun shift(by: Offset) {
        val held = id ?: return
        offset += by
        if (cell == IntSize.Zero) return
        val cards = order.now()
        val from = cards.indexOf(held)
        if (from < 0) return
        val pitchX = cell.width + gap
        val pitchY = cell.height + gap
        val to = ShortcutGridGeometry.targetIndex(
            from = from, count = cards.size, columns = COLUMNS,
            dx = offset.x, dy = offset.y, pitchX = pitchX, pitchY = pitchY,
        )
        if (to == from) return
        onMove(held, to)
        order.move(from, to)
        // The card now has a new resting slot; take that slot's distance
        // out of the offset so it stays under the finger instead of jumping.
        offset -= Offset(
            x = (to % COLUMNS - from % COLUMNS) * pitchX,
            y = (to / COLUMNS - from / COLUMNS) * pitchY,
        )
        haptic()
    }
}

@Composable
private fun rememberShortcutDrag(
    widgets: List<WidgetItem>,
    onMove: (id: String, toIndex: Int) -> Unit,
    edges: EdgeScroll?,
    haptic: () -> Unit,
): ShortcutDrag {
    val latestOrder by rememberUpdatedState(widgets.map { it.id })
    val latestOnMove by rememberUpdatedState(onMove)
    val latestHaptic by rememberUpdatedState(haptic)
    val gap = with(LocalDensity.current) { CardGap.toPx() }
    return remember(edges, gap) { ShortcutDrag(gap, edges, { latestOrder }, { id, to -> latestOnMove(id, to) }, { latestHaptic() }) }
}

/**
 * @param onOpen a card tapped outside edit mode; the caller decides between
 *   the feature's page and "Coming soon", as the More page does.
 * @param onMove one step of a drag: the card [WidgetItem.id] now belongs at
 *   the given slot. Called only when the slot changed.
 * @param onStep TalkBack's Move up (-1) or Move down (1) for the card, made
 *   where the card is when the action runs (see [rememberMoveActions]).
 * @param onAdd the empty state's button: opens the Add dialog, so a section
 *   created with nothing in it shows how to fill it instead of a bare title.
 */
@Composable
internal fun ShortcutGrid(
    widgets: List<WidgetItem>,
    isEditing: Boolean,
    onOpen: (AppFeature) -> Unit,
    onRemove: (WidgetItem) -> Unit,
    onMove: (widgetId: String, toIndex: Int) -> Unit,
    onAdd: () -> Unit,
    onStep: (widgetId: String, by: Int) -> HomeSectionLayout.Step? = { _, _ -> null },
    /** The page's, while arranged, which a card held near the page's top or bottom scrolls. */
    edges: EdgeScroll? = null,
    /** What a lifted card, and each slot it takes, is felt as. */
    haptic: () -> Unit = {},
) {
    if (widgets.isEmpty()) {
        // 4dp outside plus the button's own 12dp lines its label up with the
        // section title's 16dp gutter.
        TextButton(onClick = onAdd, modifier = Modifier.padding(horizontal = 4.dp)) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.home_section_add_quick_features))
        }
        return
    }

    val drag = rememberShortcutDrag(widgets, onMove, edges, haptic)
    PinnedWhile(drag.id != null)
    // Leaving edit mode mid-drag (back gesture, Done) must not leave a
    // card hanging where the finger was.
    LaunchedEffect(isEditing) { if (!isEditing) drag.letGo() }

    // One parent for every card, not a Row per line: `key` keeps a card's
    // composition — and the pointerInput carrying its drag — only while it
    // stays under the same parent, so with rows a drag died the moment it
    // crossed into the next one.
    TwoColumnLayout(modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
        widgets.forEachIndexed { index, widget ->
            key(widget.id) {
                val isDragging = drag.id == widget.id
                ShortcutCard(
                    widget = widget,
                    index = index,
                    count = widgets.size,
                    isEditing = isEditing,
                    isDragging = isDragging,
                    onOpen = { onOpen(widget.feature) },
                    onRemove = { onRemove(widget) },
                    onStep = { onStep(widget.id, it) },
                    modifier = Modifier
                        // Over its neighbours while lifted; the layout
                        // honours zIndex like any other.
                        .zIndex(if (isDragging) 1f else 0f)
                        .offset { if (drag.id == widget.id) drag.offset.round() else IntOffset.Zero }
                        .onSizeChanged { drag.cell = it }
                        .then(
                            if (isEditing) {
                                // After a long press, as on the iPhone: the
                                // page scrolls while editing, and a swipe
                                // that starts on a card is that scroll.
                                Modifier.movedByDrag(widget.id, drag.calls(widget.id), afterHold = true)
                            } else {
                                Modifier
                            }
                        ),
                )
            }
        }
    }
}

/**
 * Its children in [COLUMNS] equal columns, [CardGap] apart, row after row.
 * A child's own offset (the drag) moves it within the slot it is placed
 * in, as it would in a Row.
 */
@Composable
private fun TwoColumnLayout(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val gap = CardGap.roundToPx()
        val cellWidth = ((constraints.maxWidth - gap * (COLUMNS - 1)) / COLUMNS).coerceAtLeast(0)
        val placeables = measurables.map { it.measure(Constraints.fixedWidth(cellWidth)) }
        val cellHeight = placeables.maxOfOrNull { it.height } ?: 0
        val rows = (placeables.size + COLUMNS - 1) / COLUMNS
        val height = if (rows == 0) 0 else rows * cellHeight + (rows - 1) * gap
        layout(constraints.maxWidth, height) {
            placeables.forEachIndexed { i, placeable ->
                placeable.placeRelative(
                    x = (i % COLUMNS) * (cellWidth + gap),
                    y = (i / COLUMNS) * (cellHeight + gap),
                )
            }
        }
    }
}

@Composable
private fun ShortcutCard(
    widget: WidgetItem,
    index: Int,
    count: Int,
    isEditing: Boolean,
    isDragging: Boolean,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    onStep: (by: Int) -> HomeSectionLayout.Step?,
    modifier: Modifier = Modifier,
) {
    // The same ramp as a dragged section: elevation says "lifted", no wiggle.
    val elevation by animateFloatAsState(
        targetValue = if (isDragging) 12f else 0f,
        label = "shortcut-drag-elevation",
    )
    val shape = RoundedCornerShape(12.dp)
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    val cardModifier = Modifier
        .fillMaxSize()
        .then(if (isDragging) Modifier.shadow(elevation.dp, shape) else Modifier)
    val featureName = stringResource(widget.feature.displayNameRes)
    val removeLabel = stringResource(R.string.action_remove)
    // The drag and the cross, as actions TalkBack can perform since it
    // cannot drag: the moves, and removal, named for the card.
    val moves = rememberMoveActions(index, count, onStep)
    val latestOnRemove by rememberUpdatedState(onRemove)
    val editActions = remember(moves, removeLabel) {
        moves + CustomAccessibilityAction(removeLabel) { latestOnRemove(); true }
    }

    Box(modifier = modifier.height(CardHeight)) {
        if (isEditing) {
            // Not a button while editing: a double tap would do nothing, so
            // TalkBack is not told to try; the card reads as one element,
            // its name, with the actions above.
            Card(
                shape = shape,
                colors = colors,
                modifier = cardModifier.semantics(mergeDescendants = true) { customActions = editActions },
            ) { ShortcutCardContent(widget.feature, featureName) }
        } else {
            Card(onClick = onOpen, shape = shape, colors = colors, modifier = cardModifier) {
                ShortcutCardContent(widget.feature, featureName)
            }
        }
        if (isEditing) {
            // Top-start, as on the iPhone: the section's own remove button
            // overlays the top-end corner of the first row, and the two must
            // not sit under one another.
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (-6).dp, y = (-6).dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.error)
                    .clickable(enabled = !isDragging) { onRemove() }
                    // Three crosses that each said only "Remove" could not be
                    // told apart; named as a recipient chip's cross is.
                    .semantics { contentDescription = "$removeLabel $featureName" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onError,
                    modifier = Modifier.size(16.dp),
                )
            }
            // Decorative: the whole card drags, this only says so.
            Icon(
                Icons.Filled.DragHandle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(20.dp),
            )
        }
    }
}

@Composable
private fun ShortcutCardContent(feature: AppFeature, featureName: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(
            imageVector = feature.icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = featureName,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
