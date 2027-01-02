package org.ntust.app.tigerduck.ui.screen.mail

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme

/** The iPhone's orange: the External badge, and the flag mark its list tints Flag with (`MailListRows.swift`). */
internal val MailOrange = Color(0xFFFF9500)

/**
 * [MailOrange] for small text, which reads at 2:1 itself: a darker one in the light theme and a
 * lighter one in the dark, each at least 4.5:1 on a card, a dialog and the External badge.
 */
internal fun mailWarningText(dark: Boolean): Color = if (dark) Color(0xFFFFCC80) else Color(0xFF8F4A00)

/** The badge of a mail from outside the school, on its card and in its header. */
@Composable
internal fun ExternalBadge() {
    Surface(shape = RoundedCornerShape(50), color = MailOrange.copy(alpha = 0.18f)) {
        Text(
            stringResource(R.string.school_mail_external_badge),
            style = MaterialTheme.typography.labelSmall,
            color = mailWarningText(TigerDuckTheme.isDarkMode),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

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

/** One action of a mail's menu: every one has an icon, so their titles line up. */
@Composable
internal fun MailMenuItem(label: String, icon: ImageVector, onClick: () -> Unit, enabled: Boolean = true) = DropdownMenuItem(
    text = { Text(label) },
    leadingIcon = { Icon(icon, contentDescription = null) },
    onClick = onClick,
    enabled = enabled,
)

/**
 * Red, icon and all, like deleting a course from the class table (ClassTableCourseCell) -- the one
 * entry of a mail's menu that loses mail should read as destructive before it is tapped, not only
 * once the confirmation dialog is up.
 */
@Composable
internal fun MailDeleteItem(onClick: () -> Unit) {
    val red = MaterialTheme.colorScheme.error
    DropdownMenuItem(
        text = { Text(stringResource(R.string.school_mail_delete), color = red) },
        leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = red) },
        onClick = onClick,
    )
}
