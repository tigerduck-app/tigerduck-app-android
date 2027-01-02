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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Comment
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Numbers
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleAssignmentEntry
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.data.moodle.MoodleGrades
import org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem
import org.ntust.app.tigerduck.ui.component.spokenGrade
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/**
 * A course's grades on Moodle for the signed-in student: the course total, then each item in the
 * gradebook's order, graded yet or not. An assignment opens its page, another item with feedback
 * opens in place to show it, and a long press opens the item's activity in Moodle.
 */
@Composable
fun MoodleGradesScreen(
    browserPreference: String,
    onBack: () -> Unit,
    onOpenRoute: (String) -> Unit,
    viewModel: MoodleCourseViewModel = hiltViewModel(),
) {
    val store by viewModel.store.collectAsStateWithLifecycle()
    MoodleSignedOutEffect(viewModel, onBack)
    val assignments by viewModel.assignments.collectAsStateWithLifecycle()
    val courseId = store?.courseId
    val entries by remember(assignments, courseId) {
        courseId?.let { assignments?.entries(it) } ?: flowOf(emptyList())
    }.collectAsStateWithLifecycle(emptyList())
    MoodleGradesPage(store, browserPreference, onBack, entries) { entry ->
        courseId?.let { onOpenRoute(MoodleRoutes.assignment(it, entry.assignmentId)) }
    }
}

/** The page of [store]'s grades, its bar included; null while the course's store is on its way. */
@Composable
internal fun MoodleGradesPage(
    store: MoodleCourseStore?,
    browserPreference: String,
    onBack: () -> Unit,
    entries: List<MoodleAssignmentEntry> = emptyList(),
    onOpen: (MoodleAssignmentEntry) -> Unit = {},
) {
    MoodleListScaffold(
        title = stringResource(R.string.course_detail_moodle_grades_label),
        onBack = onBack,
        moodlePath = store?.let { MoodlePage.gradeReport(it.courseId) },
        load = moodleLoad(store?.grades),
        refresh = { store?.refreshGrades() },
        showsGradeScale = true,
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (store == null) MoodleFirstLoad(null, {}) else GradesList(store, browserPreference, entries, onOpen)
        }
    }
}

@Composable
internal fun GradesList(
    store: MoodleCourseStore,
    browserPreference: String,
    /** The course's assignments, which an item of theirs opens. */
    entries: List<MoodleAssignmentEntry> = emptyList(),
    onOpen: (MoodleAssignmentEntry) -> Unit = {},
) {
    val state by store.grades.state.collectAsStateWithLifecycle()
    MoodleAutoRefresh(store, store.grades.ttlMs, store::awaitCache, { store.grades.state.value.fetchedAtMs }) {
        store.refreshGrades()
    }
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable { mutableStateOf(setOf<Int>()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val grades = state.value
        if (grades == null) {
            item {
                MoodleFirstLoad(
                    failure = if (state.isRefreshing) null else state.failure,
                    onRetry = { scope.launch { store.refreshGrades() } },
                )
            }
        } else {
            state.failureBesideCopy?.let { failure ->
                item(key = "failure") { MoodleRefreshFailure(failure, onRetry = { scope.launch { store.refreshGrades() } }) }
            }
            val total = MoodleGrades.total(grades)
            val items = MoodleGrades.listed(grades)
            total?.let { item(key = "total") { GradeTotalCard(it) } }
            if (total == null && items.isEmpty()) {
                item(key = "empty") {
                    EmptyStateView(Icons.Outlined.BarChart, stringResource(R.string.course_moodle_grades_empty), message = null)
                }
            }
            if (items.isNotEmpty()) {
                item(key = "items") {
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                        Column {
                            items.forEachIndexed { index, gradeItem ->
                                if (index > 0) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 56.dp),
                                        color = cardDividerColor(),
                                    )
                                }
                                GradeRow(
                                    item = gradeItem,
                                    onOpen = assignmentOf(gradeItem, entries)?.let { entry -> { onOpen(entry) } },
                                    expanded = gradeItem.id in expanded,
                                    onToggle = {
                                        expanded = if (gradeItem.id in expanded) expanded - gradeItem.id else expanded + gradeItem.id
                                    },
                                    browserPreference = browserPreference,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The course total, styled as the course detail's classroom and time cards. */
@Composable
private fun GradeTotalCard(total: MoodleGradeItem) {
    val label = stringResource(R.string.score_credit_total)
    val spoken = spokenGrade(total)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = label
                stateDescription = spoken
            },
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = MoodleGrades.shownGrade(total).orEmpty(),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                MoodleGrades.maxText(total)?.let {
                    Text(
                        text = "/ $it",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
                    )
                }
            }
        }
    }
}

/**
 * An item of the gradebook: its kind's icon, its name, and its grade over the most it could be, or
 * a dash while there is none. An assignment's opens its page, and its feedback here has a button of
 * its own ([FeedbackButton]); another with feedback shows it under the row; the rest cannot be
 * tapped. Long-pressed, an item an activity gives opens that activity in Moodle.
 */
@Composable
private fun GradeRow(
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
                    .combinedClickable(
                        enabled = onOpen != null || showsFeedback || activity != null,
                        role = Role.Button,
                        onClickLabel = null,
                        onLongClickLabel = if (activity != null) openInMoodle else null,
                        onLongClick = if (activity != null) ({ menu = true }) else null,
                        onClick = { if (onOpen != null) onOpen() else if (showsFeedback) onToggle() },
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
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

/** The assignment among [entries] whose own grade [item] is, as an outcome it is also judged by is not. */
private fun assignmentOf(item: MoodleGradeItem, entries: List<MoodleAssignmentEntry>): MoodleAssignmentEntry? =
    if (item.isAssignmentGrade && item.cmid != null) entries.firstOrNull { it.record.cmid == item.cmid } else null

private fun gradeIcon(item: MoodleGradeItem): ImageVector = when (item.module) {
    "assign" -> Icons.Outlined.Description
    "quiz" -> Icons.Outlined.Checklist
    else -> Icons.Outlined.Numbers
}
