package org.ntust.app.tigerduck.penpal

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableChange
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedCourseLookup
import org.ntust.app.tigerduck.di.ApplicationScope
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
 * the numbers whose details are missing are asked for; the details held stay.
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
) {
    @Inject constructor(
        store: ImportedClassTableStore,
        lookup: ImportedCourseLookup,
        dataCache: DataCache,
        @ApplicationScope scope: CoroutineScope,
    ) : this(store, { semester, courseNos -> lookup.coursesOrNull(semester, courseNos) }, dataCache::currentSemesterCode, scope)

    // Each term of a class table as read that a lookup took on: pairing id, semester and read time.
    private val claimed = ConcurrentHashMap.newKeySet<String>()

    /** At the school's sign-out ([PenPalRefresh.forgetAccount]): every term may be looked up again. */
    fun forget() {
        claimed.clear()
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
    fun lookUp(id: String, semester: String, signIn: SignIn): Job = scope.launch { lookingUp(semester, id, signIn) }

    private suspend fun lookingUp(semester: String, id: String, signIn: SignIn) {
        if (!signIn.isCurrent) return
        val person = store.load().people.firstOrNull { it.id == id } ?: return
        val term = person.terms.firstOrNull { it.semester == semester }
        if (person.penPal == null || term == null || !person.lacksDetails(semester)) return
        val key = "$id|$semester|${person.importedAt.toEpochMilli()}"
        if (!claimed.add(key)) return
        try {
            val listed = term.courseNos.toHashSet()
            val held = term.courses.filter { it.courseNo in listed }
            val heldNos = held.mapTo(HashSet()) { it.courseNo }
            val found = lookUpTerm(semester, term.courseNos.filter { it !in heldNos })
            // A person read again or gone meanwhile is SKIPPED, and keeps the claim: a new read is a new key.
            val saved = found?.let { store.updateCourses(id, semester, term.courseNos, held + it, person.importedAt, signIn) }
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
