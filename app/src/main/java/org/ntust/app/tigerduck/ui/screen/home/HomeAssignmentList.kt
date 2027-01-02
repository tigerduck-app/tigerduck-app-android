// The assignments section of Home — filter tabs, empty state, and the
// swipeable row with its done/ignore actions. Pulled out because it is
// the one part of Home with its own gesture and filter state.

package org.ntust.app.tigerduck.ui.screen.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonColors
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.AssignmentFilter
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.ui.component.AssignmentItem
import org.ntust.app.tigerduck.ui.component.AssignmentRowState
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.RowSwipe
import org.ntust.app.tigerduck.ui.component.SwipeableRow
import org.ntust.app.tigerduck.ui.navigation.icon
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodlePage
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssignmentFilterTabs(
    selected: AssignmentFilter,
    enabled: Boolean,
    showIgnoredTab: Boolean,
    onSelect: (AssignmentFilter) -> Unit,
) {
    // Hide 已忽略 when the user has nothing ignored — unless they're already
    // on that tab, so clearing the last item doesn't yank the section out
    // from under them mid-interaction.
    val options = if (showIgnoredTab) AssignmentFilter.entries
    else AssignmentFilter.entries.filter { it != AssignmentFilter.IGNORED }
    val segmentColors = tigerDuckSegmentedButtonColors()
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = enabled && option == selected,
                onClick = { onSelect(option) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                colors = segmentColors,
            ) {
                Text(
                    stringResource(option.displayNameRes),
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}
@Composable
private fun tigerDuckSegmentedButtonColors(): SegmentedButtonColors {
    val primary = MaterialTheme.colorScheme.primary
    // Blend toward white in dark mode so the tint reads as a *lighter* pastel
    // accent. A raw primary tint composites darker than the dark card surface.
    val activeContainer = if (TigerDuckTheme.isDarkMode) {
        lerp(primary, Color.White, 0.7f).copy(alpha = 0.22f)
    } else {
        primary.copy(alpha = 0.08f)
    }
    return SegmentedButtonDefaults.colors(
        activeContainerColor = activeContainer,
        activeContentColor = primary,
        activeBorderColor = primary,
    )
}
@Composable
internal fun AssignmentsEmptyState(
    isLoggedIn: Boolean,
    isLoading: Boolean,
    filter: AssignmentFilter,
    onOpenSignInSettings: () -> Unit = {},
) {
    if (!isLoggedIn) {
        EmptyStateView(
            icon = Icons.Filled.Lock,
            title = stringResource(R.string.common_not_signed_in),
            message = stringResource(R.string.common_sign_in_required_feature),
            actionLabel = stringResource(R.string.onboarding_sign_in_button),
            onAction = onOpenSignInSettings,
        )
        return
    }
    if (isLoading) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.dp,
            )
        }
        return
    }
    when (filter) {
        AssignmentFilter.INCOMPLETE -> EmptyStateView(
            icon = Icons.Filled.CheckCircle,
            title = stringResource(R.string.home_assignments_all_good),
            message = stringResource(R.string.home_assignments_none),
        )

        AssignmentFilter.ALL -> EmptyStateView(
            icon = Icons.Filled.Inbox,
            title = stringResource(R.string.home_assignments_none_now),
            message = "",
        )

        AssignmentFilter.IGNORED -> EmptyStateView(
            icon = Icons.Filled.VisibilityOff,
            title = stringResource(R.string.home_assignments_no_ignored),
            message = stringResource(R.string.home_assignments_ignore_hint),
        )
    }
}
/**
 * Assignment row with a long-press menu and a left swipe, both offered by its state
 * ([AssignmentRowActions], tigerduck-app-android#930). The swipe toggles ignore, half way across
 * ([SwipeableRow]): a gray eye, shut while not yet ignored, open once it is. The row does not move
 * to the right, where nothing waits.
 *
 * A submitted row, and one ignored with its course, take no swipe: neither takes an ignore of its
 * own. [isIgnored] is the assignment's own mark, [isCourseIgnored] its course's ignore.
 */
@Composable
internal fun SwipeableAssignmentRow(
    assignment: Assignment,
    course: Course?,
    isIgnored: Boolean,
    isCourseIgnored: Boolean,
    actions: HomeAssignmentActions,
) {
    val latestActions by rememberUpdatedState(actions)
    val latestAssignment by rememberUpdatedState(assignment)
    // Only whether it is submitted or ignored counts here, which the time does not change.
    val state = remember(assignment, isIgnored, isCourseIgnored) {
        AssignmentRowState.of(assignment, isIgnored, isCourseIgnored, Date(AppClock.nowMillis()))
    }
    val ignoreAction = AssignmentRowActions.ignoreSwipe(state)
    val menu = AssignmentRowActions.menu(
        state = state,
        courseIgnored = isCourseIgnored,
        opensInMoodle = MoodlePage.pathOf(assignment.moodleUrl) != null,
        canIgnoreCourse = actions.canIgnoreCourse(assignment),
    )
    var menuOpen by remember { mutableStateOf(false) }
    // The swipe is a drag, and the menu a long press, TalkBack, Switch Access
    // and a keyboard cannot perform, so the menu's actions, the swipe's among
    // them, are offered as accessibility actions in the menu's order, as iOS
    // offers VoiceOver its menu's rows.
    val menuLabels = menu.flatten().map { it to stringResource(it.label) }
    val menuActions = remember(menuLabels) {
        menuLabels.map { (action, label) ->
            CustomAccessibilityAction(label) { latestActions.perform(action, latestAssignment); true }
        }
    }

    SwipeableRow(
        key = assignment.assignmentId,
        leading = null,
        trailing = ignoreAction?.let { RowSwipe(it.icon, stringResource(it.label), SWIPE_TINT) { latestActions.perform(it, latestAssignment) } },
        enabled = ignoreAction != null,
    ) {
        // Opaque, over the icon. Surface color matches the parent Card so no seam is visible at rest.
        Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
            AssignmentItem(
                assignment = assignment,
                // On the row's own clickable node, so the actions belong to
                // the single element TalkBack focuses.
                modifier = Modifier.semantics { customActions = menuActions },
                course = course,
                isIgnored = isIgnored, isCourseIgnored = isCourseIgnored,
                isGraded = LocalHomeGrades.current.isGraded(assignment), shownGrade = LocalHomeGrades.current.shownGrade(assignment),
                onClick = { latestActions.open(latestAssignment) },
                onLongClick = { menuOpen = true },
            )
        }
        AssignmentRowMenu(
            expanded = menuOpen,
            sections = menu,
            onDismiss = { menuOpen = false },
            onPick = { latestActions.perform(it, latestAssignment) },
        )
    }
}

/** The swipe's color, as iOS's: systemGray. */
private val SWIPE_TINT = Color(0xFF8E8E93)
