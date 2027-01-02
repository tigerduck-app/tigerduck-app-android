package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.data.MoodleColorStore
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.SemesterCatalog
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableTermPick
import org.ntust.app.tigerduck.ui.screen.classtable.CourseNameOverrides
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.ntust.app.tigerduck.ui.theme.buildCourseColorAssignments
import javax.inject.Inject

/**
 * A term's [courses] and the ones [withdrawn] from, apart as the class table page has them
 * (`ShownClassTable`), with the color of each of [courses], `0xRRGGBB` by course number: its own, as the colors the
 * screens share ([TigerDuckTheme]) are by number too, and Home's may be another term's.
 */
class OwnClassTable(val courses: List<Course>, val withdrawn: List<Course>, val colors: Map<String, Int>)

/**
 * The class table the course name size page draws: the student's own as it is stored, on the term
 * their class table is on, whoever's the class table page shows (iOS `FontSizeSettingsView.showOwnTable`).
 */
@HiltViewModel
class CourseNameSizeViewModel @Inject constructor(
    private val dataCache: DataCache,
    private val moodleColorStore: MoodleColorStore,
    private val prefs: AppPreferences,
    private val semesterCatalog: SemesterCatalog,
    private val authService: AuthService,
) : ViewModel() {

    private val _table = MutableStateFlow<OwnClassTable?>(null)

    /** Null until it is read. */
    val table: StateFlow<OwnClassTable?> = _table

    init {
        viewModelScope.launch {
            val term = ClassTableTermPick.opening(
                prefs.school.classTableSelectedSemester.get(), dataCache.currentSemesterCode(), semesterCatalog.availableSemesters(),
            )
            val locale = AppLanguageManager.resolvedCourseApiLanguage(prefs.appLanguage)
            val customNames = dataCache.loadCourseCustomNames()
            val own = CourseNameOverrides.resolve(dataCache.loadCourses(term), customNames, locale)
            // While the class table shows them (ClassTableViewModel.showsWithdrawn), from where it takes them.
            val showsWithdrawn = authService.authState.value && prefs.showWithdrawnCourses.value
            val withdrawn = if (showsWithdrawn) CourseNameOverrides.resolve(dataCache.withdrawnRows.toUpload(term), customNames, locale) else emptyList()
            // Read as they are: a course to give a color or to move waits for Home or the class table, which show it and the widgets too.
            moodleColorStore.ensureLoaded()
            _table.value = OwnClassTable(own, withdrawn, buildCourseColorAssignments(own).mapValues { it.value.toArgb() and 0xFFFFFF })
        }
    }
}
