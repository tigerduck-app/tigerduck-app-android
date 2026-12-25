package org.ntust.app.tigerduck.sync.reconcile

import org.ntust.app.tigerduck.data.CourseIgnoreSync
import org.ntust.app.tigerduck.data.CourseIgnores
import org.ntust.app.tigerduck.data.PendingCourseDeletes
import org.ntust.app.tigerduck.data.PendingCourseOverrides
import org.ntust.app.tigerduck.data.UnsentMarks
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.push.BackendSyncResult
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.DeviceClocks
import org.ntust.app.tigerduck.sync.EditTime
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.ui.screen.home.AssignmentOverrideReconciler
import javax.inject.Inject

/**
 * Whether the backend holds anything of [term]'s choices: a course row, a tombstone, or the term's reset.
 * The backend drops them all, the choices with them, once no device of the student syncs courses,
 * and tells nobody. A real clear, un-ignore, add-back, delete or reset always leaves one of
 * them, so a term with none says nothing about this phone's choices. Nor does one whose only
 * rows are courses withdrawn from, with no setting of any: such a row comes from an upload that says
 * which courses the school's list marks, and may be the first a device sends once the rest is gone.
 */
internal fun BackendSyncResult.holdsTerm(term: String): Boolean =
    serverCourses.any { it.semester == term && !it.isWithdrawn } || courseOverrides.any { it.semester == term } ||
        tombstones.any { it.semester == term } || termResets?.containsKey(term) == true

/**
 * Whether the backend holds any assignment mark, as [holdsTerm]: a cleared mark stays as a stamped
 * `none`, and the backend drops them all once no device syncs assignments.
 */
internal val BackendSyncResult.holdsMarks: Boolean get() = markRows != 0

/**
 * The time a choice of [term] this phone held before is sent again with, read off [now], this
 * device's clocks: the oldest ([EditTime.OLDEST]), but over a reset of every term, which only apps
 * before 4.0 sent, and which outlives the backend's cleanup (`users.courses_reset_at`) and refuses
 * the oldest: then a millisecond after it, as the iPhone's color fills, so any edit made since, on
 * whatever device, still wins. Both clocks are the backend's, and only how long ago is counted here.
 * Never past a reset of the term itself, which took the choice.
 */
internal fun BackendSyncResult.sentAgainAt(term: String, now: EditTime): EditTime {
    val reset = coursesResetHlc ?: return EditTime.OLDEST
    val snapshotAt = serverHlc ?: return EditTime.OLDEST
    if (termResets?.containsKey(term) == true) return EditTime.OLDEST
    val agoMs = maxOf(0L, (snapshotAt - reset) / 1_000 - 1)
    return EditTime(now.wallMs - agoMs, now.elapsedMs?.minus(agoMs), now.boot)
}

/**
 * This phone's own choices of a category, queued as the oldest there is (stamped 0, LWW D13, or just after an old reset, [sentAgainAt]), never
 * over an edit that waits: each fills only a field the backend holds no stamp for, so a change made
 * on another device wins over it, and the pull keeps it while it waits. The outbox sends
 * them, those of a course the backend does not have yet once its term's upload lands.
 *
 * - The assignments': the ignored assignments, and the ignored courses but one its term no longer
 *   holds, which no upload makes a row for.
 * - The custom colors and the custom names of every term's courses, each by its Moodle id as the
 *   class table sends one, those of the courses withdrawn from included while uploads name them.
 * - The course list's hides, by their term. A bare one from before hides had terms is pinned to
 *   its terms first ([pinnedLegacyHides]); one no term here carries is not sent. The courses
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
        queue(category, server, signIn, pinsHides = true, marks = true) { true }

    /**
     * Queues the choices of [category] the backend holds nothing about by its snapshot [server]:
     * those of each term it has nothing of ([holdsTerm]), and the marks when it has none
     * ([holdsMarks]). A pull would otherwise take that nothing for a clear of each.
     */
    suspend fun queueUnstored(category: SyncCategory, server: BackendSyncResult, signIn: SignIn) =
        queue(category, server, signIn, pinsHides = false, marks = !server.holdsMarks) { !server.holdsTerm(it) }

    private suspend fun queue(
        category: SyncCategory,
        server: BackendSyncResult,
        signIn: SignIn,
        pinsHides: Boolean,
        marks: Boolean,
        terms: (String) -> Boolean,
    ) {
        val now = clocks.now()
        val madeAt = { term: String -> server.sentAgainAt(term, now) }
        when (category) {
            SyncCategory.ASSIGNMENTS -> {
                if (marks) queueMarks(server.markedDoneIds, signIn)
                queueIgnores(signIn, terms, madeAt)
            }
            SyncCategory.COURSE_COLORS -> queueColors(signIn, terms, madeAt)
            SyncCategory.COURSE_NAMES -> queueNames(signIn, terms, madeAt)
            SyncCategory.COURSES -> queueHides(signIn, pinsHides, terms, madeAt)
        }
    }

    // One the backend holds as marked done ([markedDone]) is ignored there already; see BackendSyncResult.markedDoneIds.
    private suspend fun queueMarks(markedDone: Set<String>, signIn: SignIn) {
        for (id in dataCache.loadIgnoredAssignments() - markedDone) unsentMarks.queueAsOldest(id, AssignmentOverrideReconciler.STATUS_IGNORED, signIn)
    }

    private suspend fun queueIgnores(signIn: SignIn, terms: (String) -> Boolean, madeAt: (String) -> EditTime) {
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
            courseIgnoreSync.queueAsOldest(term, courseNo, moodleId, course?.moodleNumericCourseId, ignore = true, signIn = signIn, madeAt = madeAt(term))
        }
    }

    private suspend fun queueColors(signIn: SignIn, terms: (String) -> Boolean, madeAt: (String) -> EditTime) {
        for ((term, course) in coursesOf(terms)) {
            val hex = course.customColorHex ?: continue
            val moodleId = course.moodleIdNumber ?: continue
            pendingCourseOverrides.queueAsOldest(
                PendingCourseOverrides.Change(moodleId, colorHex = hex, semester = term, courseNo = course.courseNo), signIn, madeAt(term),
            )
        }
    }

    private suspend fun queueNames(signIn: SignIn, terms: (String) -> Boolean, madeAt: (String) -> EditTime) {
        val names = dataCache.loadCourseCustomNames()
        if (names.isEmpty()) return
        for ((term, course) in coursesOf(terms)) {
            val moodleId = course.moodleIdNumber ?: continue
            for ((locale, name) in names[course.courseNo].orEmpty()) {
                pendingCourseOverrides.queueAsOldest(
                    PendingCourseOverrides.Change(moodleId, customName = name, locale = locale, semester = term, courseNo = course.courseNo),
                    signIn, madeAt(term),
                )
            }
        }
    }

    private suspend fun queueHides(signIn: SignIn, pins: Boolean, terms: (String) -> Boolean, madeAt: (String) -> EditTime) {
        // A hide is its term and course number (CourseTombstoneKeys.key). A bare one, from before
        // hides had terms, is pinned first to each term here whose courses carry it, by the rule the
        // course list pins it by later in this pass, so it goes as that term's delete and the pull
        // keeps it; one no term here carries stays bare, and is not sent. Bare, no pull lifts one.
        val hides = if (pins) dataCache.pinnedLegacyHides(dataCache.loadEveryTermCourses().keys, signIn) else dataCache.loadDeletedCourseNos()
        for (hide in hides) {
            val term = hide.substringBefore(':')
            if (':' !in hide || !terms(term)) continue
            pendingCourseDeletes.queueAsOldest(term, hide.substringAfter(':'), signIn, madeAt(term))
        }
    }

    // Every course on this phone of the terms [terms] picks, each with its term.
    private suspend fun coursesOf(terms: (String) -> Boolean): List<Pair<String, Course>> =
        (dataCache.loadEveryTermCourses().entries + withdrawn().entries).filter { terms(it.key) }
            .flatMap { (term, courses) -> courses.map { term to it } }

    private suspend fun withdrawn(): Map<String, List<Course>> =
        if (prefs?.showWithdrawnCourses?.value == true) dataCache.withdrawnRows.everyTerm() else emptyMap()
}
