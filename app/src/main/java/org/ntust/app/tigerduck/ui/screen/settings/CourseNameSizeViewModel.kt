package org.ntust.app.tigerduck.ui.screen.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.data.MoodleColorStore
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.SemesterCatalog
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableTermPick
import org.ntust.app.tigerduck.ui.screen.classtable.CourseNameOverrides
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import javax.inject.Inject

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
) : ViewModel() {

    private val _courses = MutableStateFlow<List<Course>?>(null)

    /** Null until they are read. */
    val courses: StateFlow<List<Course>?> = _courses

    init {
        viewModelScope.launch {
            val term = ClassTableTermPick.opening(
                prefs.school.classTableSelectedSemester.get(), dataCache.currentSemesterCode(), semesterCatalog.availableSemesters(),
            )
            val locale = AppLanguageManager.resolvedCourseApiLanguage(prefs.appLanguage)
            val own = CourseNameOverrides.resolve(dataCache.loadCourses(term), dataCache.loadCourseCustomNames(), locale)
            moodleColorStore.ensureLoaded()
            TigerDuckTheme.buildCourseColorMap(own, term)
            _courses.value = own
        }
    }
}
