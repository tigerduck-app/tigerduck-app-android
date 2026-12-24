package org.ntust.app.tigerduck.ui.screen.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.ui.component.AssignmentRowState
import org.ntust.app.tigerduck.ui.screen.home.AssignmentRowAction.IGNORE
import org.ntust.app.tigerduck.ui.screen.home.AssignmentRowAction.IGNORE_COURSE
import org.ntust.app.tigerduck.ui.screen.home.AssignmentRowAction.OPEN_IN_MOODLE
import org.ntust.app.tigerduck.ui.screen.home.AssignmentRowAction.UNIGNORE
import org.ntust.app.tigerduck.ui.screen.home.AssignmentRowAction.UNIGNORE_COURSE

/** What a Home row's long press and swipes offer in each state (tigerduck-app-android#930). */
class AssignmentRowActionsTest {

    private fun menu(
        state: AssignmentRowState,
        courseIgnored: Boolean = state == AssignmentRowState.COURSE_IGNORED,
        opensInMoodle: Boolean = true,
        canIgnoreCourse: Boolean = true,
    ) = AssignmentRowActions.menu(state, courseIgnored, opensInMoodle, canIgnoreCourse)

    // The menu's groups, as iOS's menuSections: the row's own actions and Moodle, then, under a
    // divider, the course's ignore.

    @Test
    fun `an assignment not submitted ignores, opens in Moodle and ignores its course`() {
        for (state in listOf(AssignmentRowState.OPEN, AssignmentRowState.OVERDUE, AssignmentRowState.CLOSED)) {
            assertEquals(listOf(listOf(IGNORE, OPEN_IN_MOODLE), listOf(IGNORE_COURSE)), menu(state))
        }
    }

    @Test
    fun `one ignored stops ignoring it`() {
        assertEquals(
            listOf(listOf(UNIGNORE, OPEN_IN_MOODLE), listOf(IGNORE_COURSE)),
            menu(AssignmentRowState.IGNORED),
        )
    }

    @Test
    fun `a submitted one is not ignored`() {
        for (state in listOf(AssignmentRowState.SUBMITTED, AssignmentRowState.SUBMITTED_LATE)) {
            assertEquals(listOf(listOf(OPEN_IN_MOODLE), listOf(IGNORE_COURSE)), menu(state))
        }
    }

    @Test
    fun `a submitted one of an ignored course offers to stop ignoring the course`() {
        assertEquals(
            listOf(listOf(OPEN_IN_MOODLE), listOf(UNIGNORE_COURSE)),
            menu(AssignmentRowState.SUBMITTED, courseIgnored = true),
        )
    }

    @Test
    fun `one ignored with its course opens in Moodle or stops ignoring the course`() {
        assertEquals(listOf(listOf(OPEN_IN_MOODLE), listOf(UNIGNORE_COURSE)), menu(AssignmentRowState.COURSE_IGNORED))
    }

    @Test
    fun `without a Moodle page there is nothing to open`() {
        assertEquals(listOf(listOf(IGNORE), listOf(IGNORE_COURSE)), menu(AssignmentRowState.OPEN, opensInMoodle = false))
        assertEquals(
            "a group left empty is no group",
            listOf(listOf(IGNORE_COURSE)),
            menu(AssignmentRowState.SUBMITTED, opensInMoodle = false),
        )
    }

    @Test
    fun `outside the term in session the course is not offered`() {
        assertEquals(listOf(listOf(IGNORE, OPEN_IN_MOODLE)), menu(AssignmentRowState.OPEN, canIgnoreCourse = false))
        assertEquals(listOf(listOf(OPEN_IN_MOODLE)), menu(AssignmentRowState.COURSE_IGNORED, canIgnoreCourse = false))
    }

    @Test
    fun `undoing an ignore shows an open eye, as ignoring shows a shut one`() {
        assertEquals(Icons.Filled.Visibility, UNIGNORE.icon)
        assertEquals(Icons.Filled.VisibilityOff, IGNORE.icon)
        assertEquals(Icons.Filled.Visibility, UNIGNORE_COURSE.icon)
    }

    @Test
    fun `only ignoring a whole course is red`() {
        assertEquals(listOf(IGNORE_COURSE), AssignmentRowAction.entries.filter { it.isDestructive })
    }

    @Test
    fun `the left swipe ignores or undoes it`() {
        assertEquals(IGNORE, AssignmentRowActions.ignoreSwipe(AssignmentRowState.OVERDUE))
        assertEquals(UNIGNORE, AssignmentRowActions.ignoreSwipe(AssignmentRowState.IGNORED))
    }

    @Test
    fun `a submitted row and one ignored with its course take no swipe`() {
        for (state in listOf(AssignmentRowState.SUBMITTED, AssignmentRowState.SUBMITTED_LATE, AssignmentRowState.COURSE_IGNORED)) {
            assertEquals(null, AssignmentRowActions.ignoreSwipe(state))
        }
    }
}
