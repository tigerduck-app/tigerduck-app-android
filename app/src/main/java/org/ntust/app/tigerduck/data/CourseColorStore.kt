package org.ntust.app.tigerduck.data

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.ntust.app.tigerduck.widget.WidgetUpdater
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Cross-ViewModel coordinator for schedule tile colors. Settings can invoke
 * [resetAllColors] to give every course its automatic color again; all active ViewModels
 * subscribe to [changeEvent] and reload their course state when it fires.
 */
@Singleton
class CourseColorStore @Inject constructor(
    private val dataCache: DataCache,
    private val widgetUpdater: WidgetUpdater,
    private val pendingCourseOverrides: PendingCourseOverrides,
    private val moodleColorStore: MoodleColorStore,
) {
    private val _changeEvent = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val changeEvent: SharedFlow<Unit> = _changeEvent.asSharedFlow()

    /**
     * Loads which courses take Moodle's color, which nothing may color a course before. Cheap once
     * loaded.
     */
    suspend fun ensureMoodleColorsLoaded() = moodleColorStore.ensureLoaded()

    /** The backend's color replaced a stored one after a pull (`AutomaticColors`): the screens and the widgets read the courses again. */
    fun colorsTaken() {
        widgetUpdater.requestUpdate()
        _changeEvent.tryEmit(Unit)
    }

    /** [DataCache.loadCourses] for [semester], once the Moodle colors are loaded, so the screens may color them. */
    suspend fun loadCourses(semester: String): List<Course> {
        ensureMoodleColorsLoaded()
        return dataCache.loadCourses(semester)
    }

    /** [DataCache.loadCourses] of the current term, as [loadCourses]. */
    suspend fun loadCourses(): List<Course> {
        ensureMoodleColorsLoaded()
        return dataCache.loadCourses()
    }

    /**
     * Keeps Moodle's course ids [ids] and [enrolled], the ids of every course the account is
     * enrolled in; a course waiting for its Moodle color among [courses] takes it now, shown on the
     * screens and the widgets. [term] is [courses]' own.
     */
    suspend fun saveMoodleIds(ids: Map<String, Int>, enrolled: Set<Int>, courses: List<Course>, term: String, signIn: SignIn) {
        dataCache.saveMoodleCourseIds(ids, signIn)
        dataCache.saveMoodleEnrolledCourseIds(enrolled, signIn)
        ensureMoodleColorsLoaded()
        val book = MoodleColorBook.shared
        book.setIds(ids)
        if (!book.reconcile(courses, term)) return
        TigerDuckTheme.redrawCourseColors(courses)
        widgetUpdater.requestUpdate()
    }

    /**
     * Gives every course the color Moodle draws it in, where its Moodle id is known, and the rest
     * the one of Moodle's ten its number gives, forgetting every pick. Persists to the cache and
     * rebuilds the shared color map before broadcasting [changeEvent].
     */
    suspend fun resetAllColors(signIn: SignIn) {
        ensureMoodleColorsLoaded()
        // Reserved before the colours are read: a pick made from here on is
        // the newer, and the reset's own colour for that course gives way.
        val version = pendingCourseOverrides.reserveVersion()
        val term = dataCache.currentSemesterCode()
        val courses = dataCache.loadCourses()
        if (courses.isEmpty()) return

        // Two courses may share a color, as on Moodle.
        val colors = MoodleColorBook.shared.reset(courses, term)
        val updated = courses.map { it.copy(customColorHex = MoodleColorBook.formatHex(colors.getValue(it.courseNo))) }

        // Through the outbox, which honours the sync switches and keeps a
        // colour that fails to land. Queued whole, at the version reserved
        // above and before the colours are saved: a pick made while they are
        // read or go up one by one is the newer, and is not replaced when the
        // reset's own colour for that course reaches its turn.
        pendingCourseOverrides.queue(
            updated.mapNotNull { course ->
                val hex = course.customColorHex ?: return@mapNotNull null
                PendingCourseOverrides.Change(course.overrideId(term), colorHex = hex, semester = term, courseNo = course.courseNo)
            },
            version,
            signIn,
        )
        dataCache.saveCourses(updated, signIn)
        TigerDuckTheme.clearCourseColorMap()
        widgetUpdater.requestUpdate()
        _changeEvent.tryEmit(Unit)
        pendingCourseOverrides.drain(signIn)
    }
}
