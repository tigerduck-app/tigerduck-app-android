// The courses withdrawn from in the second round (二次退選), kept once WithdrawnCourses has taken
// them off their term, for a class table set to show them (ShowWithdrawnPreference).

package org.ntust.app.tigerduck.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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

    // Bumped after every write, and after every one but a lookup's own, which asks for no other lookup.
    private val version = MutableStateFlow(0)
    private val toLookUp = MutableStateFlow(0)

    /**
     * Keeps [withdrawn], which a fetch took off [semester], as the term [held] them. One it did not
     * hold has its number alone until [lookUp]. Not one the drop list holds no more, read under the
     * lock: a newer answer listing the course clears it there first, then here ([takeBack]).
     */
    internal suspend fun keep(semester: String, withdrawn: Set<String>, held: List<Course>, signIn: SignIn) {
        if (withdrawn.isEmpty()) return
        val rows = held.filter { it.courseNo in withdrawn }.associateBy { it.courseNo }
        update(semester, signIn) { current ->
            val left = withdrawn intersect dataCache.loadSelectionDroppedNos()[semester].orEmpty().toSet()
            current.filterNot { it.isMissing && it.courseNo in rows } + left.map { rows[it] ?: Course(courseNo = it, courseName = "") }
        }
    }

    /** The student deleted [courseNo] from [semester]'s class table: gone, and kept no more while the hide stands ([update]). */
    internal suspend fun delete(semester: String, courseNo: String, signIn: SignIn) {
        update(semester, signIn) { current -> current.filter { it.courseNo != courseNo } }
    }

    /** Course selection lists [roster] as [semester]'s courses, so none is withdrawn from any more; its latest answer alone says so. */
    internal suspend fun takeBack(semester: String, roster: List<String>, signIn: SignIn) {
        update(semester, signIn) { current -> current.filter { it.courseNo !in roster } }
    }

    /**
     * [semester]'s courses as [lookUp] has them now, those no term held included, with the color the
     * student picked: a fetch looks up the term's own courses alone. One it has no answer for stays as it is.
     */
    suspend fun lookUp(semester: String, signIn: SignIn, lookUp: suspend (course: Course) -> Course?) {
        val found = toUploadOrMissing(semester).mapNotNull { row -> lookUp(row)?.let { row.courseNo to it } }.toMap()
        if (found.isEmpty()) return
        update(semester, signIn, isLookup = true) { current ->
            current.map { row ->
                found[row.courseNo]?.copy(customColorHex = row.customColorHex, moodleNumericCourseId = row.moodleNumericCourseId) ?: row
            }
        }
    }

    /**
     * [lookUp] for the term [semesters] is on while the class table [shows] such courses and no
     * fetch [isLoading]: as it is turned on, as the term changes, after each fetch, a new language's
     * too, as another write changes them, and as the names' abbreviations turn ([labels]).
     */
    suspend fun lookUpShown(
        semesters: Flow<String>,
        shows: Flow<Boolean>,
        isLoading: Flow<Boolean>,
        labels: Flow<Unit>,
        signIn: () -> SignIn,
        lookUp: suspend (semester: String, course: Course) -> Course?,
    ) = combine(semesters, shows, isLoading, toLookUp, labels.onStart { emit(Unit) }) { semester, isOn, loads, _, _ -> semester.takeIf { isOn && !loads } }
        .collectLatest { semester -> if (semester != null) lookUp(semester, signIn()) { lookUp(semester, it) } }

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

    /** [semester]'s for the class table and the backend alike: none the student deleted, nor one the term holds again, as a hand-add does. */
    suspend fun toUpload(semester: String): List<Course> = toUploadOrMissing(semester).filterNot { it.isMissing }

    /** [toUpload] of every term with any, by term. */
    suspend fun everyTerm(): Map<String, List<Course>> = stored().keys.associateWith { toUpload(it) }.filterValues { it.isNotEmpty() }

    /** What the class table shows of [semester]'s: no [courses] while it shows none. */
    data class Shown(val semester: String, val courses: List<Course>) {
        fun on(semester: String): List<Course> = if (semester == this.semester) courses else emptyList()
    }

    /** [toUpload] of the term [semesters] is on, again as it changes, while the class table [shows] withdrawn courses. */
    fun shown(semesters: Flow<String>, shows: Flow<Boolean>): Flow<Shown> =
        combine(semesters, shows, version, dataCache.courseHidesVersion, dataCache.coursesVersion) { semester, isOn, _, _, _ ->
            Shown(semester, if (isOn) toUpload(semester) else emptyList())
        }.onStart { emit(Shown("", emptyList())) }

    private suspend fun toUploadOrMissing(semester: String): List<Course> {
        val withdrawn = stored()[semester].orEmpty()
        if (withdrawn.isEmpty()) return emptyList()
        val held = dataCache.loadCourses(semester).mapTo(mutableSetOf()) { it.courseNo }
        val hidden = hiddenIn(semester)
        return withdrawn.filter { it.courseNo !in held && it.courseNo !in hidden }
    }

    private suspend fun hiddenIn(semester: String): Set<String> = CourseTombstoneKeys.hiddenIn(semester, dataCache.loadDeletedCourseNos())

    private suspend fun stored(): Map<String, List<Course>> = dataCache.loadWithdrawnRows().orEmpty()
        .mapNotNull { (semester, courses) -> semester?.let { it to DataCache.usableRows(courses.orEmpty().filterNotNull()) } }
        .toMap()

    // One course once, the first of two, none the student deleted from the term, and none of the marks a copy merged down carries, which
    // say how the term came to hold it.
    internal suspend fun update(
        semester: String, signIn: SignIn, isLookup: Boolean = false, change: suspend (List<Course>) -> List<Course>,
    ) = lock.withLock {
        val stored = stored()
        val current = stored[semester].orEmpty()
        val hidden = hiddenIn(semester)
        val changed = change(current).filter { it.courseNo !in hidden }.distinctBy { it.courseNo }.map { it.copy(isManual = false, isUserAddedOnServer = null) }
        if (changed == current) return@withLock
        // Told of once written, though a lookup is cancelled as it writes: the next would find nothing to write.
        withContext(NonCancellable) {
            if (!dataCache.saveWithdrawnRows(if (changed.isEmpty()) stored - semester else stored + (semester to changed), signIn)) return@withContext
            version.update { it + 1 }
            if (!isLookup) toLookUp.update { it + 1 }
        }
    }

    private companion object {
        /** Known by its number alone, for no term held it. */
        private val Course.isMissing: Boolean get() = courseName.isEmpty()
    }
}
