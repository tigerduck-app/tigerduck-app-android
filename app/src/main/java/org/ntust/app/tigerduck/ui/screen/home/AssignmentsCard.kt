package org.ntust.app.tigerduck.ui.screen.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.component.Arriving

/** Home's [assignments], one row each; those of [arrived], by their ids, fade in. */
@Composable
internal fun AssignmentsCard(
    assignments: List<Assignment>,
    arrived: Set<String>,
    allCourses: List<Course>,
    ignoredIds: Set<String>,
    courseIgnoredIds: Set<String>,
    actions: HomeAssignmentActions,
) {
    // Resolve the canonical Course for each row's courseNo so the row names the course as the class
    // table does, user renames included (iOS parity). Memoized to avoid rebuilding the map on
    // unrelated state changes.
    val courseByNo = remember(allCourses) { allCourses.associateBy { it.courseNo } }
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        assignments.forEachIndexed { index, assignment ->
            // SwipeableAssignmentRow keeps an Animatable keyed by assignmentId; without `key()` here
            // the parent forEach has no item identity, so removing or ignoring an assignment would
            // rebind the next row to the prior Animatable and leak swipe state.
            key(assignment.assignmentId) {
                Arriving(assignment.assignmentId in arrived) {
                    Column {
                        SwipeableAssignmentRow(
                            assignment = assignment,
                            course = courseByNo[assignment.courseNo],
                            isIgnored = assignment.assignmentId in ignoredIds,
                            isCourseIgnored = assignment.assignmentId in courseIgnoredIds,
                            actions = actions,
                        )
                        if (index < assignments.lastIndex) HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    }
                }
            }
        }
    }
}
