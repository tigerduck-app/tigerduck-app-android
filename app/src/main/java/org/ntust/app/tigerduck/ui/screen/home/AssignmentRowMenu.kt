// What a Home assignment row offers, by its state (tigerduck-app-android#930): its long press's
// menu and its two swipes, and what each of them does.

package org.ntust.app.tigerduck.ui.screen.home

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.ui.component.AssignmentRowState
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodlePage
import org.ntust.app.tigerduck.ui.screen.coursemoodle.openMoodlePage

/** One thing a row's menu or swipe does, with the words and the glyph it shows. */
internal enum class AssignmentRowAction(@param:StringRes val label: Int, val icon: ImageVector) {
    // A circled check, as iOS's checkmark.circle.
    MARK_DONE(R.string.assignment_mark_complete, Icons.Outlined.CheckCircle),
    UNMARK_DONE(R.string.assignment_mark_complete_undo, Icons.AutoMirrored.Filled.Undo),

    // An eye, open to see it again and shut to stop, as iOS's eye and eye.slash.
    IGNORE(R.string.assignment_ignore, Icons.Filled.VisibilityOff),
    UNIGNORE(R.string.assignment_ignore_undo, Icons.Filled.Visibility),
    OPEN_IN_MOODLE(R.string.action_open_in_moodle, Icons.AutoMirrored.Filled.OpenInNew),

    // The class table's glyphs for the same two actions.
    IGNORE_COURSE(R.string.assignment_ignore_course, Icons.Filled.VisibilityOff),
    UNIGNORE_COURSE(R.string.assignment_ignore_course_undo, Icons.Filled.Visibility);

    /** Drawn red: it takes every assignment of the course off the list, and asks first for none of them. */
    val isDestructive: Boolean get() = this == IGNORE_COURSE

    /** The color its swipe shows, as iOS's swipe buttons: green to mark done, gray for every other. */
    val swipeTint: SwipeTint get() = if (this == MARK_DONE) SwipeTint.GREEN else SwipeTint.GRAY
}

/** A swipe's colors: iOS's green and systemGray. */
internal enum class SwipeTint(val color: Color) {
    GREEN(Color(0xFF34C759)),
    GRAY(Color(0xFF8E8E93)),
}

internal object AssignmentRowActions {

    /**
     * The long press's menu for a row in [state], in its groups, as iOS's menuSections: the
     * assignment's own marks, unless Moodle reports it submitted or its whole course is ignored,
     * then opening it in Moodle, where it has a page there ([opensInMoodle]); then, in a group of
     * its own, its course's ignore, by whether the course is ignored ([courseIgnored]), where it
     * may be set from here ([canIgnoreCourse]). A group with nothing in it is left out.
     */
    fun menu(
        state: AssignmentRowState,
        courseIgnored: Boolean,
        opensInMoodle: Boolean,
        canIgnoreCourse: Boolean,
    ): List<List<AssignmentRowAction>> {
        val own = listOfNotNull(markSwipe(state), ignoreSwipe(state), AssignmentRowAction.OPEN_IN_MOODLE.takeIf { opensInMoodle })
        val course = when {
            !canIgnoreCourse -> null
            courseIgnored -> AssignmentRowAction.UNIGNORE_COURSE
            else -> AssignmentRowAction.IGNORE_COURSE
        }
        return listOf(own, listOfNotNull(course)).filter { it.isNotEmpty() }
    }

    /** The right swipe: marks done, or undoes it; none on a row that takes no mark of its own. */
    fun markSwipe(state: AssignmentRowState): AssignmentRowAction? = when {
        !takesOwnMarks(state) -> null
        state == AssignmentRowState.MARKED_DONE -> AssignmentRowAction.UNMARK_DONE
        else -> AssignmentRowAction.MARK_DONE
    }

    /** The left swipe: ignores, or stops ignoring; none on a row that takes no mark of its own. */
    fun ignoreSwipe(state: AssignmentRowState): AssignmentRowAction? = when {
        !takesOwnMarks(state) -> null
        state == AssignmentRowState.IGNORED -> AssignmentRowAction.UNIGNORE
        else -> AssignmentRowAction.IGNORE
    }

    // A submitted assignment cannot be ignored or marked done, and one ignored with its course
    // shows as ignored whatever its own marks say, so only the course's ignore undoes it.
    private fun takesOwnMarks(state: AssignmentRowState): Boolean =
        !state.isSubmitted && state != AssignmentRowState.COURSE_IGNORED
}

/** What a row's actions do, each for the row's assignment: Home's view model's, and the page's. */
internal class HomeAssignmentActions(
    /** A tap: the assignment's page in the app. */
    val open: (Assignment) -> Unit,
    val toggleIgnore: (Assignment) -> Unit,
    val toggleMarkDone: (Assignment) -> Unit,
    val toggleIgnoreCourse: (Assignment) -> Unit,
    /** Whether the row's course may be ignored from Home; see [HomeViewModel.canIgnoreCourse]. */
    val canIgnoreCourse: (Assignment) -> Boolean,
    val openInMoodle: (Assignment) -> Unit,
) {
    fun perform(action: AssignmentRowAction, assignment: Assignment) = when (action) {
        AssignmentRowAction.MARK_DONE, AssignmentRowAction.UNMARK_DONE -> toggleMarkDone(assignment)
        AssignmentRowAction.IGNORE, AssignmentRowAction.UNIGNORE -> toggleIgnore(assignment)
        AssignmentRowAction.OPEN_IN_MOODLE -> openInMoodle(assignment)
        AssignmentRowAction.IGNORE_COURSE, AssignmentRowAction.UNIGNORE_COURSE -> toggleIgnoreCourse(assignment)
    }

    companion object {
        /** Ones that do nothing, for a preview or a test. */
        val NONE = HomeAssignmentActions({}, {}, {}, {}, { false }, {})
    }
}

/** Home's row actions on [viewModel], a tap opening the page through [onOpen]. */
@Composable
internal fun rememberAssignmentActions(viewModel: HomeViewModel, onOpen: (Assignment) -> Unit): HomeAssignmentActions {
    val context = LocalContext.current
    return remember(viewModel, onOpen, context) {
        HomeAssignmentActions(
            open = onOpen,
            toggleIgnore = viewModel::toggleIgnore,
            toggleMarkDone = viewModel::toggleMarkCompleted,
            toggleIgnoreCourse = viewModel::toggleIgnoreCourse,
            canIgnoreCourse = viewModel::canIgnoreCourse,
            openInMoodle = { openAssignmentInMoodle(context, it) },
        )
    }
}

/**
 * "Open in Moodle", as every one opens a page: in the Moodle app where it is installed and the
 * Open Moodle in setting asks for it, else in the TigerDuck browser ([openMoodlePage]).
 */
internal fun openAssignmentInMoodle(context: Context, assignment: Assignment) {
    MoodlePage.pathOf(assignment.moodleUrl)?.let { openMoodlePage(context, it) }
}

/** The long press's menu: [sections] in order, a divider between two, a pick closing it before it acts. */
@Composable
internal fun AssignmentRowMenu(
    expanded: Boolean,
    sections: List<List<AssignmentRowAction>>,
    onDismiss: () -> Unit,
    onPick: (AssignmentRowAction) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        sections.forEachIndexed { index, actions ->
            if (index > 0) HorizontalDivider()
            AssignmentRowMenuItems(actions, onDismiss, onPick)
        }
    }
}

/** [actions] as the menu's items, each in red where it is [AssignmentRowAction.isDestructive]. */
@Composable
private fun AssignmentRowMenuItems(
    actions: List<AssignmentRowAction>,
    onDismiss: () -> Unit,
    onPick: (AssignmentRowAction) -> Unit,
) {
    actions.forEach { action ->
        val tint = if (action.isDestructive) MaterialTheme.colorScheme.error else null
        DropdownMenuItem(
            text = {
                if (tint != null) Text(stringResource(action.label), color = tint)
                else Text(stringResource(action.label))
            },
            leadingIcon = {
                if (tint != null) Icon(action.icon, contentDescription = null, tint = tint)
                else Icon(action.icon, contentDescription = null)
            },
            onClick = {
                onDismiss()
                onPick(action)
            },
        )
    }
}
