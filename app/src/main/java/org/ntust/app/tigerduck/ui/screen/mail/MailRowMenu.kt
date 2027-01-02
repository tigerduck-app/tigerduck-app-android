package org.ntust.app.tigerduck.ui.screen.mail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.ReplyAll
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.ComposeMode
import org.ntust.app.tigerduck.ui.component.DetentSheet
import org.ntust.app.tigerduck.ui.component.readToggleIcon
import org.ntust.app.tigerduck.ui.component.rememberDetentSheetState

/** The least height the preview has, in a window too low for it and the menu: the two then scroll. */
private val LeastPreview = 160.dp

/** The most of the sheet the preview takes, as on the iPhone, and what the sheet leaves of the list above it. */
private const val MOST_PREVIEW = 0.6f
private const val MOST_SHEET = 0.94f

/**
 * A card's long press: the mail itself over its actions, as the iPhone shows it
 * (`MailMessagePeek.swift`), in the app's own sheet. Under [preview], a tap on which is [onOpen]'s:
 * answering the mail, then the actions of its own ⋮ -- read, flag, move, then delete apart, in red --
 * each with its icon. [onAnswer] opens the composer, null for a mail not answered, a draft.
 * [flagLabel], Flag or Unflag, is null where the mail's folder keeps no `\Flagged` (#860), which
 * leaves the item out. Each item closes the sheet first. TalkBack reads the actions ahead of the mail.
 */
@Composable
internal fun MailRowMenu(
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    preview: @Composable (onOpen: () -> Unit) -> Unit,
    onAnswer: ((ComposeMode) -> Unit)?,
    isRead: Boolean,
    readLabel: String,
    onToggleRead: () -> Unit,
    flagLabel: String?,
    onToggleFlag: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    val sheet = rememberDetentSheetState()
    val scope = rememberCoroutineScope()
    // Kept across the activity being made again, which may come before the sheet has closed.
    var picked by rememberSaveable { mutableStateOf<MailRowPick?>(null) }
    val closed: () -> Unit = {
        onDismiss()
        when (picked) {
            MailRowPick.OPEN -> onOpen()
            MailRowPick.REPLY -> onAnswer?.invoke(ComposeMode.REPLY)
            MailRowPick.REPLY_ALL -> onAnswer?.invoke(ComposeMode.REPLY_ALL)
            MailRowPick.FORWARD -> onAnswer?.invoke(ComposeMode.FORWARD)
            MailRowPick.READ -> onToggleRead()
            MailRowPick.FLAG -> onToggleFlag()
            MailRowPick.MOVE -> onMove()
            MailRowPick.DELETE -> onDelete()
            null -> Unit
        }
    }
    // Made again while it was closing, as a change of font size during the hide: the pick runs at once.
    if (remember { picked != null }) {
        LaunchedEffect(Unit) { closed() }
        return
    }
    fun closing(pick: MailRowPick): () -> Unit = {
        // Once: a second pick would cancel the first's close.
        if (picked == null) {
            picked = pick
            scope.launch {
                try {
                    sheet.hide()
                } finally {
                    // Caught on its way down and pulled back up: a later close only closes it. One cut
                    // off with the activity keeps its pick, which the next one finds.
                    if (isActive && !sheet.isClosed) picked = null
                }
            }
        }
    }
    DetentSheet(
        onDismissed = closed,
        state = sheet,
        // The page's, under the preview's card.
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        PreviewOverMenu(preview = { preview(closing(MailRowPick.OPEN)) }) {
            if (onAnswer != null) {
                MenuRow(stringResource(R.string.school_mail_reply), Icons.AutoMirrored.Filled.Reply, closing(MailRowPick.REPLY))
                MenuRow(stringResource(R.string.school_mail_reply_all), Icons.AutoMirrored.Filled.ReplyAll, closing(MailRowPick.REPLY_ALL))
                MenuRow(stringResource(R.string.school_mail_forward), Icons.AutoMirrored.Filled.Forward, closing(MailRowPick.FORWARD))
                HorizontalDivider()
            }
            MenuRow(readLabel, readToggleIcon(isRead), closing(MailRowPick.READ))
            if (flagLabel != null) MenuRow(flagLabel, Icons.Filled.Flag, closing(MailRowPick.FLAG))
            MenuRow(stringResource(R.string.school_mail_move_to), Icons.AutoMirrored.Filled.DriveFileMove, closing(MailRowPick.MOVE))
            HorizontalDivider()
            MenuRow(stringResource(R.string.school_mail_delete), Icons.Outlined.Delete, closing(MailRowPick.DELETE), MaterialTheme.colorScheme.error)
        }
    }
}

/** What was picked from a held card's sheet, which runs once the sheet has closed. */
private enum class MailRowPick { OPEN, REPLY, REPLY_ALL, FORWARD, READ, FLAG, MOVE, DELETE }

/**
 * [preview] in the room [menu] leaves it, whatever it holds: a height that followed the mail would
 * move the sheet as it loads. In a window too low for both, the two scroll.
 */
@Composable
private fun PreviewOverMenu(preview: @Composable () -> Unit, menu: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val room = maxHeight
        Layout(
            content = {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.padding(horizontal = 16.dp).fillMaxSize().semantics { isTraversalGroup = true },
                    content = preview,
                )
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics { isTraversalGroup = true; traversalIndex = -1f }) { menu() }
            },
            modifier = Modifier.verticalScroll(rememberScrollState()),
        ) { (mail, actions), constraints ->
            val below = actions.measure(Constraints(maxWidth = constraints.maxWidth))
            val height = previewHeight(room, below.height.toDp()).roundToPx()
            val above = mail.measure(Constraints.fixed(constraints.maxWidth, height))
            layout(constraints.maxWidth, above.height + below.height) {
                above.place(0, 0)
                below.place(0, above.height)
            }
        }
    }
}

/** How high the preview is in [room] over a menu [menu] high. */
internal fun previewHeight(room: Dp, menu: Dp): Dp = (room * MOST_SHEET - menu).coerceAtMost(room * MOST_PREVIEW).coerceAtLeast(LeastPreview)

@Composable
private fun MenuRow(label: String, icon: ImageVector, onClick: () -> Unit, color: Color = MaterialTheme.colorScheme.onSurface) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Text(label, style = MaterialTheme.typography.bodyLarge, color = color, modifier = Modifier.padding(start = 16.dp))
    }
}
