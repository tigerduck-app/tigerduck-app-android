package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.data.sharing.ImportedPerson.Placement
import org.ntust.app.tigerduck.penpal.PenPalMark
import org.ntust.app.tigerduck.ui.component.SectionHeader
import org.ntust.app.tigerduck.ui.screen.classtable.day
import org.ntust.app.tigerduck.ui.screen.classtable.icon
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableListRows.Header
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableListRows.Row
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableListRows.User
import org.ntust.app.tigerduck.ui.screen.classtable.spoken
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/** The test tag of a person's drag handle on the Class tables list. */
internal fun classTableListHandleTag(id: String) = "class-table-list-handle-$id"

/** A drag of one person's row by its handle: saved as it [end]s, and dropped as the system cancels it. */
internal interface RowDrag {
    fun start(key: String)
    fun by(delta: Float)
    fun end()
    fun cancel()
}

/**
 * One row of the Class tables list: a section's header, the user's own class table, which renames
 * the own nickname where [ClassTableListActions.onRenameOwn] allows, or someone in the list.
 */
@Composable
internal fun ClassTableListRow(row: Row, userName: String, actions: ClassTableListActions, drag: RowDrag) {
    when (row) {
        is Header -> SectionHeader(stringResource(row.placement.title), Modifier.padding(top = 12.dp, bottom = 4.dp))
        // No handle and no swipe: it stays first.
        User -> {
            val rename = actions.onRenameOwn
            val label = stringResource(R.string.class_table_rename_title)
            val surface = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            ListRowText(userName, if (rename == null) surface else surface.clickable(onClickLabel = label, onClick = rename))
        }
        is ClassTableListRows.Person -> if (row.isPenPal) PenPalRow(row, actions, drag) else PersonRow(row.person, actions, drag)
    }
}

/** TalkBack's rename and its moves of [person] into each other section, last there. */
@Composable
private fun renameAndMoves(person: ImportedPerson, actions: ClassTableListActions): List<CustomAccessibilityAction> {
    val rename = CustomAccessibilityAction(stringResource(R.string.class_table_rename_title)) { actions.onRename(person); true }
    return listOf(rename) + Placement.entries.filter { it != person.placement }.map { placement ->
        CustomAccessibilityAction(stringResource(placement.title)) { actions.onMove(person.id, placement, null); true }
    }
}

/** An imported class table: a tap renames, a swipe to the start deletes, and TalkBack offers both and the moves. */
@Composable
private fun PersonRow(person: ImportedPerson, actions: ClassTableListActions, drag: RowDrag) {
    val dismiss = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()
    val offered = renameAndMoves(person, actions)
    val deleteLabel = stringResource(R.string.class_table_delete_user)
    SwipeToDismissBox(
        state = dismiss,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error).padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) { Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.onError) }
        },
        // The swipe asks first, as the class table's delete does, so the row comes back.
        onDismiss = {
            actions.onDelete(person)
            scope.launch { dismiss.reset() }
        },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .clickable { actions.onRename(person) }
                // On the row TalkBack focuses, which the swipe's box around it is not.
                .semantics { customActions = offered + CustomAccessibilityAction(deleteLabel) { actions.onDelete(person); true } },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ListRowText(person.nickname, Modifier.weight(1f))
            DragHandle(person.id, drag)
        }
    }
}

/**
 * A pen pal (iOS ClassTableListView): a tap on the name renames them, one beside it or on the
 * settings button opens their page, and TalkBack's click opens it too. No swipe deletes them; only
 * ending the pairing on their page does. The mark follows the name, read with it.
 */
@Composable
private fun PenPalRow(row: ClassTableListRows.Person, actions: ClassTableListActions, drag: RowDrag) {
    val person = row.person
    val touch = remember { NameTouch() }
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val slop = with(LocalDensity.current) { NAME_SLOP.toPx() }
    val settings = stringResource(R.string.a11y_pen_pal_settings)
    val offered = renameAndMoves(person, actions)
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .onPlaced { touch.row = it }
            // Where the touch went down, before the click hears it; and once its last event is past,
            // after any click it made took that, nothing, so a touch a scroll took leaves no trace.
            .pointerInput(ltr, slop) {
                awaitEachGesture {
                    touch.down(awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position, slop, ltr)
                    try {
                        while (awaitPointerEvent(PointerEventPass.Final).changes.any { it.pressed }) Unit
                    } finally {
                        touch.forget()
                    }
                }
            }
            .clickable(onClickLabel = settings) { if (touch.takeOnName()) actions.onRename(person) else actions.onOpenPenPal(person) }
            .semantics { customActions = offered },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 56.dp).padding(start = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                person.nickname, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).onPlaced { touch.name = it },
            )
            row.mark?.let { PenPalListMark(it) }
        }
        IconButton(onClick = { actions.onOpenPenPal(person) }) {
            Icon(Icons.Outlined.Info, contentDescription = settings, tint = MaterialTheme.colorScheme.primary)
        }
        DragHandle(person.id, drag)
    }
}

/** How far past a pen pal's name a tap still renames them (iOS ClassTableListCell.nameSlop). */
private val NAME_SLOP = 8.dp

/**
 * Where the touch on a pen pal's row went down: on the name, up to a slop past its end, or beside
 * it (iOS ClassTableListCell.isOnName), held until the touch ends. A click TalkBack or a keyboard
 * makes has no touch, so it is beside.
 */
private class NameTouch {
    var row: LayoutCoordinates? = null
    var name: LayoutCoordinates? = null
    private var onName = false

    fun down(position: Offset, slop: Float, ltr: Boolean) {
        val row = row?.takeIf { it.isAttached }
        val name = name?.takeIf { it.isAttached }
        if (row == null || name == null) {
            onName = false
            return
        }
        val bounds = row.localBoundingBoxOf(name)
        onName = if (ltr) position.x <= bounds.right + slop else position.x >= bounds.left - slop
    }

    fun takeOnName(): Boolean = onName.also { onName = false }

    fun forget() {
        onName = false
    }
}

/** A pen pal's mark after their name: its symbol, and a frozen class table's day, read as one. */
@Composable
private fun PenPalListMark(mark: PenPalMark) {
    val locale = LocalConfiguration.current.locales[0]
    val day = remember(mark, locale) { mark.day(locale) }
    val spoken = mark.spoken(day)
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)
    Row(
        Modifier.clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(mark.icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        if (day != null) Text(day, style = MaterialTheme.typography.bodySmall, color = color, maxLines = 1)
    }
}

@Composable
private fun DragHandle(id: String, drag: RowDrag) {
    Box(
        Modifier
            .size(48.dp)
            .testTag(classTableListHandleTag(id))
            // Up and down only, so a swipe to delete that starts on the handle still swipes.
            .pointerInput(id) {
                detectVerticalDragGestures(
                    onDragStart = { drag.start(id) },
                    onVerticalDrag = { change, amount ->
                        change.consume()
                        drag.by(amount)
                    },
                    onDragEnd = { drag.end() },
                    onDragCancel = { drag.cancel() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.DragHandle, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ListRowText(text: String, modifier: Modifier = Modifier) {
    Box(modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
        Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
