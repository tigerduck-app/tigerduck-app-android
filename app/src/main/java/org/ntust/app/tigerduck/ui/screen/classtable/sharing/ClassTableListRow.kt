package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.data.sharing.ImportedPerson.Placement
import org.ntust.app.tigerduck.ui.component.SectionHeader
import org.ntust.app.tigerduck.ui.screen.classtable.PausedPenPalIcon
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableListRows.Header
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableListRows.Row
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableListRows.User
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

/** TalkBack's moves of [person] into each other section, last there. */
@Composable
private fun moves(person: ImportedPerson, actions: ClassTableListActions): List<CustomAccessibilityAction> =
    Placement.entries.filter { it != person.placement }.map { placement ->
        CustomAccessibilityAction(stringResource(placement.title)) { actions.onMove(person.id, placement, null); true }
    }

/** An imported class table: a tap renames, a swipe to the start deletes, and TalkBack offers both and the moves. */
@Composable
private fun PersonRow(person: ImportedPerson, actions: ClassTableListActions, drag: RowDrag) {
    val rename = CustomAccessibilityAction(stringResource(R.string.class_table_rename_title)) { actions.onRename(person); true }
    val offered = listOf(rename) + moves(person, actions)
    val deleteLabel = stringResource(R.string.class_table_remove)
    SwipeToRemove(person.id, deleteLabel, onRemove = { actions.onRemove(person) }) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .clickable { actions.onRename(person) }
                // On the row TalkBack focuses, which the swipe's box around it is not.
                .semantics { customActions = offered + CustomAccessibilityAction(deleteLabel) { actions.onRemove(person); true } },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ListRowText(person.nickname, Modifier.weight(1f))
            DragHandle(person.id, drag)
        }
    }
}

/**
 * A pen pal (iOS ClassTableListView): a tap opens their page, where they are renamed. A swipe to
 * the start ends the pairing, asked first, which TalkBack offers beside the moves. That they are
 * paused follows the name, read with it.
 */
@Composable
private fun PenPalRow(row: ClassTableListRows.Person, actions: ClassTableListActions, drag: RowDrag) {
    val person = row.person
    val end = stringResource(R.string.pen_pal_end)
    val offered = moves(person, actions) + CustomAccessibilityAction(end) { actions.onRemove(person); true }
    SwipeToRemove(person.id, end, onRemove = { actions.onRemove(person) }) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .clickable(onClickLabel = stringResource(R.string.a11y_pen_pal_settings)) { actions.onOpenPenPal(person) }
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
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (row.paused) {
                    Icon(
                        PausedPenPalIcon,
                        contentDescription = stringResource(R.string.a11y_pen_pal_paused),
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            DragHandle(person.id, drag)
        }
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
