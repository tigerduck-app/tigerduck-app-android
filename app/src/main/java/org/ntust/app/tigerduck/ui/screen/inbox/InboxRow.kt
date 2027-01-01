package org.ntust.app.tigerduck.ui.screen.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.inbox.InboxContent
import org.ntust.app.tigerduck.inbox.InboxItem
import org.ntust.app.tigerduck.inbox.nameRes
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.DateText
import org.ntust.app.tigerduck.ui.component.RowSwipe
import org.ntust.app.tigerduck.ui.component.SpokenDates
import org.ntust.app.tigerduck.ui.component.SwipeableRow
import org.ntust.app.tigerduck.ui.component.readToggleIcon
import org.ntust.app.tigerduck.ui.component.spokenAs
import java.time.Instant

/** An item's card: a tap opens it, and a swipe to the right turns it read or unread, as the bulletins' do. */
@Composable
internal fun InboxRow(item: InboxItem, courseName: String?, onOpen: () -> Unit, onToggleRead: () -> Unit, modifier: Modifier = Modifier) {
    val toggle by rememberUpdatedState(onToggleRead)
    val label = stringResource(if (item.isRead) R.string.inbox_mark_as_unread_action else R.string.inbox_mark_as_read_action)
    val actions = remember(label) { listOf(CustomAccessibilityAction(label) { toggle(); true }) }
    SwipeableRow(
        key = item.key,
        leading = RowSwipe(readToggleIcon(isRead = item.isRead), label, RowSwipe.ReadTint) { toggle() },
        trailing = null,
        modifier = modifier,
    ) {
        Surface(
            onClick = onOpen,
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth().semantics { customActions = actions },
        ) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KindIcon(item.content)
                InboxText(item, courseName)
            }
        }
    }
}

@Composable
private fun InboxText(item: InboxItem, courseName: String?) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                item.content.sentence?.let { stringResource(it, item.title) } ?: item.title,
                Modifier.weight(1f).alignByBaseline(),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = if (item.isRead) FontWeight.Normal else FontWeight.SemiBold),
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val at = Instant.ofEpochMilli(item.atMs)
            Text(
                DateText.listDate(at, AppClock.instant()),
                Modifier.alignByBaseline().spokenAs(SpokenDates.listDate(at, AppClock.instant(), LocalConfiguration.current.locales[0])),
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                listOfNotNull(item.content.nameRes?.let { stringResource(it) }, courseName, item.detail).filter { it.isNotEmpty() }.joinToString(" · "),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!item.isRead) {
                val unread = stringResource(R.string.inbox_unread_label)
                Box(Modifier.size(9.dp).background(colors.error, CircleShape).semantics { contentDescription = unread })
            }
        }
    }
}

@Composable
private fun KindIcon(content: InboxContent) {
    val (icon, tint) = content.mark
    Box(Modifier.size(36.dp).background(tint.copy(alpha = 0.15f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, Modifier.size(18.dp), tint = tint)
    }
}

/** What news of a pen pal says, around the other student's name. */
private val InboxContent.sentence: Int?
    get() = when (this) {
        is InboxContent.PenPalRequest -> R.string.notification_pen_pal_request
        is InboxContent.PenPalPaired -> R.string.notification_pen_pal_paired
        else -> null
    }

/** The iPhone's tints for the kinds. */
private val InboxContent.mark: Pair<ImageVector, Color>
    get() = when (this) {
        is InboxContent.Announcement -> Icons.Filled.Campaign to Color(0xFF007AFF)
        is InboxContent.NewAssignment -> Icons.AutoMirrored.Filled.MenuBook to Color(0xFFFF9500)
        is InboxContent.Graded -> Icons.Filled.Verified to Color(0xFF34C759)
        is InboxContent.TermGrade -> Icons.Filled.School to Color(0xFFAF52DE)
        is InboxContent.PenPalRequest -> Icons.Filled.PersonAdd to Color(0xFF32ADE6)
        is InboxContent.PenPalPaired -> Icons.Filled.People to Color(0xFF32ADE6)
    }
