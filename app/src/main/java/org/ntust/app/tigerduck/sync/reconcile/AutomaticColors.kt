package org.ntust.app.tigerduck.sync.reconcile

import android.util.Log
import dagger.Lazy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.data.CourseColorStore
import org.ntust.app.tigerduck.data.MoodleColorBook
import org.ntust.app.tigerduck.data.PendingCourseOverrides
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.backend.backendError
import org.ntust.app.tigerduck.push.BackendSyncResult
import org.ntust.app.tigerduck.push.CourseRef
import org.ntust.app.tigerduck.push.PushApiClient
import org.ntust.app.tigerduck.push.WriteAnswer
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncField
import org.ntust.app.tigerduck.sync.SyncMode
import org.ntust.app.tigerduck.sync.SyncPass
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.ui.screen.classtable.CourseColorPick
import org.ntust.app.tigerduck.ui.screen.home.colorPicksApplied
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sends the automatic course colors with each pull, by the rules of ColorFills.kt, as the iPhone
 * does: a course the student never picked a color for showed in another one on a pen pal's phone.
 *
 * A fill is no edit: it goes straight to the backend with the stamp the snapshot gave it, never
 * through the outbox, holds nothing over a pull, and one that fails is worked out again at the next.
 *
 * The current term follows the snapshot's colors, so there any color that differs goes: one moved
 * off a duplicate, or by a late Moodle id. This phone takes no colors of another term from a
 * snapshot, so of the other terms it holds only the automatic colors the backend lacks go, and the
 * moved ones: whatever another device chose there stays, and a pick here that the backend lost went
 * with a reset.
 */
@Singleton
class AutomaticColors internal constructor(
    private val dataCache: DataCache,
    private val pendingCourseOverrides: PendingCourseOverrides,
    private val sends: () -> Boolean,
    private val send: suspend (ColorFill, SignIn) -> WriteAnswer,
    /** Hears that the backend's color replaced one here after the pull. */
    private val onTaken: () -> Unit,
    private val scope: CoroutineScope,
) {
    @Inject constructor(
        dataCache: DataCache,
        pendingCourseOverrides: PendingCourseOverrides,
        pushApiClient: PushApiClient,
        policies: SyncPolicies,
        courseColorStore: Lazy<CourseColorStore>,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        dataCache, pendingCourseOverrides,
        sends = { policies.current.sends(SyncCategory.COURSE_COLORS) },
        send = { fill, signIn ->
            pushApiClient.fillCourseColor(CourseRef(fill.courseKey), fill.colorHex, fill.hlc, signIn) { policies.current.sends(SyncCategory.COURSE_COLORS) }
        },
        onTaken = { courseColorStore.get().colorsTaken() },
        scope = scope,
    )

    private val book get() = MoodleColorBook.shared
    private val sending = Mutex()

    /**
     * Before the pull applies [server]'s colors: tells the book which of them are automatic and
     * which moves landed, and returns the color fields ([SyncField]) the pull leaves as they are
     * here, their moves not there yet.
     */
    suspend fun beforeColors(server: BackendSyncResult, holds: PullHolds, signIn: SignIn): Set<String> {
        book.ensureLoaded()
        if (!signIn.isCurrent) return emptySet()
        dropMovedOffColors(signIn)
        val terms = dataCache.loadEveryTermCourses()
        terms.forEach { (term, courses) -> book.reconcile(courses, term) }
        book.forgetNumbers(terms.values.flatten())
        val colors = server.courseColors()
        val keeps = keeps(holds)
        val identOf = { color: SnapshotColor -> terms.courseOf(color)?.let(MoodleColorBook::identOf) }
        val late = server.lateColors(colors, book.late(), identOf)
        val chosen = server.chosenColors(colors) { it.isHeld(keeps) || it in late.holding }
        val given = colors.filter { color ->
            val course = terms.courseOf(color)
            course != null && color.hex != null && color.hlc != null && server.isAutomatic(color.term, color.hlc) && !color.isHeld(keeps) &&
                !book.isPicked(course)
        }
        signIn.ifCurrent {
            book.settle(late.sent + chosen.mapNotNull(identOf))
            book.noteFilled(given.mapNotNull { color -> identOf(color)?.let { it to color.hex.orEmpty() } }.toMap())
        }
        return late.holding.mapTo(HashSet()) { SyncField.color(SyncField.courseKey(it.term, it.courseNo)) }
    }

    /** After the pull applied its colors: sends the fills, the background's before it ends, Home's without holding it up. */
    suspend fun afterColors(pass: SyncPass) {
        val fills = fills(pass.result, pass.holds())
        if (fills.isEmpty()) return
        if (pass.mode == SyncMode.BACKGROUND) send(fills, pass.signIn) else scope.launch { send(fills, pass.signIn) }
    }

    private suspend fun fills(server: BackendSyncResult, holds: PullHolds): List<ColorFill> {
        val terms = dataCache.loadEveryTermCourses()
        val current = dataCache.currentSemesterCode()
        val keeps = keeps(holds)
        val shown = terms.mapValues { (_, courses) -> shownIn(courses) }
        val late = book.late().keys
        return server.colorFills(
            server.courseColors(),
            shown = { term, courseNo -> shown[term]?.get(courseNo) },
            held = { it.isHeld(keeps) },
            follows = { color ->
                val course = terms.courseOf(color)
                when {
                    color.term == current -> true
                    color.hex == null -> course?.let(book::isPicked) == false
                    else -> color.hlc?.let { server.isAutomatic(color.term, it) } == true && course?.let(MoodleColorBook::identOf) in late
                }
            },
        )
    }

    // The color each of [courses] shows on the class table, by course number.
    private fun shownIn(courses: List<Course>): Map<String, String> = CourseColorPick.shownHexes(courses)

    private suspend fun keeps(holds: PullHolds): (String) -> Boolean {
        // Before the acknowledgments, as StampedMerges reads them.
        val waiting = pendingCourseOverrides.heldFields()
        return { holds.keeps(it) || it in waiting }
    }

    // A stored color a late Moodle id moved its course off gives way to the new one, for whatever reads the course alone.
    private suspend fun dropMovedOffColors(signIn: SignIn) {
        val terms = dataCache.loadEveryTermCourses()
        for ((term, courses) in terms) {
            if (courses.none(::isMovedOff)) continue
            dataCache.updateCoursesIfChanged(term, signIn) { current ->
                val moodle = book.colorsFor(current)
                current.map { if (isMovedOff(it)) it.copy(customColorHex = moodle[it.courseNo]?.let(MoodleColorBook::formatHex)) else it }
            }
        }
    }

    private fun isMovedOff(course: Course): Boolean = MoodleColorBook.parseHex(course.customColorHex) != null && book.pinOf(course) == null

    /** Sends [fills] one at a time while colors sync; one that cannot reach the backend ends the round. */
    internal suspend fun send(fills: List<ColorFill>, signIn: SignIn) = sending.withLock {
        var taken = false
        for (fill in fills) {
            if (!sends() || !signIn.isCurrent) break
            try {
                val answer = send(fill, signIn)
                if (takeKept(fill, answer, signIn)) taken = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "course color fill failed: ${e.logSummary()}")
                if (e.backendError() == null) break
            }
        }
        if (taken) onTaken()
    }

    // The backend kept another color: that one shows here, unless the course took another since the
    // fill was worked out. A course the student gave that very color keeps it, and this one moves off.
    private suspend fun takeKept(fill: ColorFill, answer: WriteAnswer, signIn: SignIn): Boolean {
        val applied = answer.applied ?: return false
        if (COLOR in applied) return false
        val kept = MoodleColorBook.parseHex(answer.values[COLOR] as? String)?.let(MoodleColorBook::formatHex) ?: return false
        // Told to the screens though the stored list stays as it is: the book may have hidden this very color.
        var taken = false
        dataCache.updateCoursesIfChanged(fill.term, signIn) { courses ->
            val edited = SyncField.color(fill.courseKey) in pendingCourseOverrides.heldFields()
            val course = courses.find { it.courseNo == fill.courseNo }
            if (course == null || edited || shownIn(courses)[fill.courseNo] != fill.colorHex) return@updateCoursesIfChanged courses
            taken = true
            val ident = MoodleColorBook.identOf(course)
            // Another device's fill has this one's stamp; anything later was chosen.
            when ((answer.values[COLOR_HLC] as? Number)?.toLong()) {
                null -> Unit
                fill.hlc -> signIn.ifCurrent { book.noteFilled(mapOf(ident to kept)) }
                else -> signIn.ifCurrent { book.settle(setOf(ident)) }
            }
            val holders = courses.filter { it.courseNo != fill.courseNo && book.pinOf(it)?.uppercase() == kept && book.isPicked(it) }
            colorPicksApplied(courses, courses, (listOf(course) + holders).map { it.courseNo to kept }) ?: courses
        }
        return taken
    }

    private companion object {
        const val TAG = "AutomaticColors"
        const val COLOR = "color_hex"
        const val COLOR_HLC = "color_hex_hlc"
    }
}
