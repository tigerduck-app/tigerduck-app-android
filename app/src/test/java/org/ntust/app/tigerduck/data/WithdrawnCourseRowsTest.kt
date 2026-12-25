package org.ntust.app.tigerduck.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignInSeries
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

    private suspend fun shown() = rows.toUpload(TERM).map { it.courseNo }

    @Test
    fun `a course taken off the term is kept as the term held it, past the process`() = runBlocking {
        holding(course(A), course(B).copy(customColorHex = "#112233"))

        takeOff(listOf(A), setOf(B))
        takeOff(listOf(A), setOf(B))

        assertEquals(listOf(A), cache.loadCourses(TERM).map { it.courseNo })
        assertEquals(listOf(course(B).copy(customColorHex = "#112233")), rows.toUpload(TERM))
        assertEquals(listOf(B), newCache().withdrawnRows.toUpload(TERM).map { it.courseNo })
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

        rows.lookUp(TERM, signIn) { null }
        assertEquals(emptyList<String>(), shown())
        rows.lookUp(TERM, signIn) { course(it.courseNo) }
        rows.lookUp(TERM, signIn) { null }

        assertEquals(listOf(course(B)), rows.toUpload(TERM))
    }

    @Test
    fun `the class table looks them up only once it shows them and no fetch runs`() = runBlocking {
        holding(course(A))
        takeOff(listOf(A), setOf(B))
        val shows = MutableStateFlow(false)
        val loading = MutableStateFlow(true)
        val asked = mutableListOf<String>()
        val looking = launch { rows.lookUpShown(MutableStateFlow(TERM), shows, loading, emptyFlow(), { signIn }) { term, row -> asked += "$term ${row.courseNo}"; course(row.courseNo) } }

        repeat(20) { kotlinx.coroutines.yield() }
        shows.value = true
        repeat(20) { kotlinx.coroutines.yield() }
        assertEquals("while off, and while a fetch runs", emptyList<String>(), asked)
        loading.value = false
        val _ = withTimeout(10_000) { rows.shown(MutableStateFlow(TERM), shows).first { it.on(TERM).isNotEmpty() } }

        // Long enough for a second one, were the first's own write to ask for it.
        kotlinx.coroutines.delay(300)
        looking.cancel()
        assertEquals(listOf("$TERM $B"), asked)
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
    fun `one deleted from the class table is neither shown nor sent, whatever lists it, until the term is reset`() = runBlocking {
        suspend fun drawn() = rows.shown(MutableStateFlow(TERM), MutableStateFlow(true)).first { it.semester == TERM }.on(TERM).map { it.courseNo }
        holding(course(A), course(B), course(C))
        takeOff(listOf(A), setOf(B, C))

        cache.hideDeletedCourse(B, TERM, null, signIn)
        assertEquals(listOf(C) to listOf(C), drawn() to shown())
        suspend fun stored() = cache.loadWithdrawnRows()?.get(TERM)?.map { it?.courseNo }
        assertEquals("its row goes with it", listOf(C), stored())

        // The school's next list still names it, and so does another device's mark.
        takeOff(listOf(A), setOf(B, C))
        assertEquals("kept by no fetch", listOf(C), stored())
        rows.follow(TERM, listOf(course(B)), signIn)
        assertEquals("nor by a pull", listOf(C), stored())
        assertEquals(listOf(C) to listOf(C), drawn() to shown())

        val _ = org.ntust.app.tigerduck.ui.screen.classtable.ClassTableTermReset(cache).run(TERM, signIn) {}
        assertEquals(emptyList<String>(), shown())
        takeOff(listOf(A), setOf(B, C))
        rows.lookUp(TERM, signIn) { course(it.courseNo) }
        assertEquals(listOf(B, C), shown())
    }

    /** One the term holds again is not withdrawn from; taken off by hand, it is as the school's list says. */
    @Test
    fun `one added again by hand is neither shown nor sent while the term holds it`() = runBlocking {
        holding(course(A), course(B))
        takeOff(listOf(A), setOf(B))

        holding(course(A), course(B).copy(isManual = true, moodleIdNumber = null))
        assertEquals(emptyList<String>() to emptyList<Course>(), shown() to rows.toUpload(TERM))

        holding(course(A))
        assertEquals(listOf(B), shown())
    }

    /** An older fetch may get to its keep once a newer list has the course taken again. */
    @Test
    fun `one the drop list no longer holds is not kept`() = runBlocking {
        val held = listOf(course(A), course(B))
        cache.saveCourses(held, TERM, signIn)
        takeOff(listOf(A), setOf(B))
        assertEquals(listOf(B), cache.loadSelectionDroppedNos()[TERM])
        // The newer list, come to the rows while another write has them: the drop list is clear by then,
        // so a keep getting in ahead of it finds nothing to keep.
        val writing = CompletableDeferred<Unit>()
        val other = launch { rows.update(TERM, signIn) { writing.await(); it } }
        val newer = launch { val _ = cache.recordSelectionRoster(TERM, listOf(A, B), signIn) }
        try {
            withTimeout(5_000) { while (cache.loadSelectionDroppedNos()[TERM] != null) kotlinx.coroutines.delay(5) }
        } finally {
            writing.complete(Unit)
            other.join()
            newer.join()
        }

        rows.keep(TERM, setOf(B), held, signIn)

        assertNull(cache.loadWithdrawnRows()?.get(TERM))
    }

    /** As a fetch does for the term's own courses, so a name follows the app's language. */
    @Test
    fun `the class table looks one up again after each fetch and each turn of the abbreviations, and keeps what the student picked`() = runBlocking {
        holding(course(A), course(B).copy(customColorHex = "#112233"))
        takeOff(listOf(A), setOf(B))
        val loading = MutableStateFlow(false)
        var language = "zh"
        val labels = MutableSharedFlow<Unit>()
        var lookups = 0
        val looking = launch {
            rows.lookUpShown(MutableStateFlow(TERM), MutableStateFlow(true), loading, labels, { signIn }) { _, row ->
                lookups++
                row.copy(courseName = "$B $language", customColorHex = null)
            }
        }
        // One lookup for each thing that asks for one, and none for its own write: each is let settle first.
        suspend fun settled(expected: Int) {
            kotlinx.coroutines.delay(300)
            assertEquals(expected, lookups)
        }
        suspend fun named(name: String) = withTimeout(5_000) { rows.shown(MutableStateFlow(TERM), MutableStateFlow(true)).first { it.on(TERM).singleOrNull()?.courseName == name } }

        try {
            val _ = named("$B zh")
            settled(1)
            language = "en"
            loading.value = true
            repeat(20) { kotlinx.coroutines.yield() }
            loading.value = false

            assertEquals("#112233", named("$B en").on(TERM).single().customColorHex)
            settled(2)
            language = "en, short"
            labels.emit(Unit)
            val _ = named("$B en, short")
            settled(3)
        } finally {
            looking.cancel()
        }
    }

    @Test
    fun `the class table draws the term it is on, and nobody's while the switch is off`() = runBlocking {
        holding(course(A), course(B))
        takeOff(listOf(A), setOf(B))
        val shows = MutableStateFlow(true)
        suspend fun now() = rows.shown(MutableStateFlow(TERM), shows).first { it.semester == TERM }

        assertEquals(listOf(B), now().on(TERM).map { it.courseNo })
        assertEquals("never on another term, which it is not read for", emptyList<Course>(), now().on("1142"))
        shows.value = false
        assertEquals(emptyList<Course>(), now().on(TERM))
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
        assertEquals(listOf(C), rows.toUpload("1142").map { it.courseNo })
    }

    private companion object {
        const val TERM = "1151"
        const val A = "XA1000001"
        const val B = "XB1000002"
        const val C = "XC1000003"
        const val D = "XD1000004"
    }
}
