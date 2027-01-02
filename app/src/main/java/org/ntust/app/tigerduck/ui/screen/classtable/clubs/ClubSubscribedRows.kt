// 已訂閱: the subscribed clubs in priority order. A long press on a row's handle drags it to a new
// place, as the tab editor's rows move (iPhone #971 shows the handle); a swipe to the start shows
// Unsubscribe as a red icon and takes the club off half way across, as Home's assignment
// rows swipe (iPhone #972); the color square opens the club's color.

package org.ntust.app.tigerduck.ui.screen.classtable.clubs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.clubs.ClubCard
import org.ntust.app.tigerduck.ui.component.RowSwipe
import org.ntust.app.tigerduck.ui.component.SwipeableRow
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/** The red of the Unsubscribe swipe, the iPhone's system red, as Home's swipes take the iPhone's colors. */
private val UNSUBSCRIBE_RED = Color(0xFFFF3B30)

/** [clubs] in priority order; [onReorder] gets their ids in the new order and the one moved, once a drag ends. */
@Composable
internal fun SubscribedClubs(
    clubs: List<ClubCard>,
    name: (ClubCard) -> String,
    color: (Int) -> Int,
    onReorder: (shown: List<Int>, moved: Int) -> Unit,
    onUnsubscribe: (ClubCard) -> Unit,
    onPickColor: (ClubCard) -> Unit,
) {
    // The order while a drag is under way, which the store takes once it ends.
    var dragged by remember { mutableStateOf<List<Int>?>(null) }
    var draggingId by remember { mutableStateOf<Int?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var rowHeight by remember { mutableFloatStateOf(0f) }
    val byId = clubs.associateBy { it.id }
    val order = dragged ?: clubs.map { it.id }

    fun moveBy(step: Int, from: List<Int>, id: Int): List<Int> {
        val at = from.indexOf(id)
        val to = at + step
        if (at < 0 || to !in from.indices) return from
        return from.toMutableList().apply { add(to, removeAt(at)) }
    }

    Column {
        order.forEachIndexed { index, id ->
            val club = byId[id] ?: return@forEachIndexed
            key(id) {
                val dragging = draggingId == id
                Box(
                    modifier = Modifier
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer { translationY = if (dragging) dragOffset else 0f }
                        .onSizeChanged { rowHeight = it.height.toFloat() },
                ) {
                    SubscribedClubRow(
                        club = club,
                        name = name(club),
                        color = Color(0xFF000000.toInt() or color(club.id)),
                        canMoveUp = index > 0,
                        canMoveDown = index < order.lastIndex,
                        onMove = { step -> onReorder(moveBy(step, order, id), id) },
                        onUnsubscribe = { onUnsubscribe(club) },
                        onPickColor = { onPickColor(club) },
                        onDragStart = { draggingId = id; dragOffset = 0f; dragged = order },
                        onDrag = { delta ->
                            dragOffset += delta
                            val now = dragged ?: order
                            if (rowHeight > 0f && dragOffset > rowHeight / 2 && now.indexOf(id) < now.lastIndex) {
                                dragged = moveBy(1, now, id)
                                dragOffset -= rowHeight
                            } else if (rowHeight > 0f && dragOffset < -rowHeight / 2 && now.indexOf(id) > 0) {
                                dragged = moveBy(-1, now, id)
                                dragOffset += rowHeight
                            }
                        },
                        onDragEnd = {
                            dragged?.takeIf { it != clubs.map(ClubCard::id) }?.let { onReorder(it, id) }
                            dragged = null
                            draggingId = null
                            dragOffset = 0f
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SubscribedClubRow(
    club: ClubCard,
    name: String,
    color: Color,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (Int) -> Unit,
    onUnsubscribe: () -> Unit,
    onPickColor: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val latestUnsubscribe by rememberUpdatedState(onUnsubscribe)
    val unsubscribeLabel = stringResource(R.string.class_table_club_unsubscribe_action)
    val moveUp = stringResource(R.string.desktop_settings_sidebar_move_up)
    val moveDown = stringResource(R.string.desktop_settings_sidebar_move_down)
    // The swipe and the drag are gestures TalkBack and a keyboard cannot make, so they are offered as actions.
    val actions = buildList {
        add(CustomAccessibilityAction(unsubscribeLabel) { latestUnsubscribe(); true })
        if (canMoveUp) add(CustomAccessibilityAction(moveUp) { onMove(-1); true })
        if (canMoveDown) add(CustomAccessibilityAction(moveDown) { onMove(1); true })
    }
    SwipeableRow(
        key = club.id,
        leading = null,
        // Subscribing again brings the club back.
        trailing = RowSwipe.delete(unsubscribeLabel, UNSUBSCRIBE_RED, isHardToUndo = false) { latestUnsubscribe() },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .semantics(mergeDescendants = true) { customActions = actions }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ClubColorSquare(color, stringResource(R.string.a11y_class_table_club_color, name), onPickColor)
            ClubNameLabel(name, club.tagline, Modifier.weight(1f))
            DragHandle(club.id, onDragStart, onDrag, onDragEnd)
        }
    }
}

/** The row's drag handle, which a long press picks up. */
@Composable
private fun DragHandle(key: Int, onDragStart: () -> Unit, onDrag: (Float) -> Unit, onDragEnd: () -> Unit) {
    // The gesture outlives the composition it started in, and the list it moves changes under it.
    val start by rememberUpdatedState(onDragStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onDragEnd)
    Icon(
        Icons.Filled.DragHandle,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
        modifier = Modifier
            .size(40.dp)
            .padding(8.dp)
            .pointerInput(key) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { start() },
                    onDrag = { change, offset -> change.consume(); drag(offset.y) },
                    onDragEnd = { end() },
                    onDragCancel = { end() },
                )
            },
    )
}

/** The club's color, a 22dp square, which opens its color sheet. */
@Composable
private fun ClubColorSquare(color: Color, label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(22.dp).clip(RoundedCornerShape(4.dp)).background(color))
    }
}
