package org.ntust.app.tigerduck.penpal

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableChange
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedCourseLookup
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.CourseService
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.logSummary
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Looks up the details of the courses a pen pal's class table lists by number alone, in NTUST's
 * course query as an imported class table's are (iOS PenPalCourseLookups.swift). A term of a class
 * table as last read is looked up once while the app runs, unless the lookup failed: a number the
 * school does not list stays without details, and would otherwise be looked up on every read. Only
 * the numbers whose details are missing are asked for; the details held stay, but once the language
 * changes ([lookUpAgain]), as the school names a course in the one it is asked in.
 */
@Singleton
class PenPalCourseLookups internal constructor(
    private val store: ImportedClassTableStore,
    /** The courses the school lists of these numbers in a term, those it does not list left out; null when the lookup failed. */
    private val lookUpTerm: suspend (semester: String, courseNos: List<String>) -> List<Course>?,
    /** The term the app is on, which the widgets draw. */
    private val currentTerm: () -> String,
    /** Where the lookups run, on their own, so a slow school holds up no read of the pen pals. */
    private val scope: CoroutineScope,
    /** The language the school is asked in, as course details are kept with it ([ImportedPerson.Term.language]). */
    private val language: () -> String,
) {
    @Inject constructor(
        store: ImportedClassTableStore,
        lookup: ImportedCourseLookup,
        dataCache: DataCache,
        courseService: CourseService,
        @ApplicationScope scope: CoroutineScope,
    ) : this(store, { semester, courseNos -> lookup.coursesOrNull(semester, courseNos) }, dataCache::currentSemesterCode, scope, courseService::preferredCourseApiLanguage)

    // Each term of a class table as read that a lookup took on: pairing id, semester and read time.
    private val claimed = ConcurrentHashMap.newKeySet<String>()

    // The terms with details of a language nobody kept (an older build's), by pairing id and semester,
    // from a change of the language until a lookup replaces them.
    private val otherLanguage = ConcurrentHashMap.newKeySet<String>()

    // The class table drawn last of a pen pal's, by pairing id and semester.
    @Volatile
    private var drawn: Pair<String, String>? = null

    // One lookup of a term at a time, so an older one's answer never goes over a newer one's language.
    private val termLocks = ConcurrentHashMap<String, Mutex>()

    /** At the school's sign-out ([PenPalRefresh.forgetAccount]): every term may be looked up again. */
    fun forget() {
        claimed.clear()
        otherLanguage.clear()
        drawn = null
    }

    /**
     * The app's language changed: every pen pal's courses are looked up again whole. The current terms
     * and the term drawn last at once, any other as it is next drawn, so the school is not asked
     * for years of class tables nobody has open. One that fails goes again at the next lookup of its term.
     */
    fun lookUpAgain(signIn: SignIn, mayRead: () -> Boolean): Job {
        val current = currentTerm()
        return scope.launch {
            val people = store.load().people.filter { it.penPal != null }
            for (person in people) {
                for (term in person.terms) if (term.courses.isNotEmpty() && term.language == null) otherLanguage += termKey(person.id, term.semester)
            }
            val now = (people.map { it.id to current } + listOfNotNull(drawn)).distinct()
            for ((id, semester) in now) if (mayRead()) lookingUp(semester, id, signIn)
        }
    }

    /**
     * Looks up the current term of each pen pal while [mayRead] holds, one after another: the
     * widgets draw it without the pen pal ever being shown (iOS PenPalCourseLookups.swift:41-51).
     */
    fun lookUpCurrentTerm(signIn: SignIn, mayRead: () -> Boolean): Job {
        val semester = currentTerm()
        return scope.launch {
            for (id in store.load().people.map { it.id }) if (mayRead()) lookingUp(semester, id, signIn)
        }
    }

    /** Looks up [semester] of the pen pal [id], when its details are missing and no lookup took it on yet. */
    fun lookUp(id: String, semester: String, signIn: SignIn): Job {
        drawn = id to semester
        return scope.launch { lookingUp(semester, id, signIn) }
    }

    private suspend fun lookingUp(semester: String, id: String, signIn: SignIn) =
        termLocks.getOrPut(termKey(id, semester)) { Mutex() }.withLock {
            if (!signIn.isCurrent) return@withLock
            val person = store.load().people.firstOrNull { it.id == id } ?: return@withLock
            val term = person.terms.firstOrNull { it.semester == semester }
            if (person.penPal == null || term == null) return@withLock
            if (isInOtherLanguage(term, id)) replaceDetails(person, term, signIn) else fillDetails(person, term, signIn)
        }

    private fun isInOtherLanguage(term: ImportedPerson.Term, id: String): Boolean = when (term.language) {
        null -> termKey(id, term.semester) in otherLanguage
        else -> term.courses.isNotEmpty() && term.language != language()
    }

    /**
     * Every course of the term in the language now; one the school does not answer keeps the details
     * held. Failed, or the term read again meanwhile, it is as it was, for the next lookup.
     */
    private suspend fun replaceDetails(person: ImportedPerson, term: ImportedPerson.Term, signIn: SignIn) {
        val asked = language()
        val found = lookUpTerm(term.semester, term.courseNos)?.associateBy { it.courseNo } ?: return
        val held = term.courses.associateBy { it.courseNo }
        val courses = term.courseNos.mapNotNull { found[it] ?: held[it] }
        val change = store.updateCourses(person.id, term.semester, term.courseNos, courses, person.importedAt, signIn, asked)
        if (change == ImportedClassTableChange.SAVED) otherLanguage -= termKey(person.id, term.semester)
    }

    private fun termKey(id: String, semester: String) = "$id|$semester"

    private suspend fun fillDetails(person: ImportedPerson, term: ImportedPerson.Term, signIn: SignIn) {
        if (!person.lacksDetails(term.semester)) return
        val key = "${termKey(person.id, term.semester)}|${person.importedAt.toEpochMilli()}"
        if (!claimed.add(key)) return
        try {
            val listed = term.courseNos.toHashSet()
            val held = term.courses.filter { it.courseNo in listed }
            val heldNos = held.mapTo(HashSet()) { it.courseNo }
            // Beside details of a language nobody kept, the term's stays unknown.
            val asked = if (held.isEmpty()) language() else term.language
            val found = lookUpTerm(term.semester, term.courseNos.filter { it !in heldNos })
            // A person read again or gone meanwhile is SKIPPED, and keeps the claim: a new read is a new key.
            val saved = found?.let { store.updateCourses(person.id, term.semester, term.courseNos, held + it, person.importedAt, signIn, asked) }
            if (saved == null || saved == ImportedClassTableChange.FAILED) claimed.remove(key)
        } catch (e: CancellationException) {
            claimed.remove(key)
            throw e
        }
    }
}

/** [ImportedCourseLookup.courses], with null for a failure. */
private suspend fun ImportedCourseLookup.coursesOrNull(semester: String, courseNos: List<String>): List<Course>? = try {
    courses(semester, courseNos)
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Log.w("PenPalCourseLookups", "pen pal course lookup failed: ${e.logSummary()}")
    null
}
