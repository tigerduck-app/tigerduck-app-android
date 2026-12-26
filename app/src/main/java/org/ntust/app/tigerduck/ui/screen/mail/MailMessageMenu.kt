package org.ntust.app.tigerduck.ui.screen.mail

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.MarkFlag
import org.ntust.app.tigerduck.ui.component.PageMenu
import org.ntust.app.tigerduck.ui.component.TextSizeRow
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailMessageViewModel.ViewMode

/**
 * Whether the menu offers "View in light mode": only while the app is drawn dark -- a light app's
 * surface is already a light page -- and only over the formatted view of a mail with an HTML part,
 * the one view drawn on a page at all. Plain text and source are the app's own text, where the
 * item would change nothing on screen.
 */
internal fun offersLightMode(isDark: Boolean, mode: ViewMode, canFormat: Boolean): Boolean =
    isDark && canFormat && mode == ViewMode.FORMATTED

/**
 * The message's ⋮. Named for every action in it, not only the view modes: it also holds mark
 * unread, flag, move and delete.
 */
@Composable
internal fun messageMenu(items: @Composable ColumnScope.(close: () -> Unit) -> Unit) =
    PageMenu(label = stringResource(R.string.school_mail_message_actions), items = items)

/** What the message's ⋮ holds. Internal so [MailMessageMenuTest] can show it and read what TalkBack is told. */
@Composable
internal fun ColumnScope.MessageMenuItems(
    mode: ViewMode,
    /** The text size, whose row heads the menu over the formatted and plain views ([TextSizeRow]). */
    textZoom: Int,
    onTextZoom: (Int) -> Unit,
    canFormat: Boolean,
    offersLightMode: Boolean,
    viewInLight: Boolean,
    onMode: (ViewMode) -> Unit,
    onViewInLight: () -> Unit,
    /** Whether the mail is read, which decides Mark unread or Mark read; null, before it has loaded, leaves the item out. */
    seen: Boolean?,
    /**
     * Whether the mail is flagged, which decides Unflag or Flag (#860); null leaves the item out:
     * before it has loaded, and for a folder that keeps no `\Flagged`.
     */
    flagged: Boolean?,
    /** Mark read or unread ([MarkFlag.SEEN]), or flag or unflag ([MarkFlag.FLAGGED]). */
    onToggle: (MarkFlag) -> Unit,
    /** Null while there is nowhere to move the mail yet, no folder list in hand: the item shows disabled. */
    onMove: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    if (mode != ViewMode.SOURCE) TextSizeRow(textZoom, onTextZoom)
    if (canFormat) {
        ModeItem(stringResource(R.string.school_mail_view_formatted), mode == ViewMode.FORMATTED) { onMode(ViewMode.FORMATTED) }
    }
    ModeItem(stringResource(R.string.school_mail_view_plain), mode == ViewMode.PLAIN) { onMode(ViewMode.PLAIN) }
    ModeItem(stringResource(R.string.school_mail_view_source), mode == ViewMode.SOURCE) { onMode(ViewMode.SOURCE) }
    // A checkbox item, with the views it changes: on, the HTML is redrawn on white paper;
    // off, back on the app's surface.
    if (offersLightMode) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.school_mail_view_light_mode)) },
            onClick = onViewInLight,
            // A Checkbox with no onCheckedChange draws its state but exposes none, so the
            // item itself carries it: TalkBack then reads "checkbox, checked/not checked".
            modifier = Modifier.semantics {
                role = Role.Checkbox
                toggleableState = ToggleableState(viewInLight)
            },
            leadingIcon = {
                Checkbox(
                    checked = viewInLight,
                    onCheckedChange = null
                )
            }
        )
    }
    HorizontalDivider()
    if (seen != null) {
        DropdownMenuItem(
            text = { Text(stringResource(if (seen) R.string.school_mail_mark_unread else R.string.school_mail_mark_read)) },
            onClick = { onToggle(MarkFlag.SEEN) },
        )
    }
    if (flagged != null) {
        DropdownMenuItem(
            text = { Text(stringResource(if (flagged) R.string.school_mail_unflag else R.string.school_mail_flag)) },
            onClick = { onToggle(MarkFlag.FLAGGED) },
        )
    }
    DropdownMenuItem(text = { Text(stringResource(R.string.school_mail_move_to)) }, onClick = { onMove?.invoke() }, enabled = onMove != null)
    HorizontalDivider()
    // Red, like deleting a course from the class table (ClassTableCourseCell) -- the one
    // entry in this menu that loses mail should read as destructive before it is tapped,
    // not only once the confirmation dialog is up.
    DropdownMenuItem(
        text = {
            Text(
                stringResource(R.string.school_mail_delete),
                color = MaterialTheme.colorScheme.error,
            )
        },
        onClick = onDelete,
    )
}

@Composable
private fun ModeItem(label: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = onClick,
        // As with the light mode checkbox: a RadioButton with no onClick exposes no state, so the
        // item carries it and TalkBack reads which view is the selected one.
        modifier = Modifier.semantics {
            role = Role.RadioButton
            this.selected = selected
        },
        leadingIcon = {
            RadioButton(
                selected = selected,
                onClick = null
            )
        }
    )
}
