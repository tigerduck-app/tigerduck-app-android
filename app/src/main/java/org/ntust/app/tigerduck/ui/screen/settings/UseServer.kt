package org.ntust.app.tigerduck.ui.screen.settings

import org.ntust.app.tigerduck.data.CourseIgnoreSync
import org.ntust.app.tigerduck.data.CourseTombstoneKeys
import org.ntust.app.tigerduck.data.PendingCourseOverrides
import org.ntust.app.tigerduck.data.UnsentMarks
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.network.SemesterCatalog
import org.ntust.app.tigerduck.push.BackendSyncResult
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.reconcile.holdsMarks
import org.ntust.app.tigerduck.sync.reconcile.holdsTerm

/**
 * Use Server, the answer to a re-enable question ([ReenableCheck]) that takes the server's copy of
 * each category asked about over this phone's. What the server held nothing of when the question
 * was asked is no copy to take: the choices of each such term, and the marks when it had none,
 * stay, with their edits waiting (`LocalChoices`).
 */
internal class UseServer(
    /** Whether course sync is on: the ignored courses go with it. */
    private val syncsCourses: () -> Boolean,
    private val dataCache: DataCache,
    private val semesterCatalog: SemesterCatalog,
    private val courseIgnoreSync: CourseIgnoreSync,
    private val unsentMarks: UnsentMarks,
    private val pendingCourseOverrides: PendingCourseOverrides,
    private val fetch: suspend (SignIn) -> BackendSyncResult,
) {
    /** Takes the server's copy of [categories], asked about over the snapshot [checked]. */
    suspend fun adopt(categories: Collection<String>, checked: BackendSyncResult?, signIn: SignIn) {
        val unstored = { term: String -> checked != null && !checked.holdsTerm(term) }
        val takesMarks = "assignments" in categories && checked?.holdsMarks != false
        if ("courses" in categories) {
            val kept = dataCache.loadDeletedCourseNos().filterTo(mutableSetOf()) { ':' in it && unstored(it.substringBefore(':')) }
            dataCache.saveDeletedCourseNos(kept, signIn)
        }
        if ("course_names" in categories) {
            val kept = if (checked == null) emptySet() else dataCache.numbersUnstored(checked)
            dataCache.updateCourseCustomNames(signIn) { names -> names.filterKeys { it in kept } }
        }
        // The server's colors and names win, so changes still waiting
        // to go up are dropped; a category not here is left alone.
        pendingCourseOverrides.adoptServer(categories, signIn, unstored)
        if (takesMarks) {
            // The server's marks win, so taps still waiting to go up are dropped.
            unsentMarks.forget(signIn)
            // Adopted, not replaced: Home reads them again at once.
            dataCache.adoptAssignmentMarks(emptySet(), signIn)
        }
        val result = runCatching { fetch(signIn) }.getOrNull()
        if (result != null) {
            if ("courses" in categories) hideWhatTheServerLacks(result, signIn)
            if ("course_colors" in categories) takeColors(result, signIn)
            if ("course_names" in categories) takeNames(result, signIn)
            if (takesMarks) dataCache.adoptAssignmentMarks(result.ignoredIds, signIn)
        }
        if ("assignments" in categories && syncsCourses()) courseIgnoreSync.adoptServer(result, signIn, unstored)
    }

    private suspend fun hideWhatTheServerLacks(result: BackendSyncResult, signIn: SignIn) {
        // Every term the check compared — see coursesUseServerHides.
        val terms = (result.serverCourses.map { it.semester } + semesterCatalog.availableSemesters())
            .filterTo(sortedSetOf()) { it.isNotBlank() }
        val cached = terms.associateWith { term -> dataCache.loadCourses(term).map { it.courseNo } }
        val hides = coursesUseServerHides(result.serverCourses, cached)
        if (hides.isEmpty()) return
        // Scoped, and added to the store rather than
        // replacing it: an unscoped overwrite dropped every
        // other term's tombstones on the floor.
        var deleted = dataCache.loadDeletedCourseNos()
        for ((semester, nos) in hides) {
            for (no in nos) deleted = CourseTombstoneKeys.hide(no, semester, deleted)
        }
        dataCache.saveDeletedCourseNos(deleted, signIn)
    }

    private suspend fun takeColors(result: BackendSyncResult, signIn: SignIn) {
        if (result.courseOverrides.isEmpty()) return
        val updated = dataCache.loadCourses().map { course ->
            val hex = result.courseOverrides.find { it.courseNo == course.courseNo }?.colorHex
            if (hex == null) course else course.copy(customColorHex = hex)
        }
        dataCache.saveCourses(updated, signIn)
    }

    // Onto the names as they stand, under their lock: a rename made meanwhile stays.
    private suspend fun takeNames(result: BackendSyncResult, signIn: SignIn) {
        dataCache.updateCourseCustomNames(signIn) { current ->
            val localNames = current.toMutableMap()
            for (override in result.courseOverrides) {
                val courseNo = override.courseNo ?: continue
                if (override.customNames.isNotEmpty()) {
                    val existing = localNames[courseNo]?.toMutableMap() ?: mutableMapOf()
                    for ((locale, name) in override.customNames) {
                        if (name.isEmpty()) existing.remove(locale) else existing[locale] = name
                    }
                    if (existing.isEmpty()) localNames.remove(courseNo) else localNames[courseNo] = existing
                }
            }
            localNames
        }
    }
}

/**
 * The course numbers this phone caches in terms [server] holds nothing of alone ([holdsTerm]): it
 * says nothing about their names, which are kept by number, whatever the term. Nor about those
 * of the courses withdrawn from, which no upload names while the class table does not show them.
 */
internal suspend fun DataCache.numbersUnstored(server: BackendSyncResult): Set<String> {
    val (stored, unstored) = loadEveryTermCourses().entries.partition { (term, _) -> server.holdsTerm(term) }
    val known = stored.flatMapTo(HashSet()) { (_, courses) -> courses.map { it.courseNo } }
    val withdrawn = withdrawnRows.everyTerm().entries
    return (unstored + withdrawn).flatMapTo(HashSet()) { (_, courses) -> courses.map { it.courseNo } } - known
}
