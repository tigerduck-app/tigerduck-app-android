package org.ntust.app.tigerduck.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.CreditSummary
import org.ntust.app.tigerduck.data.model.GradeStatus
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.ListedCourses
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.sync.reconcile.owesWithdrawn
import org.ntust.app.tigerduck.util.JvmContext

/** The courses [WithdrawnCourses] took off their term, kept for a class table that shows them, over the app's own files. Made-up courses. */
class WithdrawnCourseRowsTest {

    private val context = JvmContext()
    private val series = SignInSeries()
    private val signIn = series.current
    private val cache = newCache()
    private val rows get() = cache.withdrawnRows

    private fun newCache() = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), AppPreferences(context)))

    private fun course(no: String) = Course.fromSchedule(no, "Course $no", classroom = "T4-501", schedule = mapOf(2 to listOf("3")), moodleIdNumber = "$TERM$no")

    private fun holding(vararg courses: Course) = runBlocking { cache.saveCourses(courses.toList(), TERM, signIn) }

    private suspend fun takeOff(enrolled: List<String>, withdrawn: Set<String> = emptySet(), waiting: Set<String> = emptySet()) {
        val listed = ListedCourses(enrolled, withdrawn)
        // In the order the app's fetches do.
        val _ = WithdrawnCourses.takeOff(cache, TERM, listed, null, signIn, listed.readAtMs) { waiting }
        val _ = cache.recordSelectionRoster(TERM, enrolled, signIn, listed.readAtMs)
    }

    private suspend fun shown() = rows.shownIn(TERM).map { it.courseNo }

    @Test
    fun `a course taken off the term is kept as the term held it, past the process`() = runBlocking {
        holding(course(A), course(B).copy(customColorHex = "#112233"))

        takeOff(listOf(A), setOf(B))
        takeOff(listOf(A), setOf(B))

        assertEquals(listOf(A), cache.loadCourses(TERM).map { it.courseNo })
        assertEquals(listOf(course(B).copy(customColorHex = "#112233")), rows.shownIn(TERM))
        assertEquals(listOf(B), newCache().withdrawnRows.shownIn(TERM).map { it.courseNo })
    }

    @Test
    fun `one only the transcript says is kept too`() = runBlocking {
        holding(course(A), course(B))
        val report = ScoreReport(
            student = "", currentTerm = "", rankings = emptyList(),
            courses = listOf(CourseGrade(term = TERM, code = B, name = B, status = GradeStatus.WITHDREW)), creditSummary = CreditSummary.EMPTY,
        )

        val _ = WithdrawnCourses.takeOff(cache, TERM, null, report, signIn, 1L) { emptySet() }

        assertEquals(listOf(B), shown())
    }

    @Test
    fun `one the term never held is neither shown nor sent until looked up, and asked for again without an answer`() = runBlocking {
        holding(course(A))
        takeOff(listOf(A), setOf(B))
        assertEquals(emptyList<String>(), shown())
        assertEquals(emptyList<Course>(), rows.toUpload(TERM))

        rows.lookUpMissing(TERM, signIn) { null }
        assertEquals(emptyList<String>(), shown())
        rows.lookUpMissing(TERM, signIn, ::course)
        rows.lookUpMissing(TERM, signIn) { error("$it is known by now") }

        assertEquals(listOf(course(B)), rows.shownIn(TERM))
    }

    @Test
    fun `the class table looks them up only once it shows them and no fetch runs`() = runBlocking {
        holding(course(A))
        takeOff(listOf(A), setOf(B))
        val shows = MutableStateFlow(false)
        val loading = MutableStateFlow(true)
        val asked = mutableListOf<String>()
        val looking = launch { rows.lookUpShown(MutableStateFlow(TERM), shows, loading, { signIn }) { term, no -> asked += "$term $no"; course(no) } }

        repeat(20) { kotlinx.coroutines.yield() }
        shows.value = true
        repeat(20) { kotlinx.coroutines.yield() }
        assertEquals("while off, and while a fetch runs", emptyList<String>(), asked)
        loading.value = false
        val _ = withTimeout(10_000) { rows.shown(MutableStateFlow(TERM), shows).first { it.on(TERM)?.isNotEmpty() == true } }

        assertEquals(listOf("$TERM $B"), asked)
        looking.cancel()
    }

    @Test
    fun `a course listed as taken again is withdrawn no more, and a list that says nothing of one keeps it`() = runBlocking {
        holding(course(A), course(B), course(C))
        takeOff(listOf(A), setOf(B, C))

        takeOff(listOf(A, B))
        holding(course(A))

        assertEquals(listOf(C), shown())
    }

    @Test
    fun `an answer older than the term's takes no course back`() = runBlocking {
        holding(course(A), course(B))
        takeOff(listOf(A), setOf(B))

        val _ = cache.recordSelectionRoster(TERM, listOf(A, B), signIn, answeredAt = 1L)

        holding(course(A))
        assertEquals(listOf(B), shown())
    }

    @Test
    fun `a course added by hand, or waiting to be told, is not kept`() = runBlocking {
        holding(course(A), Course(courseNo = B, courseName = "Here", isManual = true), course(C), course(D))

        takeOff(listOf(A), setOf(B, C, D), waiting = setOf(C))

        holding(course(A))
        assertEquals(listOf(D), shown())
    }

    @Test
    fun `nothing is written once the sign-in ended, and the wipe takes the courses`() = runBlocking {
        holding(course(A), course(B))
        takeOff(listOf(A), setOf(B))
        cache.clearAllUserData()
        assertEquals(emptyList<String>(), shown())

        holding(course(A), course(B))
        series.end()
        takeOff(listOf(A), setOf(B))
        rows.follow(TERM, listOf(course(C)), signIn)
        assertEquals(emptyList<String>(), shown())
    }

    @Test
    fun `a hidden one is shown no more and still sent, and one added again is neither`() = runBlocking {
        holding(course(A), course(B), course(C))
        takeOff(listOf(A), setOf(B, C))

        cache.hideDeletedCourse(B, TERM, null, signIn)
        assertEquals(listOf(C), shown())
        assertEquals(listOf(B, C), rows.toUpload(TERM).map { it.courseNo })

        holding(course(A), course(C).copy(isManual = true, moodleIdNumber = null))
        assertEquals(emptyList<String>(), shown())
        assertEquals(listOf(B), rows.toUpload(TERM).map { it.courseNo })
    }

    @Test
    fun `the class table draws the term it is on, and nobody's while the switch is off`() = runBlocking {
        holding(course(A), course(B))
        takeOff(listOf(A), setOf(B))
        val shows = MutableStateFlow(true)
        suspend fun now() = rows.shown(MutableStateFlow(TERM), shows).first { it.semester == TERM }

        assertEquals(listOf(B), now().on(TERM)?.map { it.courseNo })
        assertEquals("never on another term, which it is not read for", emptyList<Course>(), now().on("1142"))
        shows.value = false
        assertNull(now().on(TERM))
    }

    @Test
    fun `what a pull brings joins but for the term's own courses, whose mark goes`() = runBlocking {
        holding(course(A), course(B))
        takeOff(listOf(A), setOf(B, D))

        rows.follow(TERM, listOf(course(A), course(C), course(D)), signIn)
        assertEquals("with the details of the one known by its number", listOf(B, C, D), shown().sorted())

        holding(course(A), course(B))
        rows.follow(TERM, emptyList(), signIn)
        holding(course(A))
        assertEquals("taken again by the pull, then dropped as any course is", listOf(C, D), shown().sorted())
    }

    @Test
    fun `a reset of the term forgets them, and another term's stay`() = runBlocking {
        holding(course(A), course(B))
        takeOff(listOf(A), setOf(B))
        rows.follow("1142", listOf(course(C)), signIn)

        rows.forget(TERM, signIn)

        assertEquals(emptyList<String>(), shown())
        assertEquals(listOf(C), rows.shownIn("1142").map { it.courseNo })
    }

    @Test
    fun `a pull owes the backend nothing while the switch is off`() = runBlocking {
        holding(course(B))
        takeOff(listOf(A), setOf(B))

        assertTrue(!cache.owesWithdrawn(TERM, emptyList(), withdrawn = emptyList()))
    }

    private companion object {
        const val TERM = "1151"
        const val A = "XA1000001"
        const val B = "XB1000002"
        const val C = "XC1000003"
        const val D = "XD1000004"
    }
}
