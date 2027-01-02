package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Comment
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Numbers
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleGrades
import org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem
import org.ntust.app.tigerduck.ui.component.spokenGrade
import org.ntust.app.tigerduck.ui.navigation.tabLongPress
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/**
 * An item of the gradebook: its kind's icon, its name, and its grade over the most it could be, or
 * a dash while there is none. An assignment's opens its page, and its feedback here has a button of
 * its own ([FeedbackButton]); another with feedback shows it under the row; the rest cannot be
 * tapped. Long-pressed, an item an activity gives opens that activity in Moodle.
 */
@Composable
internal fun GradeRow(
    item: MoodleGradeItem,
    /** Opens the item's assignment; null for an item that is none the app knows. */
    onOpen: (() -> Unit)?,
    expanded: Boolean,
    onToggle: () -> Unit,
    browserPreference: String,
) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val activity = MoodleGrades.activityPath(item)
    val hasFeedback = item.shownFeedback.isNotEmpty()
    val showsFeedback = onOpen == null && hasFeedback
    val openInMoodle = stringResource(R.string.action_open_in_moodle)
    val spoken = spokenGrade(item).ifEmpty { stringResource(R.string.course_moodle_grade_pending) }
    val state = if (!showsFeedback) spoken else {
        "$spoken, " + stringResource(if (expanded) R.string.course_moodle_grade_expanded else R.string.course_moodle_grade_collapsed)
    }
    Box {
        Column {
            GradeSummary(
                item = item,
                opens = onOpen != null,
                modifier = Modifier
                    .presses(
                        onTap = onOpen ?: onToggle.takeIf { showsFeedback },
                        holdLabel = openInMoodle,
                        onHold = if (activity != null) ({ menu = true }) else null,
                    )
                    .clearAndSetSemantics {
                        contentDescription = item.name
                        stateDescription = state
                    },
            )
            if (onOpen != null && hasFeedback) FeedbackButton(expanded, onToggle)
            AnimatedVisibility(
                visible = expanded && hasFeedback,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                MoodleMarkdown(
                    markdown = item.shownFeedback,
                    browserPreference = browserPreference,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 56.dp, end = 16.dp, bottom = 12.dp),
                    compact = true,
                )
            }
        }
        if (activity != null) {
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(openInMoodle) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                    onClick = {
                        menu = false
                        openMoodlePage(context, activity)
                    },
                )
            }
        }
    }
}

/** [onTap] as a button's; a row with [onHold] alone is none, and a screen reader offers only the hold, labeled [holdLabel]. */
@Composable
private fun Modifier.presses(onTap: (() -> Unit)?, holdLabel: String, onHold: (() -> Unit)?): Modifier = when {
    onTap != null -> combinedClickable(
        role = Role.Button,
        onLongClickLabel = holdLabel.takeIf { onHold != null },
        onLongClick = onHold,
        onClick = onTap,
    )
    onHold != null -> tabLongPress(holdLabel, onHold)
    else -> this
}

/**
 * Shows or hides the gradebook's feedback to an assignment, whose row opens its page: the page has
 * only the submission's own, and nothing before it was first opened with a connection.
 */
@Composable
private fun FeedbackButton(expanded: Boolean, onToggle: () -> Unit) {
    val secondary = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)
    val state = stringResource(if (expanded) R.string.course_moodle_grade_expanded else R.string.course_moodle_grade_collapsed)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = state }
            .heightIn(min = 48.dp)
            .padding(start = 56.dp, end = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.AutoMirrored.Outlined.Comment, contentDescription = null, tint = secondary, modifier = Modifier.size(16.dp))
        Text(stringResource(R.string.assignment_detail_feedback), style = MaterialTheme.typography.labelLarge, color = secondary)
        Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null, tint = secondary)
    }
}

/** The arrow of a row that opens its assignment. */
internal const val GRADE_OPENS_TAG = "grade_opens"

/** The row itself; [opens] draws the chevron of one that leads to its assignment. */
@Composable
private fun GradeSummary(item: MoodleGradeItem, opens: Boolean, modifier: Modifier) {
    val secondary = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)
    val grade = MoodleGrades.shownGrade(item)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = gradeIcon(item),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
        Box(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.shownFeedback.isNotEmpty() && !opens) {
                Icon(
                    Icons.AutoMirrored.Outlined.Comment,
                    contentDescription = null,
                    tint = secondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Box(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = grade ?: "—",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (grade == null) secondary else MaterialTheme.colorScheme.onSurface,
            )
            MoodleGrades.maxText(item)?.let {
                Text(text = "/ $it", style = MaterialTheme.typography.labelMedium, color = secondary)
            }
        }
        if (opens) {
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.DISABLED),
                modifier = Modifier.padding(start = 8.dp).testTag(GRADE_OPENS_TAG),
            )
        }
    }
}

private fun gradeIcon(item: MoodleGradeItem): ImageVector = when (item.module) {
    "assign" -> Icons.Outlined.Description
    "quiz" -> Icons.Outlined.Checklist
    else -> Icons.Outlined.Numbers
}
