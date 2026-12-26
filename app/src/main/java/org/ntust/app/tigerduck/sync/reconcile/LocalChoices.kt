package org.ntust.app.tigerduck.sync.reconcile

import org.ntust.app.tigerduck.data.CourseIgnoreSync
import org.ntust.app.tigerduck.data.CourseIgnores
import org.ntust.app.tigerduck.data.MoodleColorBook
import org.ntust.app.tigerduck.data.PendingCourseDeletes
import org.ntust.app.tigerduck.data.PendingCourseOverrides
import org.ntust.app.tigerduck.data.UnsentMarks
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.overrideId
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.push.BackendSyncResult
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.DeviceClocks
import org.ntust.app.tigerduck.sync.EditTime
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.ui.screen.home.AssignmentOverrideReconciler
import javax.inject.Inject

/*
 * What a snapshot's silence about a choice means. Every rule here and in its callers is derived
 * from this one:
 *
 * The backend drops a student's courses with all their settings, tombstones and term resets once no
 * device syncs them, and says so nowhere. A clear made on a device always leaves something behind.
 * So a term's silence is a clear where the snapshot holds something of the term ([holdsTerm]), and
 * says nothing where it does not: this phone's choices stand, and go up again as old as the backend
 * takes them ([sentAgainAt]), so that anything a device did since is newer. A reset is the one
 * clear that names no course, so it alone ([clearsTerm]) takes what no row could speak for.
 */

/**
 * Whether a reset cleared [term]: its own, or one of every term, which apps before 4.0 sent. The
 * latter's stamp (`users.courses_reset_at`) outlives the backend's cleanup, so it counts only while
 * it is news to this phone, whose choices are otherwise what it made or kept since.
 */
internal fun BackendSyncResult.clearsTerm(term: String): Boolean = isCoursesResetNew || termResets?.containsKey(term) == true

/**
 * Whether the backend holds anything of [term]'s choices: a course row, a setting, a tombstone or a
 * reset ([clearsTerm]). Not the row of a course withdrawn from: an upload that only says which
 * courses the school's list marks makes one, and may be the first a device sends once the rest is gone.
 */
internal fun BackendSyncResult.holdsTerm(term: String): Boolean =
    clearsTerm(term) || serverCourses.any { it.semester == term && !it.isWithdrawn } ||
        courseOverrides.any { it.semester == term } || tombstones.any { it.semester == term }

/**
 * Whether the backend holds any assignment mark, as [holdsTerm]: a cleared mark stays as a stamped
 * `none`, and the backend drops them all once no device syncs assignments.
 */
internal val BackendSyncResult.holdsMarks: Boolean get() = markRows != 0

/**
 * The time a choice this phone held before is sent again with, read off [now], this device's
 * clocks: the oldest ([EditTime.OLDEST]), or where an old reset of every term refuses that, a
 * millisecond after the reset, as the iPhone's color fills. Both clocks are the backend's, and
 * only how long ago is counted here. Past a year ago it lands a year back, the most an age counts for.
 */
internal fun BackendSyncResult.sentAgainAt(now: EditTime): EditTime {
    val reset = coursesResetHlc?.takeUnless { isCoursesResetNew } ?: return EditTime.OLDEST
    val agoMs = maxOf(0L, ((serverHlc ?: return EditTime.OLDEST) - reset) / 1_000 - 1)
    return EditTime(now.wallMs - agoMs, now.elapsedMs?.minus(agoMs), now.boot)
}

/**
 * This phone's own choices of a category, queued as old as the backend takes them ([sentAgainAt], LWW
 * D13), never over an edit that waits, nor in a term a reset cleared ([clearsTerm]): each fills only a field the backend holds no stamp for, so a change made
 * on another device wins over it, and the pull keeps it while it waits. The outbox sends
 * them, those of a course the backend does not have yet once its term's upload lands.
 *
 * - The assignments': the ignored assignments, and the ignored courses but one its term no longer
 *   holds, which no upload makes a row for.
 * - The custom colors and the custom names of every term's courses, each by its Moodle id as the
 *   class table sends one, those of the courses withdrawn from included while uploads name them.
 * - The course list's hides, by their term, a bare one from before hides had terms by each term
 *   whose courses here carry it ([scopedHides]); one no term here carries is not sent. The courses
 *   added by hand go with their term's upload, which names them in its adds (X9).
 */
class LocalChoices @Inject constructor(
    private val dataCache: DataCache,
    private val unsentMarks: UnsentMarks,
    private val courseIgnoreSync: CourseIgnoreSync,
    private val pendingCourseOverrides: PendingCourseOverrides,
    private val pendingCourseDeletes: PendingCourseDeletes,
    /** Whether uploads name the courses withdrawn from (Show withdrawn courses); none only in a test that leaves it out. */
    private val prefs: AppPreferences? = null,
    private val clocks: DeviceClocks = DeviceClocks.WALL,
) {
    /** Queues every choice of [category], over the backend's snapshot [server]. */
    suspend fun queue(category: SyncCategory, server: BackendSyncResult, signIn: SignIn) =
        queue(category, server, signIn, marks = true) { true }

    /**
     * Queues the choices of [category] the backend holds nothing about by its snapshot [server]:
     * those of each term it has nothing of ([holdsTerm]), and the marks when it has none
     * ([holdsMarks]). A pull would otherwise take that nothing for a clear of each.
     */
    suspend fun queueUnstored(category: SyncCategory, server: BackendSyncResult, signIn: SignIn) =
        queue(category, server, signIn, marks = !server.holdsMarks) { !server.holdsTerm(it) }

    private suspend fun queue(
        category: SyncCategory,
        server: BackendSyncResult,
        signIn: SignIn,
        marks: Boolean,
        ofTerm: (String) -> Boolean,
    ) {
        val madeAt = server.sentAgainAt(clocks.now())
        val terms = { term: String -> ofTerm(term) && !server.clearsTerm(term) }
        when (category) {
            SyncCategory.ASSIGNMENTS -> {
                if (marks) queueMarks(server.markedDoneIds, signIn)
                queueIgnores(signIn, terms, madeAt)
            }
            SyncCategory.COURSE_COLORS -> queueColors(signIn, terms, madeAt)
            SyncCategory.COURSE_NAMES -> queueNames(signIn, terms, madeAt)
            SyncCategory.COURSES -> queueHides(signIn, terms, madeAt)
        }
    }

    // One the backend holds as marked done ([markedDone]) is ignored there already; see BackendSyncResult.markedDoneIds.
    private suspend fun queueMarks(markedDone: Set<String>, signIn: SignIn) {
        for (id in dataCache.loadIgnoredAssignments() - markedDone) unsentMarks.queueAsOldest(id, AssignmentOverrideReconciler.STATUS_IGNORED, signIn)
    }

    private suspend fun queueIgnores(signIn: SignIn, terms: (String) -> Boolean, madeAt: EditTime) {
        val withdrawn = withdrawn()
        for (key in dataCache.loadIgnoredCourses()) {
            val term = CourseIgnores.semesterOf(key)
            if (!terms(term)) continue
            val courseNo = key.substringAfter(':')
            // A term with no course here may be one the system cleared the cache of.
            val held = dataCache.loadCourses(term)
            val course = (held + withdrawn[term].orEmpty()).find { it.courseNo == courseNo }
            if (course == null && held.isNotEmpty()) continue
            val moodleId = course?.moodleIdNumber?.takeIf { it.isNotEmpty() } ?: "$term$courseNo"
            courseIgnoreSync.queueAsOldest(term, courseNo, moodleId, course?.moodleNumericCourseId, ignore = true, signIn = signIn, madeAt = madeAt)
        }
    }

    private suspend fun queueColors(signIn: SignIn, terms: (String) -> Boolean, madeAt: EditTime) {
        MoodleColorBook.shared.ensureLoaded()
        for ((term, course) in coursesOf(terms)) {
            val hex = MoodleColorBook.shared.pinOf(course) ?: continue
            pendingCourseOverrides.queueAsOldest(
                PendingCourseOverrides.Change(course.overrideId(term), colorHex = hex, semester = term, courseNo = course.courseNo), signIn, madeAt,
            )
        }
    }

    private suspend fun queueNames(signIn: SignIn, terms: (String) -> Boolean, madeAt: EditTime) {
        val names = dataCache.loadCourseCustomNames()
        if (names.isEmpty()) return
        for ((term, course) in coursesOf(terms)) {
            val moodleId = course.moodleIdNumber ?: continue
            for ((locale, name) in names[course.courseNo].orEmpty()) {
                pendingCourseOverrides.queueAsOldest(
                    PendingCourseOverrides.Change(moodleId, customName = name, locale = locale, semester = term, courseNo = course.courseNo),
                    signIn, madeAt,
                )
            }
        }
    }

    private suspend fun queueHides(signIn: SignIn, terms: (String) -> Boolean, madeAt: EditTime) {
        for (hide in dataCache.scopedHides()) {
            val term = hide.substringBefore(':')
            if (!terms(term)) continue
            pendingCourseDeletes.queueAsOldest(term, hide.substringAfter(':'), signIn, madeAt)
        }
    }

    // Every course on this phone of the terms [terms] picks, each with its term.
    private suspend fun coursesOf(terms: (String) -> Boolean): List<Pair<String, Course>> =
        (dataCache.loadEveryTermCourses().entries + withdrawn().entries).filter { terms(it.key) }
            .flatMap { (term, courses) -> courses.map { term to it } }

    private suspend fun withdrawn(): Map<String, List<Course>> =
        if (prefs?.showWithdrawnCourses?.value == true) dataCache.withdrawnRows.everyTerm() else emptyMap()
}
