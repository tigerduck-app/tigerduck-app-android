package org.ntust.app.tigerduck.ui.screen.classtable

import android.net.Uri
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.data.CourseIgnores
import org.ntust.app.tigerduck.data.OutstandingAssignments
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.sortedByDueDate
import org.ntust.app.tigerduck.data.sharing.ImportedCourseLookup
import org.ntust.app.tigerduck.network.CourseService
import org.ntust.app.tigerduck.network.CourseSyllabus
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleCourseSection
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleCourseViewModel
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleRoutes
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleSignedOutEffect
import org.ntust.app.tigerduck.ui.screen.score.ScoreCourseRoster
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject

/** The details of a course a page only names, by its Moodle id, term, number and that name. */
object OpenedCourseRoutes {
    const val ARG_SEMESTER = "semester"
    const val ARG_COURSE_NO = "courseNo"
    const val ARG_NAME = "name"
    const val COURSE = "courseMoodle/{${MoodleCourseViewModel.ARG_COURSE_ID}}/details/{$ARG_SEMESTER}/{$ARG_COURSE_NO}?name={$ARG_NAME}"

    fun course(moodleId: Int, semester: String, courseNo: String, name: String) =
        "courseMoodle/$moodleId/details/${Uri.encode(semester)}/${Uri.encode(courseNo)}?name=${Uri.encode(name)}"
}

/**
 * A course whose details open from a page that only names it (iOS OpenedCourse): the one this phone
 * holds in its term, one withdrawn from included, or else its name until the school's public
 * course query gives the rest, which it goes on without when the query does not answer.
 */
@HiltViewModel
class OpenedCourseViewModel internal constructor(
    semester: String,
    courseNo: String,
    name: String,
    private val held: suspend () -> Shown?,
    private val lookUp: suspend () -> Course?,
    private val unfinished: suspend () -> List<Assignment>,
    private val syllabus: suspend () -> CourseSyllabus?,
) : ViewModel() {
    @Inject constructor(savedState: SavedStateHandle, dataCache: DataCache, lookup: ImportedCourseLookup, courseService: CourseService) :
        this(Asked(savedState), dataCache, lookup, courseService)

    private constructor(asked: Asked, dataCache: DataCache, lookup: ImportedCourseLookup, courseService: CourseService) : this(
        asked.semester, asked.courseNo, asked.name,
        held = {
            val named = { course: Course -> course.courseNo == asked.courseNo }
            dataCache.loadCourses(asked.semester).firstOrNull(named)
                ?.let { Shown(it, ClassTableSelection.detailTitle(it, courseService.cachedFullCourseName(asked.semester, it.courseNo))) }
                ?: dataCache.withdrawnRows.everyTerm()[asked.semester]?.firstOrNull(named)
                    ?.let { Shown(it, ClassTableSelection.detailTitle(it, null), isWithdrawn = true) }
        },
        lookUp = { lookup.courses(asked.semester, listOf(asked.courseNo)).firstOrNull() },
        unfinished = {
            if (asked.semester != courseService.currentSemesterCode()) {
                emptyList()
            } else {
                val all = dataCache.loadAssignments()
                val ignored = CourseIgnores.assignmentIds(all, dataCache.loadIgnoredCourses(), asked.semester)
                OutstandingAssignments.of(all, dataCache.loadIgnoredAssignments() + ignored)
                    .filter { it.courseNo == asked.courseNo }.sortedByDueDate()
            }
        },
        syllabus = { courseService.syllabus(asked.semester, asked.courseNo) },
    )

    private class Asked(savedState: SavedStateHandle) {
        val semester: String = savedState[OpenedCourseRoutes.ARG_SEMESTER] ?: ""
        val courseNo: String = savedState[OpenedCourseRoutes.ARG_COURSE_NO] ?: ""
        val name: String = savedState[OpenedCourseRoutes.ARG_NAME] ?: ""
    }

    /** The course as the page shows it, under its [title]. */
    data class Shown(val course: Course, val title: String, val isWithdrawn: Boolean = false)

    private val _shown = MutableStateFlow<Shown?>(null)

    /** Null until this phone's own courses are read. */
    val shown: StateFlow<Shown?> = _shown.asStateFlow()

    private val _assignments = MutableStateFlow<List<Assignment>>(emptyList())

    /** The student's own unfinished assignments of the course, in the current term alone. */
    val assignments: StateFlow<List<Assignment>> = _assignments.asStateFlow()

    /** The course's syllabus in the app's language, or null when there is none to read. */
    suspend fun readSyllabus(): CourseSyllabus? = quietly("syllabus") { syllabus() }

    init {
        viewModelScope.launch {
            val own = quietly("held course") { held() }
            _shown.value = own ?: Shown(Course(courseNo = courseNo, courseName = name, instructor = ""), name)
            if (own != null) return@launch
            val listed = quietly("course query of $semester") { lookUp() } ?: return@launch
            _shown.update { Shown(listed, listed.displayName) }
        }
        viewModelScope.launch { _assignments.value = quietly("assignments") { unfinished() }.orEmpty() }
    }

    private suspend fun <T> quietly(what: String, read: suspend () -> T): T? = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("OpenedCourse", "$what not read: ${e.logSummary()}")
        null
    }
}

/** The page of [OpenedCourseRoutes.COURSE]: the course sheet's details, for reading alone, over the page that named it. */
@Composable
fun OpenedCourseScreen(
    semester: String,
    browserPreference: String,
    onBack: () -> Unit,
    onOpenRoute: (String) -> Unit,
    viewModel: OpenedCourseViewModel = hiltViewModel(),
    moodleViewModel: MoodleCourseViewModel = hiltViewModel(),
) {
    val shown by viewModel.shown.collectAsStateWithLifecycle()
    val assignments by viewModel.assignments.collectAsStateWithLifecycle()
    val store by moodleViewModel.store.collectAsStateWithLifecycle()
    MoodleSignedOutEffect(moodleViewModel, onBack)
    val teachingLabels = syllabusTeachingLabels()
    val locales = LocalConfiguration.current.locales
    val hasSyllabus by produceState(false, viewModel, locales) {
        value = viewModel.readSyllabus()?.hasContent(teachingLabels) == true
    }
    val context = LocalContext.current
    PageScaffold(title = "", onBack = onBack) { padding ->
        val current = shown ?: return@PageScaffold
        OpenedCourseContent(
            current, assignments,
            onOpenSyllabus = if (hasSyllabus) ({ onOpenRoute(CourseSyllabusRoutes.syllabus(semester, current.course.courseNo)) }) else null,
            onOpenInMoodle = store?.let { { openCourseInMoodle(context, it.courseId) } },
            onOpenAssignment = { assignment -> store?.let { onOpenRoute(MoodleRoutes.assignment(it.courseId, assignment.assignmentId)) } },
            modifier = Modifier.padding(padding),
        ) {
            store?.let { MoodleCourseSection(it, browserPreference, onOpenRoute) }
        }
    }
}

/** The course's details over [moodle]. No day was tapped, so the cards show every room and the whole week's periods. */
@Composable
internal fun OpenedCourseContent(
    shown: OpenedCourseViewModel.Shown,
    assignments: List<Assignment>,
    onOpenSyllabus: (() -> Unit)?,
    onOpenInMoodle: (() -> Unit)?,
    onOpenAssignment: (Assignment) -> Unit,
    modifier: Modifier = Modifier,
    moodle: @Composable () -> Unit = {},
) {
    ExpandableCardHost { host ->
        Box(modifier.fillMaxSize().then(host).verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                CourseDetailContent(
                    course = shown.course, title = shown.title, isWithdrawn = shown.isWithdrawn,
                    classroom = ClassTableSelection.classroom(shown.course, weekday = null, periodId = null),
                    timeRange = ScoreCourseRoster.scheduleCode(shown.course.schedule),
                    assignments = assignments,
                    onRename = null,
                    onOpenSyllabus = onOpenSyllabus,
                    onOpenInMoodle = onOpenInMoodle,
                    onOpenAssignment = onOpenAssignment,
                )
                moodle()
            }
        }
    }
}
