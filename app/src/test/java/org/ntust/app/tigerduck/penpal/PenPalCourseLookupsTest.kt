package org.ntust.app.tigerduck.penpal

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalRefreshTest.Companion.allows
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.HUA
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import java.io.File
import java.time.Instant

/**
 * The course details of a pen pal's class table, which carries course numbers alone, looked up as
 * iOS's PenPalCourseLookups does: each term of a class table as read once while the app runs,
 * again only after a failure, and only for the numbers whose details are missing.
 */
class PenPalCourseLookupsTest {

    private val context: Context = JvmContext()
    private val list = ImportedClassTableStore({ File(context.noBackupFilesDir, "imported_class_tables.json") }, { "B11300000" }, Dispatchers.Unconfined)
    private val signIn = SignInSeries().current

    /** Each lookup's course numbers, and what the school answers: the courses it lists, or null for a failure. */
    private val asked = mutableListOf<List<String>>()
    private var answer: suspend (List<String>) -> List<Course>? = { nos -> nos.filter { it != MATH }.map(::course) }

    /** The language the school is asked in. */
    private var language = "zh"

    private val lookups = PenPalCourseLookups(
        store = list,
        lookUpTerm = { semester, nos ->
            assertEquals("1151", semester)
            asked += nos
            answer(nos)
        },
        currentTerm = { "1151" },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        language = { language },
    )

    private val people get() = list.tables.value.people

    private fun holding(vararg people: ImportedPerson) = runBlocking { list.update(signIn) { people.toList() } }

    private fun lookedUp(mayRead: () -> Boolean = { true }) = runBlocking { lookups.lookUpCurrentTerm(signIn, mayRead).join() }

    @Test
    fun `a pen pal's current term is looked up once while the app runs, though the school lists not every course`() {
        holding(penPal(MING))

        lookedUp()
        lookedUp()

        assertEquals(listOf(listOf(DATA, MATH)), asked)
        val term = people.single().terms.single { it.semester == "1151" }
        assertEquals(listOf(DATA, MATH), term.courseNos)
        assertEquals(listOf(DATA), term.courses.map { it.courseNo })
        assertTrue("a number the school does not list stays without details", people.single().lacksDetails("1151"))
    }

    @Test
    fun `a lookup that failed is made again`() {
        holding(penPal(MING))
        answer = { null }
        lookedUp()
        answer = { nos -> nos.map(::course) }

        lookedUp()

        assertEquals(listOf(listOf(DATA, MATH), listOf(DATA, MATH)), asked)
        assertFalse(people.single().lacksDetails("1151"))
    }

    @Test
    fun `a class table read again is looked up again, for the numbers still missing`() {
        holding(penPal(MING))
        lookedUp()

        holding(people.single().copy(importedAt = AT.plusSeconds(60)))
        lookedUp()

        assertEquals(listOf(listOf(DATA, MATH), listOf(MATH)), asked)
        assertEquals("the details held stay", listOf(DATA), people.single().terms.single().courses.map { it.courseNo })
    }

    private fun names() = people.single().terms.first { it.semester == "1151" }.courses.map { it.courseName }

    private fun lookedUpAgain() = runBlocking { lookups.lookUpAgain(signIn) { true }.join() }

    @Test
    fun `a change of the language looks the whole term up again, and a course the school does not answer keeps its details`() {
        holding(penPal(MING))
        answer = { nos -> nos.map(::course) }
        lookedUp()
        answer = { nos -> nos.filter { it == DATA }.map { Course.fromSchedule(it, "English $it", schedule = mapOf(2 to listOf("3"))) } }

        language = "en"
        lookedUpAgain()

        assertEquals(listOf(DATA, MATH), asked.last())
        assertEquals(listOf("English $DATA", "Course $MATH"), names())
        lookedUp()
        assertEquals("once a change", 2, asked.size)
    }

    @Test
    fun `a lookup after a language change that failed is made again at the next one of the term`() {
        holding(penPal(MING))
        answer = { nos -> nos.map(::course) }
        lookedUp()
        answer = { null }
        language = "en"
        lookedUpAgain()
        assertEquals("the details held stay", listOf("Course $DATA", "Course $MATH"), names())
        answer = { nos -> nos.map { Course.fromSchedule(it, "English $it", schedule = mapOf(2 to listOf("3"))) } }

        lookedUp()

        assertEquals(listOf("English $DATA", "English $MATH"), names())
    }

    /** The app closed after the language changed, before an older term was opened: the process forgets, the file does not. */
    @Test
    fun `after a restart, a term looked up in another language is looked up again as it is drawn`() = runBlocking {
        fun started() = PenPalCourseLookups(
            ImportedClassTableStore({ File(context.noBackupFilesDir, "imported_class_tables.json") }, { "B11300000" }, Dispatchers.Unconfined),
            { _, nos -> asked += nos; nos.map { Course.fromSchedule(it, "$language $it", schedule = mapOf(2 to listOf("3"))) } },
            { "1142" }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { language },
        )
        holding(penPal(MING))
        started().lookUp(MING, "1151", signIn).join()
        assertEquals(1, asked.size)
        started().lookUp(MING, "1151", signIn).join()
        assertEquals("the same language asks nothing", 1, asked.size)

        language = "en"
        started().lookUp(MING, "1151", signIn).join()

        assertEquals(listOf(DATA, MATH), asked.last())
        val reread = ImportedClassTableStore({ File(context.noBackupFilesDir, "imported_class_tables.json") }, { "B11300000" }, Dispatchers.Unconfined)
        assertEquals(listOf("en $DATA", "en $MATH"), reread.load().people.single().terms.single().courses.map { it.courseName })
    }

    /** A file from before the language was kept: not looked up again for that, but still at a change. */
    @Test
    fun `details of an unknown language stay until the language changes while the app runs`() {
        val told = penPal(MING).let { it.copy(terms = it.terms.map { term -> term.copy(courses = term.courseNos.map(::course)) }) }
        holding(told)
        lookedUp()
        assertEquals(emptyList<List<String>>(), asked)

        answer = { nos -> nos.map(::course) }
        language = "en"
        lookedUpAgain()
        assertEquals(1, asked.size)
    }

    @Test
    fun `a term not on screen waits for its next drawing to be looked up in the new language`() = runBlocking {
        val spring = penPal(MING).let { it.copy(terms = it.terms.map { term -> term.copy(semester = "1142") }) }
        holding(spring)
        answer = { nos -> nos.map(::course) }
        val bySemester = mutableListOf<String>()
        val lookups = PenPalCourseLookups(list, { semester, nos -> bySemester += semester; answer(nos) }, { "1151" }, CoroutineScope(Dispatchers.Unconfined), { language })
        lookups.lookUp(MING, "1142", signIn).join()
        holding(people.single().copy(terms = people.single().terms + ImportedPerson.Term("1141", listOf(DATA), listOf(course(DATA)))))

        language = "en"
        lookups.lookUpAgain(signIn) { true }.join()
        assertEquals("the term drawn last", listOf("1142", "1142"), bySemester)

        lookups.lookUp(MING, "1141", signIn).join()
        assertEquals(listOf("1142", "1142", "1141"), bySemester)
    }

    @Test
    fun `forgetting the account looks every term up again`() {
        holding(penPal(MING))
        lookedUp()

        lookups.forget()
        lookedUp()

        assertEquals(2, asked.size)
    }

    @Test
    fun `a pen pal removed while their lookup runs is left out, with no failure`() = runBlocking {
        holding(penPal(MING))
        val answered = CompletableDeferred<List<Course>?>()
        answer = { answered.await() }
        val job = lookups.lookUpCurrentTerm(signIn) { true }

        list.update(signIn) { emptyList() }
        answered.complete(listOf(course(DATA)))
        job.join()

        assertFalse(job.isCancelled)
        assertTrue(people.isEmpty())
    }

    @Test
    fun `only pen pals are looked up, only the current term, and only while their reads may go`() {
        val imported = penPal(HUA).copy(penPal = null)
        val lastTerm = penPal(MING).let { it.copy(terms = it.terms.map { term -> term.copy(semester = "1142") }) }
        holding(imported, lastTerm)
        lookedUp()
        assertEquals(emptyList<List<String>>(), asked)

        holding(penPal(MING))
        lookedUp(mayRead = { false })
        assertEquals(emptyList<List<String>>(), asked)
    }

    @Test
    fun `nothing is looked up or saved for a sign-in that ended`() {
        holding(penPal(MING))
        val ended = SignInSeries().apply { end() }.current

        runBlocking { lookups.lookUpCurrentTerm(ended) { true }.join() }
        runBlocking { lookups.lookUp(MING, "1151", ended).join() }

        assertEquals(emptyList<List<String>>(), asked)
        assertTrue(people.single().terms.single().courses.isEmpty())
    }

    @Test
    fun `a term asked for is looked up on its own, once`() = runBlocking {
        val spring = penPal(MING).let { it.copy(terms = it.terms.map { term -> term.copy(semester = "1142") }) }
        holding(spring)
        answer = { nos -> nos.map(::course) }
        val springLookups = PenPalCourseLookups(list, { _, nos -> asked += nos; answer(nos) }, { "1151" }, CoroutineScope(Dispatchers.Unconfined), { language })

        springLookups.lookUp(MING, "1142", signIn).join()
        springLookups.lookUp(MING, "1142", signIn).join()

        assertEquals(listOf(listOf(DATA, MATH)), asked)
        assertFalse(people.single().lacksDetails("1142"))
    }

    private companion object {
        const val DATA = "CS1010001"
        const val MATH = "MA1010001"
        val AT: Instant = Instant.ofEpochMilli(1_796_780_700_000)

        fun course(courseNo: String) = Course.fromSchedule(courseNo, "Course $courseNo", schedule = mapOf(2 to listOf("3")))

        fun penPal(id: String) = ImportedPerson(
            id = id, studentId = "B11300009", nickname = "王小明", importedAt = AT, sharedAt = null,
            terms = listOf(ImportedPerson.Term("1151", listOf(DATA, MATH), emptyList())),
            penPal = PenPalRecord(name = "王小明", pairedAt = AT, allowsMe = allows(), iAllow = allows()),
        )
    }
}
