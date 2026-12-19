package org.ntust.app.tigerduck.coursechanges

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.data.CourseTombstoneKeys
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.network.CourseService
import java.security.MessageDigest
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The courses whose changes the backend is asked for, by a POST with the session, which lists them
 * in its body (`docs/api-v4.md` on tigerduck-backend, 28a): the student's own of [term], then each
 * class table's a class table draws, as iOS's `CourseChangeList`. Made by [of].
 */
data class CourseChangeList(val term: String, val courses: List<String>) {

    /**
     * What the stored copy is kept under: [term], a bar and the SHA-256 of [courses] joined by
     * commas, in lower-case hex, as iOS keys it. The courses go in sorted, so their order makes none.
     */
    val key: String
        get() = term + "|" + MessageDigest.getInstance("SHA-256").digest(courses.joinToString(",").toByteArray())
            .joinToString("") { "%02x".format(it) }

    companion object {
        /** The most courses one request may list; the backend refuses more (`too_many_courses`). */
        const val LIMIT = 2000

        /**
         * [own] and each of [classTables], upper-cased, only course numbers (one added by hand can be
         * free text, which the backend has no changes for), each once, sorted. Past [LIMIT] the
         * student's own are listed first, then each class table in order.
         */
        fun of(term: String, own: List<String>, classTables: List<List<String>>): CourseChangeList {
            val seen = HashSet<String>()
            val listed = (sequenceOf(own) + classTables.asSequence()).flatten()
                .map { it.uppercase(Locale.ROOT) }
                .filter { CourseService.isCourseNo(it) && seen.add(it) }
                .take(LIMIT)
                .toList()
            return CourseChangeList(term, listed.sorted())
        }

        /** The course numbers of [term] of each of [people], in the switcher's order: by placement, then the list's. */
        fun classTables(term: String, people: List<ImportedPerson>): List<List<String>> =
            ImportedPerson.Placement.entries.flatMap { placement -> people.filter { it.placement == placement } }
                .map { person -> person.terms.firstOrNull { it.semester == term }?.courseNos.orEmpty() }
    }
}

/**
 * The [CourseChangeList] as the stores hold it now: the student's own courses of the current term,
 * the hand-added ones among them, less those deleted, and every class table drawn, imported or a
 * pen pal's (plan Q5, iOS `CourseChangeList.current`). A pen pal no class table draws, while the
 * device's own sync pauses its pen pals, is not asked for.
 */
@Singleton
class CourseChangeLists internal constructor(
    private val dataCache: DataCache,
    private val people: ImportedClassTableStore,
    private val calendar: AcademicCalendarStore,
    /** Whether a school account is signed in ([CredentialManager.ntustStudentId]). */
    private val signedIn: () -> Boolean,
) {
    @Inject constructor(
        dataCache: DataCache,
        people: ImportedClassTableStore,
        calendar: AcademicCalendarStore,
        credentials: CredentialManager,
    ) : this(dataCache, people, calendar, { credentials.ntustStudentId != null })

    /** Empty while signed out, so nothing is asked, even for a class table imported then. */
    suspend fun current(): CourseChangeList {
        val term = dataCache.currentSemesterCode()
        if (!signedIn()) return CourseChangeList(term, emptyList())
        // Less those the student deleted, as iOS's CanonicalCourseProvider.
        val deleted = CourseTombstoneKeys.hiddenIn(term, dataCache.loadDeletedCourseNos())
        val own = dataCache.loadCourses(term).map { it.courseNo }.filterNot { it in deleted }
        return CourseChangeList.of(term, own, CourseChangeList.classTables(term, people.loadDrawn().people))
    }

    /**
     * Each moment the list may have changed since collected: a term's courses written or deleted,
     * the people drawn, or the calendar, which moves the current term. As iOS's scene follows its
     * stores.
     */
    val changes: Flow<Unit>
        get() = merge(
            dataCache.coursesVersion.drop(1),
            dataCache.courseHidesVersion.drop(1),
            people.drawnTables.drop(1),
            calendar.changes,
        ).map { }
}
