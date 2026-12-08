package org.ntust.app.tigerduck.ui.screen.mail

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.model.MailSummary

/** The iPhone's orange: the External badge, and the flag mark its list tints Flag with (`MailListRows.swift`). */
internal val MailOrange = Color(0xFFFF9500)

/**
 * The marks between a card's sender and its date, as the iPhone's row draws them: a filled flag for
 * a flagged mail (#860), then a paperclip for one with attachments. Each labelled: nothing else on
 * the card says either.
 */
@Composable
internal fun MailCardMarks(message: MailSummary) {
    if (message.flags.flagged) CardMark(Icons.Filled.Flag, R.string.school_mail_flagged, MailOrange)
    if (message.hasAttachments) CardMark(Icons.Filled.AttachFile, R.string.school_mail_attachments, MaterialTheme.colorScheme.outline)
}

@Composable
private fun CardMark(icon: ImageVector, @StringRes label: Int, tint: Color) {
    Icon(icon, contentDescription = stringResource(label), tint = tint, modifier = Modifier.size(14.dp))
    Spacer(Modifier.width(4.dp))
}

/**
 * A card's long press: the actions of the mail's own ⋮, in the order of the iPhone's More sheet --
 * read, flag, move, then delete apart, in red. [flagLabel], Flag or Unflag, is null where the mail's
 * folder keeps no `\Flagged` (#860), which leaves the item out. Each item closes the menu first.
 */
@Composable
internal fun MailRowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    readLabel: String,
    onToggleRead: () -> Unit,
    flagLabel: String?,
    onToggleFlag: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, shape = RoundedCornerShape(12.dp)) {
        val closing = { action: () -> Unit -> { onDismiss(); action() } }
        DropdownMenuItem(text = { Text(readLabel) }, onClick = closing(onToggleRead))
        if (flagLabel != null) DropdownMenuItem(text = { Text(flagLabel) }, onClick = closing(onToggleFlag))
        DropdownMenuItem(text = { Text(stringResource(R.string.school_mail_move_to)) }, onClick = closing(onMove))
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text(stringResource(R.string.school_mail_delete), color = MaterialTheme.colorScheme.error) },
            onClick = closing(onDelete),
        )
    }
}
