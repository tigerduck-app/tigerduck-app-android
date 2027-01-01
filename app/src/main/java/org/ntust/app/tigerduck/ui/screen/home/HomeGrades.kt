// The grades Home's assignment rows show: a star on a graded one's ribbon, and its score with
// Settings' "Show assignment scores" on.

package org.ntust.app.tigerduck.ui.screen.home

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.moodle.AssignmentGrades
import org.ntust.app.tigerduck.data.moodle.MoodleCourseRepository
import org.ntust.app.tigerduck.inbox.InboxStore
import org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem
import javax.inject.Inject
import javax.inject.Singleton

/** Settings' "Show assignment scores": whether Home writes a graded assignment's score. This phone's own, off until turned on. */
@Singleton
class AssignmentScoresSwitch @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("home_settings", Context.MODE_PRIVATE)
    private val _isOn by lazy { MutableStateFlow(prefs.getBoolean("showsAssignmentScores", false)) }

    val isOn: StateFlow<Boolean> get() = _isOn.asStateFlow()

    fun set(value: Boolean) {
        _isOn.value = value
        prefs.edit().putBoolean("showsAssignmentScores", value).apply()
    }
}

internal data class HomeGrades(private val grades: AssignmentGrades = AssignmentGrades(), private val showsScores: Boolean = false) {
    fun isGraded(assignment: Assignment): Boolean = grades.isGraded(assignment)

    /** The grade [assignment]'s row writes; null with the switch off. */
    fun shownGrade(assignment: Assignment): MoodleGradeItem? = if (showsScores) grades.gradeOf(assignment) else null
}

@HiltViewModel
class HomeGradesViewModel @Inject constructor(
    repository: MoodleCourseRepository,
    inbox: InboxStore,
    val scores: AssignmentScoresSwitch,
) : ViewModel() {
    // The courses' grades are read from the phone once per change to them, not per notification read.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val reports = repository.gradesVersion.mapLatest { repository.gradeReports() }

    // Nothing is kept once Home is left: another account may be signed in by the time it is back.
    internal val grades: StateFlow<HomeGrades> = combine(reports, inbox.document, scores.isOn) { reports, news, showsScores ->
        HomeGrades(AssignmentGrades.from(reports, news.items), showsScores)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), HomeGrades())
}

/** What the rows under [ProvideHomeGrades] show of their grades; none outside it. */
internal val LocalHomeGrades = staticCompositionLocalOf { HomeGrades() }

@Composable
internal fun ProvideHomeGrades(viewModel: HomeGradesViewModel = hiltViewModel(), content: @Composable () -> Unit) {
    val grades by viewModel.grades.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalHomeGrades provides grades, content = content)
}
