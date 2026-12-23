// The courses withdrawn from in the second round (二次退選), kept once WithdrawnCourses has taken
// them off their term, for a class table set to show them (ShowWithdrawnPreference).

package org.ntust.app.tigerduck.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn

/**
 * Each term's withdrawn courses, in a file of their own beside [dataCache]'s, in filesDir as the drop
 * list: a mark from the backend alone outlives the system's cache clearing. The term's courses
 * ([DataCache.loadCourses]) never hold one, so the next class, the Live Update, the widgets, the
 * watch, the reminders, the credits and the exports leave it out with no rule of their own. Only the
 * class table, a course upload and a pull read this. [DataCache] wipes the file with the rest of the
 * account's.
 *
 * Kept whether the class table shows them or not, so that turning it on shows them at once.
 */
class WithdrawnCourseRows internal constructor(private val dataCache: DataCache) {
    private val lock = Mutex()

    // Bumped after every write.
    private val version = MutableStateFlow(0)

    /**
     * Keeps [withdrawn], which a fetch took off [semester], as the term [held] them. One it did not
     * hold has its number alone until [lookUpMissing].
     */
    internal suspend fun keep(semester: String, withdrawn: Set<String>, held: List<Course>, signIn: SignIn) {
        if (withdrawn.isEmpty()) return
        val rows = held.filter { it.courseNo in withdrawn }.associateBy { it.courseNo }
        update(semester, signIn) { current ->
            current.filterNot { it.isMissing && it.courseNo in rows } + withdrawn.map { rows[it] ?: Course(courseNo = it, courseName = "") }
        }
    }

    /** Course selection lists [roster] as [semester]'s courses, so none is withdrawn from any more; its latest answer alone says so. */
    internal suspend fun takeBack(semester: String, roster: List<String>, signIn: SignIn) {
        update(semester, signIn) { current -> current.filter { it.courseNo !in roster } }
    }

    /** Fills in [semester]'s courses that no term held, by [lookUp]; one it has no answer for is asked for again. */
    suspend fun lookUpMissing(semester: String, signIn: SignIn, lookUp: suspend (courseNo: String) -> Course?) {
        val missing = toUploadOrMissing(semester).filter { it.isMissing }
        if (missing.isEmpty()) return
        val found = missing.mapNotNull { lookUp(it.courseNo) }.associateBy { it.courseNo }
        update(semester, signIn) { current -> current.map { row -> found[row.courseNo]?.takeIf { row.isMissing } ?: row } }
    }

    /**
     * [lookUpMissing] for the term [semesters] is on while the class table [shows] such courses and no
     * fetch [isLoading]: as it is turned on, as the term changes, and after each fetch.
     */
    suspend fun lookUpShown(
        semesters: Flow<String>,
        shows: Flow<Boolean>,
        isLoading: Flow<Boolean>,
        signIn: () -> SignIn,
        lookUp: suspend (semester: String, courseNo: String) -> Course?,
    ) = combine(semesters, shows, isLoading, version) { semester, isOn, loads, _ -> semester.takeIf { isOn && !loads } }
        .collectLatest { semester -> if (semester != null) lookUpMissing(semester, signIn()) { lookUp(semester, it) } }

    /**
     * Adds [courses], withdrawn from by the backend's rows of [semester], but those this phone holds
     * as courses of the term: what a pull leaves there the student takes, so it is marked no more.
     */
    suspend fun follow(semester: String, courses: List<Course>, signIn: SignIn) {
        if (courses.isEmpty() && stored()[semester] == null) return
        val held = dataCache.loadCourses(semester).mapTo(mutableSetOf()) { it.courseNo }
        val told = courses.mapTo(mutableSetOf()) { it.courseNo }
        update(semester, signIn) { current -> (current.filterNot { it.isMissing && it.courseNo in told } + courses).filter { it.courseNo !in held } }
    }

    /** Forgets [semester]'s, for a reset of the term. */
    suspend fun forget(semester: String, signIn: SignIn) {
        update(semester, signIn) { emptyList() }
    }

    /** [semester]'s for the backend, hidden ones too, but none the term holds again, as a hand-add does. */
    suspend fun toUpload(semester: String): List<Course> = toUploadOrMissing(semester).filterNot { it.isMissing }

    /** [semester]'s as the class table shows them: those the student has not taken off it. */
    suspend fun shownIn(semester: String): List<Course> {
        val withdrawn = toUpload(semester)
        if (withdrawn.isEmpty()) return emptyList()
        val hidden = CourseTombstoneKeys.hiddenIn(semester, dataCache.loadDeletedCourseNos())
        return withdrawn.filter { it.courseNo !in hidden }
    }

    /** What the class table shows of [semester]'s: null [courses] while it shows none, anyone's. */
    data class Shown(val semester: String, val courses: List<Course>?) {
        fun on(semester: String): List<Course>? = courses?.takeIf { semester == this.semester } ?: courses?.let { emptyList() }
    }

    /** [shownIn] of the term [semesters] is on, again as it changes, while the class table [shows] withdrawn courses. */
    fun shown(semesters: Flow<String>, shows: Flow<Boolean>): Flow<Shown> =
        combine(semesters, shows, version, dataCache.courseHidesVersion, dataCache.coursesVersion) { semester, isOn, _, _, _ ->
            Shown(semester, if (isOn) shownIn(semester) else null)
        }.onStart { emit(Shown("", null)) }

    private suspend fun toUploadOrMissing(semester: String): List<Course> {
        val withdrawn = stored()[semester].orEmpty()
        if (withdrawn.isEmpty()) return emptyList()
        val held = dataCache.loadCourses(semester).mapTo(mutableSetOf()) { it.courseNo }
        return withdrawn.filter { it.courseNo !in held }
    }

    private suspend fun stored(): Map<String, List<Course>> = dataCache.loadWithdrawnRows().orEmpty()
        .mapNotNull { (semester, courses) -> semester?.let { it to DataCache.usableRows(courses.orEmpty().filterNotNull()) } }
        .toMap()

    // One course once, the first of two, and none of the marks a copy merged down carries, which
    // say how the term came to hold it.
    private suspend fun update(semester: String, signIn: SignIn, change: (List<Course>) -> List<Course>) = lock.withLock {
        val stored = stored()
        val current = stored[semester].orEmpty()
        val changed = change(current).distinctBy { it.courseNo }.map { it.copy(isManual = false, isUserAddedOnServer = null) }
        if (changed == current) return@withLock
        if (dataCache.saveWithdrawnRows(if (changed.isEmpty()) stored - semester else stored + (semester to changed), signIn)) version.update { it + 1 }
    }

    private companion object {
        /** Known by its number alone, for no term held it. */
        private val Course.isMissing: Boolean get() = courseName.isEmpty()
    }
}
