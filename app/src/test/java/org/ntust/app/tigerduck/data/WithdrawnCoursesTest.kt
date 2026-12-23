package org.ntust.app.tigerduck.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.CreditSummary
import org.ntust.app.tigerduck.data.model.GradeStatus
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.ListedCourses
import org.ntust.app.tigerduck.push.ServerCourse
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableTermSource
import org.ntust.app.tigerduck.ui.screen.home.CourseMembership
import org.ntust.app.tigerduck.ui.screen.home.commitFetchedTerm
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn

/**
 * Courses withdrawn from in the second round (二次退選) leave their term, on the real
 * cache: its courses, which Home, the class table, the widgets, the watch and the Live Update all
 * read, and the backend's copy of them through the drop list. Made-up course numbers.
 */
class WithdrawnCoursesTest {

    private val context = JvmContext()
    private val cache = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), AppPreferences(context)))

    private fun report(vararg rows: Triple<String, String, GradeStatus>) = ScoreReport(
        student = "", currentTerm = "", rankings = emptyList(),
        courses = rows.map { (term, code, status) -> CourseGrade(term = term, code = code, name = code, status = status) },
        creditSummary = CreditSummary.EMPTY,
    )

    private val withdrewB = report(Triple(TERM, A, GradeStatus.PENDING), Triple(TERM, B, GradeStatus.WITHDREW))

    private fun fetched(no: String) = Course(courseNo = no, courseName = no)
    private fun addedHere(no: String) = Course(courseNo = no, courseName = no, isManual = true)
    private fun mergedCopy(no: String) = Course(courseNo = no, courseName = no, isManual = true, moodleIdNumber = "$TERM$no")

    private suspend fun takeOff(report: ScoreReport?, signIn: SignIn = testSignIn(), waiting: Set<String> = emptySet(), listed: ListedCourses? = null) =
        WithdrawnCourses.takeOff(cache, TERM, listed, report, signIn, listed?.readAtMs ?: System.currentTimeMillis()) { waiting }

    private suspend fun held(term: String = TERM) = cache.loadCourses(term).map { it.courseNo }
    private suspend fun dropped() = cache.loadSelectionDroppedNos()[TERM].orEmpty().toSet()

    @Test
    fun `a withdrawn course leaves the cache and goes on the drop list, and the watch and the screens are told once`() = runTest {
        cache.saveCourses(listOf(fetched(A), fetched(B)), TERM, testSignIn())
        cache.saveSelectionDroppedNos(mapOf(TERM to listOf(C)), testSignIn())
        var saves = 0
        cache.setOnCoursesSavedListener { saves++ }
        val told = cache.backgroundSyncVersion.value

        assertEquals(setOf(B, C), takeOff(withdrewB))
        assertEquals(setOf(B, C), takeOff(withdrewB))

        assertEquals(listOf(A), held())
        assertEquals("beside an earlier drop", setOf(B, C), dropped())
        assertEquals("the watch's publish", 1, saves)
        assertEquals("the screens' reload", told + 1, cache.backgroundSyncVersion.value)
    }

    @Test
    fun `the term's last course goes too`() = runTest {
        cache.saveCourses(listOf(fetched(B)), TERM, testSignIn())

        takeOff(report(Triple(TERM, B, GradeStatus.WITHDREW)))

        assertEquals(emptyList<String>(), held())
    }

    @Test
    fun `a transcript that cannot be read takes nothing off`() = runTest {
        cache.saveCourses(listOf(fetched(A), fetched(B)), TERM, testSignIn())

        for (unread in listOf(null, ScoreReport.EMPTY)) assertEquals(emptySet<String>(), takeOff(unread))

        assertEquals(listOf(A, B), held())
        assertEquals(emptySet<String>(), dropped())
    }

    @Test
    fun `a withdrawn row with no number takes nothing off`() = runTest {
        cache.saveCourses(listOf(fetched(A)), TERM, testSignIn())

        assertEquals(emptySet<String>(), takeOff(report(Triple(TERM, "", GradeStatus.WITHDREW), Triple(TERM, "  ", GradeStatus.WITHDREW))))

        assertEquals(listOf(A), held())
        assertEquals(emptyMap<String, List<String>>(), cache.loadSelectionDroppedNos())
    }

    @Test
    fun `the same course taken again in a later term stays there`() = runTest {
        cache.saveCourses(listOf(fetched(B)), TERM, testSignIn())
        cache.saveCourses(listOf(fetched(B)), LATER, testSignIn())
        val retaken = report(Triple(TERM, B, GradeStatus.WITHDREW), Triple(LATER, B, GradeStatus.PENDING))

        takeOff(retaken)
        assertEquals(emptySet<String>(), WithdrawnCourses.takeOff(cache, LATER, null, retaken, testSignIn(), System.currentTimeMillis()) { emptySet() })

        assertEquals(emptyList<String>(), held())
        assertEquals(listOf(B), held(LATER))
        assertNull(cache.loadSelectionDroppedNos()[LATER])
    }

    @Test
    fun `a withdrawn course added by hand stays, before and after its drop, its add still waiting included`() = runTest {
        // Its add still waiting, with no row of it here yet.
        cache.saveCourses(listOf(fetched(A)), TERM, testSignIn())
        assertEquals(emptySet<String>(), takeOff(withdrewB, waiting = setOf(B)))
        assertEquals(emptySet<String>(), dropped())

        cache.saveCourses(listOf(fetched(A), addedHere(B)), TERM, testSignIn())
        assertEquals(emptySet<String>(), takeOff(withdrewB))
        assertEquals(listOf(A, B), held())
        assertEquals(emptySet<String>(), dropped())

        // Dropped first, then added back by hand: the next fetch, which only gains, keeps it.
        cache.saveCourses(listOf(fetched(A), fetched(B)), TERM, testSignIn())
        takeOff(withdrewB)
        cache.saveCourses(listOf(fetched(A), addedHere(B)), TERM, testSignIn())
        takeOff(withdrewB)
        commitFetchedTerm(cache, TERM, listOf(fetched(A)), onlyGains = true, answer = null, testSignIn(), { emptySet() }) { rows, current, _ ->
            rows + current.filter { it.courseNo !in rows.map(Course::courseNo) }
        }
        assertEquals(listOf(A, B), held())
    }

    @Test
    fun `the backend's row is not merged back and its copy leaves, but one another device added by hand stays`() = runTest {
        cache.saveCourses(listOf(fetched(A), mergedCopy(B)), TERM, testSignIn())
        takeOff(withdrewB)
        assertEquals("a copy no snapshot has told of is the sync's to take", listOf(A, B), held())

        fun sync(local: List<Course>, source: String) = CourseMembership.reconcileTerm(
            TERM, local, listOf(ServerCourse(A, A, TERM, moodleId = "$TERM$A", source = "ntust_portal"), ServerCourse(B, B, TERM, moodleId = "$TERM$B", source = source)),
            tombstones = emptyList(), hides = emptySet(), keeps = { false }, selectionDroppedNos = setOf(B),
        ).outcome
        assertEquals(setOf(B), dropped())
        assertEquals(setOf(B), sync(cache.loadCourses(TERM), "ntust_portal").left)
        assertEquals(emptyList<Course>(), sync(listOf(fetched(A)), "ntust_portal").merged)
        assertEquals("no hide", emptySet<String>(), sync(cache.loadCourses(TERM), "ntust_portal").tombstones)
        assertEquals(emptySet<String>(), sync(cache.loadCourses(TERM), "user_added").left)
        assertEquals(listOf(B), sync(listOf(fetched(A)), "user_added").merged.map { it.courseNo })
    }

    /** As iOS tigerduck-app#1261's `droppedMerges`: with course sync off no pull would come to take it. */
    @Test
    fun `a copy of the school's own row leaves at once, in its term alone, and one added by hand anywhere stays`() = runTest {
        cache.saveCourses(listOf(fetched(A), mergedCopy(B).copy(isUserAddedOnServer = false)), TERM, testSignIn())
        cache.saveCourses(listOf(mergedCopy(B).copy(isUserAddedOnServer = false)), LATER, testSignIn())
        assertEquals(setOf(B), takeOff(withdrewB))
        assertEquals(listOf(A), held())
        assertEquals(listOf(B), held(LATER))

        for (byHand in listOf(mergedCopy(B).copy(isUserAddedOnServer = true), addedHere(B), addedHere(B).copy(isUserAddedOnServer = false))) {
            cache.saveCourses(listOf(fetched(A), byHand), TERM, testSignIn())
            assertEquals(emptySet<String>(), takeOff(withdrewB))
            assertEquals(listOf(A, B), held())
        }
    }

    /** A fetch whose lookups began before the drop does not bring the course back. */
    @Test
    fun `a gaining fetch that looked the course up already leaves it out`() = runTest {
        cache.saveCourses(listOf(fetched(A), fetched(B)), TERM, testSignIn())
        takeOff(withdrewB)

        commitFetchedTerm(cache, TERM, listOf(fetched(A), fetched(B)), onlyGains = true, answer = null, testSignIn(), { emptySet() }) { rows, _, _ -> rows }

        assertEquals(listOf(A), held())
    }

    @Test
    fun `a list that names a course decides alone, and one that names none leaves the transcript its say`() = runTest {
        cache.saveCourses(listOf(fetched(A), fetched(B), fetched(C)), TERM, testSignIn())

        assertEquals(emptySet<String>(), takeOff(withdrewB, listed = ListedCourses(listOf(A, B, C))))
        assertEquals(setOf(C), takeOff(withdrewB, listed = ListedCourses(listOf(A, B), setOf(C))))
        assertEquals(listOf(A, B), held())
        assertEquals(setOf(B, C), takeOff(withdrewB, listed = ListedCourses(emptyList(), setOf(C))))
        assertEquals(listOf(A), held())
    }

    @Test
    fun `a withdrawn course leaves the kept answer, forgotten when the list names only such courses`() = runTest {
        cache.recordSelectionRoster(TERM, listOf(A, B), testSignIn())
        takeOff(withdrewB)
        assertEquals(setOf(A), cache.selectionAnswerIn(TERM)?.courseNos)

        takeOff(null, listed = ListedCourses(emptyList(), setOf(B)))
        assertNull(cache.selectionAnswerIn(TERM))
    }

    /** Greptile on PR #972: Home waits for its pull while the class table keeps a newer list that enrolls the course. */
    @Test
    fun `a fetch older than the kept answer takes nothing off`() = runTest {
        cache.saveCourses(listOf(fetched(A), fetched(B)), TERM, testSignIn())
        cache.recordSelectionRoster(TERM, listOf(A, B), testSignIn(), answeredAt = 2_000L)

        for (older in listOf(ListedCourses(listOf(A), setOf(B), 1_000L), ListedCourses(emptyList(), setOf(A, B), 1_000L), ListedCourses(emptyList(), readAtMs = 1_000L))) {
            assertEquals(emptySet<String>(), takeOff(withdrewB, listed = older))
        }

        assertEquals(listOf(A, B), held())
        assertEquals(emptySet<String>(), dropped())
        assertEquals(SelectionAnswer(setOf(A, B), 2_000L), cache.selectionAnswerIn(TERM))
        assertEquals(setOf(B), takeOff(null, listed = ListedCourses(listOf(A), setOf(B), 3_000L)))
    }

    @Test
    fun `a newer answer that lists the course between the drop and the write keeps it`() = runTest {
        cache.saveCourses(listOf(fetched(A), fetched(B)), TERM, testSignIn())
        val holding = CompletableDeferred<Unit>()
        // Another fetch's write holds the courses as this one records its drop.
        val other = launch {
            cache.updateCourses(TERM, testSignIn()) { current, _ ->
                holding.complete(Unit)
                while (B !in dropped()) yield()
                cache.recordSelectionRoster(TERM, listOf(A, B), testSignIn(), answeredAt = 2_000L)
                current
            }
        }
        holding.await()

        assertEquals(emptySet<String>(), takeOff(null, listed = ListedCourses(listOf(A), setOf(B), 1_000L)))
        other.join()

        assertEquals(listOf(A, B), held())
        assertEquals(emptySet<String>(), dropped())
    }

    @Test
    fun `an answer older than a list that named only withdrawn courses is refused`() = runTest {
        cache.saveCourses(listOf(fetched(B)), TERM, testSignIn())
        takeOff(null, listed = ListedCourses(emptyList(), setOf(B), 2_000L))

        assertEquals(RecordedSelection.Refused, cache.recordSelectionRoster(TERM, listOf(B), testSignIn(), answeredAt = 1_000L))
        assertEquals(setOf(B), dropped())
    }

    /** The list is dated with its withdrawals, before its own courses are recorded. */
    @Test
    fun `an answer older than a list with a withdrawn course is refused, before that list is recorded too`() = runTest {
        cache.saveCourses(listOf(fetched(A), fetched(B)), TERM, testSignIn())
        cache.recordSelectionRoster(TERM, listOf(A, B), testSignIn(), answeredAt = 500L)
        takeOff(null, listed = ListedCourses(listOf(A), setOf(B), 2_000L))

        assertEquals(RecordedSelection.Refused, cache.recordSelectionRoster(TERM, listOf(A, B), testSignIn(), answeredAt = 1_000L))
        cache.recordSelectionRoster(TERM, listOf(A), testSignIn(), answeredAt = 2_000L)
        assertEquals(setOf(B), dropped())
        assertEquals(SelectionAnswer(setOf(A), 2_000L), cache.selectionAnswerIn(TERM))
    }

    /** The transcript is no answer of course selection's: the kept one keeps its own time, which `listsSince` reads. */
    @Test
    fun `a withdrawal only the transcript tells dates no kept answer`() = runTest {
        cache.recordSelectionRoster(TERM, listOf(A, B), testSignIn(), answeredAt = 500L)
        takeOff(withdrewB)
        assertEquals(SelectionAnswer(setOf(A), 500L), cache.selectionAnswerIn(TERM))
    }

    /** No list at all, a page that failed or drifted, clears nothing. */
    @Test
    fun `an empty list with nothing withdrawn takes nothing off`() = runTest {
        cache.saveCourses(listOf(fetched(A), fetched(B)), TERM, testSignIn())
        cache.recordSelectionRoster(TERM, listOf(A, B), testSignIn())

        for (none in listOf(null, ListedCourses(emptyList()))) assertEquals(emptySet<String>(), takeOff(null, listed = none))

        assertEquals(listOf(A, B), held())
        assertEquals(setOf(A, B), cache.selectionAnswerIn(TERM)?.courseNos)
    }

    @Test
    fun `nothing is written once the sign-in has ended`() = runTest {
        cache.saveCourses(listOf(fetched(A), fetched(B)), TERM, testSignIn())
        val series = SignInSeries()
        val ended = series.current
        series.end()

        takeOff(withdrewB, signIn = ended)

        assertEquals(listOf(A, B), held())
        assertEquals(emptySet<String>(), dropped())
    }

    @Test
    fun `the class table looks up no withdrawn course but one the list names`() {
        val cached = listOf(fetched(A), fetched(B))
        assertEquals(
            ClassTableTermSource.Selection(listOf(A, B)),
            ClassTableTermSource.of(TERM, listOf(A, B), withdrewB, servedBySelection = true, cached = cached),
        )
        assertEquals(
            ClassTableTermSource.Gaining(listOf(A)),
            ClassTableTermSource.of(TERM, emptyList(), withdrewB, servedBySelection = false, cached = cached),
        )
        // Withdrawn by the list, while the transcript on disk still says 成績未到.
        val stale = report(Triple(TERM, A, GradeStatus.PENDING), Triple(TERM, B, GradeStatus.PENDING))
        assertEquals(
            ClassTableTermSource.Gaining(listOf(A)),
            ClassTableTermSource.of(TERM, emptyList(), stale, servedBySelection = true, cached = cached, withdrawn = setOf(B)),
        )
        assertEquals(
            ClassTableTermSource.Unanswered,
            ClassTableTermSource.of(TERM, emptyList(), report(Triple(TERM, B, GradeStatus.WITHDREW)), servedBySelection = false, cached = cached),
        )
    }

    /** iOS `droppedCourseStaysOutOfTheFallback`: the list outranks the record, and a hand-add its drop. */
    @Test
    fun `the transcript adds no course recorded as dropped, as one kept from before the withdrawal still lists it`() = runTest {
        cache.saveCourses(listOf(fetched(A)), TERM, testSignIn())
        cache.saveSelectionDroppedNos(mapOf(TERM to listOf(B)), testSignIn())
        val before = report(Triple(TERM, A, GradeStatus.PENDING), Triple(TERM, B, GradeStatus.PENDING))
        suspend fun courseNos(listed: ListedCourses?) =
            TranscriptTerms.termFrom(listed?.enrolled, before, TERM, cache.loadCourses(TERM), takeOff(before, listed = listed))?.courseNos

        assertEquals(listOf(A), courseNos(null))
        assertEquals(listOf(A), courseNos(ListedCourses(emptyList())))
        assertEquals(listOf(A, B), courseNos(ListedCourses(listOf(A, B))))

        cache.saveCourses(listOf(fetched(A), addedHere(B)), TERM, testSignIn())
        assertEquals(listOf(A, B), courseNos(null))
    }

    @Test
    fun `a number the term lists as withdrawn and as a class is a class`() {
        val both = report(Triple(TERM, B, GradeStatus.WITHDREW), Triple(TERM, B, GradeStatus.GRADED), Triple("11501", A, GradeStatus.WITHDREW))
        assertEquals(setOf(A), TranscriptTerms.withdrawnNos(both, TERM))
    }

    private companion object {
        const val TERM = "1151"
        const val LATER = "1152"
        const val A = "XA0000001"
        const val B = "XB0000002"
        const val C = "XC0000003"
    }
}
