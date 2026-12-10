package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.network.decodeHtmlEntities
import org.ntust.app.tigerduck.penpal.PenPalAssignment
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableViewModel
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleRoutes
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A pen pal's assignment's page, which the course sheet opens over the class table (coursePages). */
object PenPalAssignmentRoutes {
    const val ARG_PERSON_ID = "personId"
    const val ARG_SEMESTER = "semester"
    const val ARG_COURSE_NO = "courseNo"
    const val ARG_ASSIGNMENT_ID = "assignmentId"
    const val ASSIGNMENT = "penPalAssignment/{$ARG_PERSON_ID}/{$ARG_SEMESTER}/{$ARG_COURSE_NO}/{$ARG_ASSIGNMENT_ID}"

    /**
     * Assignment [assignmentId] as listed under [courseNo] in [semester], which its page finds it by.
     * [personId] is the pairing's, a UUID, and a term and a course number are letters and digits:
     * a path carries each as it is.
     */
    fun assignment(personId: String, semester: String, courseNo: String, assignmentId: Long): String =
        "penPalAssignment/$personId/$semester/$courseNo/$assignmentId"

    /**
     * The page a row of the course sheet opens: a pen pal's assignment's own here, never Moodle's,
     * and nothing with no one's class table shown ([personId] null), an id that names none or no
     * term; the user's own assignment its Moodle page, `courseId` 0 for one whose course the cache
     * does not name.
     */
    fun forRow(listed: Assignment, personId: String?, moodleCourseId: Int?): String? {
        val penPalId = ShownPenPalAssignments.idOf(listed)
            ?: return MoodleRoutes.assignment(moodleCourseId ?: 0, listed.assignmentId)
        val id = penPalId.toLongOrNull() ?: return null
        val semester = listed.semester ?: return null
        return personId?.let { assignment(it, semester, listed.courseNo, id) }
    }
}

/**
 * Assignment [assignmentId] of the pen pal [personId], listed under [courseNo] in [semester], of
 * those the class table shows ([ClassTableViewModel.penPalAssignments]): the viewer is not in the
 * course on Moodle, so its description is all there is to show, and nothing here opens Moodle. The
 * page closes itself once the pen pal no longer lists it there (iOS SharedAssignmentView).
 */
@Composable
fun PenPalAssignmentScreen(
    personId: String,
    semester: String,
    courseNo: String,
    assignmentId: Long,
    onBack: () -> Unit,
    assignments: StateFlow<ShownPenPalAssignments>,
) {
    val shown by assignments.collectAsStateWithLifecycle()
    PenPalAssignmentPage(shown.find(personId, assignmentId, courseNo, semester), onBack)
}

/**
 * The page of [assignment]: its title, when it is due, and its description as the text it is,
 * which can be selected. Null once it is no longer listed, which closes the page.
 */
@Composable
internal fun PenPalAssignmentPage(assignment: PenPalAssignment?, onBack: () -> Unit) {
    if (assignment == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    PageScaffold(title = "", onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(
                text = assignment.title.decodeHtmlEntities(),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            assignment.dueAt?.let { due ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.assignment_detail_due),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = penPalDueText(due),
                        style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (assignment.description.isNotBlank()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SelectionContainer {
                    Text(
                        text = assignment.description,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

/** When it is due, as the iPhone writes it (`absoluteTimeString`): `M/d HH:mm`, with the seconds when there are any, in Taipei time. */
internal fun penPalDueText(due: Instant): String {
    val pattern = if (due.atZone(AppConstants.TAIPEI_ZONE).second == 0) "M/d HH:mm" else "M/d HH:mm:ss"
    return DateTimeFormatter.ofPattern(pattern, Locale.ROOT).withZone(AppConstants.TAIPEI_ZONE).format(due)
}
