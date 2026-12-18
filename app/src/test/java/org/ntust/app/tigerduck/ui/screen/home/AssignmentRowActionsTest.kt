package org.ntust.app.tigerduck.ui.screen.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.ui.component.AssignmentRowState
import org.ntust.app.tigerduck.ui.screen.home.AssignmentRowAction.IGNORE
import org.ntust.app.tigerduck.ui.screen.home.AssignmentRowAction.IGNORE_COURSE
import org.ntust.app.tigerduck.ui.screen.home.AssignmentRowAction.MARK_DONE
import org.ntust.app.tigerduck.ui.screen.home.AssignmentRowAction.OPEN_IN_MOODLE
import org.ntust.app.tigerduck.ui.screen.home.AssignmentRowAction.UNIGNORE
import org.ntust.app.tigerduck.ui.screen.home.AssignmentRowAction.UNIGNORE_COURSE
import org.ntust.app.tigerduck.ui.screen.home.AssignmentRowAction.UNMARK_DONE

/** What a Home row's long press and swipes offer in each state (tigerduck-app-android#930). */
class AssignmentRowActionsTest {

    private fun menu(
        state: AssignmentRowState,
        courseIgnored: Boolean = state == AssignmentRowState.COURSE_IGNORED,
        opensInMoodle: Boolean = true,
        canIgnoreCourse: Boolean = true,
    ) = AssignmentRowActions.menu(state, courseIgnored, opensInMoodle, canIgnoreCourse)

    @Test
    fun `an assignment not done marks done, ignores, opens in Moodle and ignores its course`() {
        for (state in listOf(AssignmentRowState.OPEN, AssignmentRowState.OVERDUE, AssignmentRowState.CLOSED)) {
            assertEquals(listOf(MARK_DONE, IGNORE, OPEN_IN_MOODLE, IGNORE_COURSE), menu(state))
        }
    }

    @Test
    fun `one marked done undoes that, or ignores it instead`() {
        assertEquals(listOf(UNMARK_DONE, IGNORE, OPEN_IN_MOODLE, IGNORE_COURSE), menu(AssignmentRowState.MARKED_DONE))
    }

    @Test
    fun `one ignored marks done instead, or stops ignoring it`() {
        assertEquals(listOf(MARK_DONE, UNIGNORE, OPEN_IN_MOODLE, IGNORE_COURSE), menu(AssignmentRowState.IGNORED))
    }

    @Test
    fun `a submitted one is neither marked done nor ignored`() {
        for (state in listOf(AssignmentRowState.SUBMITTED, AssignmentRowState.SUBMITTED_LATE)) {
            assertEquals(listOf(OPEN_IN_MOODLE, IGNORE_COURSE), menu(state))
        }
    }

    @Test
    fun `a submitted one of an ignored course offers to stop ignoring the course`() {
        assertEquals(listOf(OPEN_IN_MOODLE, UNIGNORE_COURSE), menu(AssignmentRowState.SUBMITTED, courseIgnored = true))
    }

    @Test
    fun `one ignored with its course opens in Moodle or stops ignoring the course`() {
        assertEquals(listOf(OPEN_IN_MOODLE, UNIGNORE_COURSE), menu(AssignmentRowState.COURSE_IGNORED))
    }

    @Test
    fun `without a Moodle page there is nothing to open`() {
        assertEquals(listOf(MARK_DONE, IGNORE, IGNORE_COURSE), menu(AssignmentRowState.OPEN, opensInMoodle = false))
    }

    @Test
    fun `outside the term in session the course is not offered`() {
        assertEquals(listOf(MARK_DONE, IGNORE, OPEN_IN_MOODLE), menu(AssignmentRowState.OPEN, canIgnoreCourse = false))
        assertEquals(listOf(OPEN_IN_MOODLE), menu(AssignmentRowState.COURSE_IGNORED, canIgnoreCourse = false))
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
    fun `the right swipe marks done or undoes it, the left ignores or undoes it`() {
        assertEquals(MARK_DONE, AssignmentRowActions.markSwipe(AssignmentRowState.OPEN))
        assertEquals(MARK_DONE, AssignmentRowActions.markSwipe(AssignmentRowState.IGNORED))
        assertEquals(UNMARK_DONE, AssignmentRowActions.markSwipe(AssignmentRowState.MARKED_DONE))
        assertEquals(IGNORE, AssignmentRowActions.ignoreSwipe(AssignmentRowState.OVERDUE))
        assertEquals(IGNORE, AssignmentRowActions.ignoreSwipe(AssignmentRowState.MARKED_DONE))
        assertEquals(UNIGNORE, AssignmentRowActions.ignoreSwipe(AssignmentRowState.IGNORED))
    }

    @Test
    fun `a submitted row and one ignored with its course take no swipe`() {
        for (state in listOf(AssignmentRowState.SUBMITTED, AssignmentRowState.SUBMITTED_LATE, AssignmentRowState.COURSE_IGNORED)) {
            assertEquals(null, AssignmentRowActions.markSwipe(state))
            assertEquals(null, AssignmentRowActions.ignoreSwipe(state))
        }
    }
}
