package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.DateText
import org.ntust.app.tigerduck.ui.component.NO_DUE_DATE
import org.ntust.app.tigerduck.ui.component.SkippedByTalkBack
import org.ntust.app.tigerduck.ui.component.SpokenDates
import org.ntust.app.tigerduck.ui.component.TigerDuckListItem
import org.ntust.app.tigerduck.ui.component.rememberAppClockVersion
import org.ntust.app.tigerduck.ui.component.spokenAs
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/** An outstanding assignment: its title and due time, a dash TalkBack skips without one, opening its page. */
@Composable
internal fun CourseDetailAssignmentRow(assignment: Assignment, onClick: () -> Unit) {
    val dueDate = assignment.studentDueDate
    // Read again as the clock moves: a sheet open across a new year has its dates' years change.
    val clockVersion by rememberAppClockVersion()
    val now = remember(clockVersion) { AppClock.instant() }
    val due = dueDate?.let { DateText.dateTime(it.toInstant(), now) }
    val spokenDue = dueDate?.let { SpokenDates.dateTime(it.toInstant(), now, LocalConfiguration.current.locales[0]) }
    TigerDuckListItem(
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
        leadingContent = {
            Icon(Icons.Outlined.Description, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        },
        headlineContent = { Text(assignment.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            SkippedByTalkBack(hidden = due == null) {
                Text(
                    text = stringResource(R.string.course_detail_due_prefix, due ?: NO_DUE_DATE),
                    modifier = spokenDue?.let { Modifier.spokenAs(stringResource(R.string.course_detail_due_prefix, it)) } ?: Modifier,
                    color = if (assignment.isOverdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        trailingContent = {
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.DISABLED),
            )
        },
    )
}
