// The sheet a course on the score page opens (#1055): the score page's own facts about it, then its
// Moodle rows, as the class table's course sheet has them and for a past term too. It is that same
// sheet (CourseDetailSheetOver), so a Moodle page slides in over it and back off it. As iOS's
// ScoreCourseDetailSheet (tigerduck-app#1364).

package org.ntust.app.tigerduck.ui.screen.score

import androidx.compose.foundation.ScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.ui.screen.classtable.CourseSheetColumn
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleCourseSection
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleCourseViewModel

/**
 * The course tapped on the score page, while its sheet is up. Held at the activity, so it outlives a
 * change of dark mode as the sheet does, but not the sign-in whose grades it shows.
 */
@HiltViewModel
internal class ScoreCourseSheet @Inject constructor(sessions: AccountSessions) : ViewModel() {
    /** [viewModel] is the score page's, which stays under the sheet and the pages it opens. */
    class Pick(val course: CourseGrade, val viewModel: ScoreViewModel)

    var pick: Pick? by mutableStateOf(null)

    // After [pick]: it runs at once, as the view model is made.
    init {
        viewModelScope.launch { sessions.school.changes.collect { pick = null } }
    }
}

@Composable
internal fun ScoreCourseSheetPage(
    pick: ScoreCourseSheet.Pick,
    /** The account's courses on Moodle by ID, looked up again as a sync brings them. */
    moodleIds: Map<String, Int>,
    browserPreference: String,
    onOpenRoute: (String) -> Unit,
    scrollState: ScrollState,
    moodleViewModel: MoodleCourseViewModel = hiltViewModel(),
) {
    val report by pick.viewModel.report.collectAsStateWithLifecycle()
    // As the report has it now: with a grade picked here, or one a refresh brought meanwhile.
    val course = report.courses.firstOrNull { it.id == pick.course.id } ?: pick.course
    LaunchedEffect(course.term, course.code, moodleIds) { moodleViewModel.bind(course.term, course.code) }
    val store by moodleViewModel.store.collectAsStateWithLifecycle()
    CourseSheetColumn(scrollState) {
        Text(
            text = course.name,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        ScoreCourseDetail(course, lookupRoster = pick.viewModel::rosterCourse, onPickGrade = { pick.viewModel.pickGrade(course, it) })
        store?.let { MoodleCourseSection(it, browserPreference, onOpenRoute) }
    }
}
