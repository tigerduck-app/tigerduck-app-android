package org.ntust.app.tigerduck.coursechanges

import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.data.CourseTombstoneKeys
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant

/**
 * The list the course-change POST asks with, read off the stores (iOS `CourseChangeList.current`,
 * signed-in-feeds spec "An imported class table"): the student's own courses of the current term,
 * then every class table drawn, imported or a pen pal's, by its current term alone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CourseChangeListsTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(context)
    private val calendar = AcademicCalendarStore(context, OkHttpClient(), prefs)
    private val dataCache = DataCache(context, calendar)
    private val signIn = SignInSeries().current
    private var pausesPenPals = false
    private val people = ImportedClassTableStore(
        { File(context.noBackupFilesDir, "imported.json") }, { "B11300000" }, Dispatchers.Unconfined, pausesPenPals = { pausesPenPals },
    )
    private var signedIn = true
    private val lists = CourseChangeLists(dataCache, people, calendar) { signedIn }
    private val term get() = dataCache.currentSemesterCode()

    private fun person(id: String, courseNos: List<String>, penPal: Boolean = false, placement: ImportedPerson.Placement = ImportedPerson.Placement.ROTATION) =
        ImportedPerson(
            id = id, studentId = "B1130000$id", nickname = "Person $id", importedAt = Instant.EPOCH, sharedAt = null,
            terms = listOf(ImportedPerson.Term(term, courseNos, emptyList()), ImportedPerson.Term("0991", listOf("PE1010003"), emptyList())),
            placement = placement,
            penPal = if (penPal) PenPalRecord(null, Instant.EPOCH, ALLOWS, ALLOWS) else null,
        )

    @Test
    fun `an imported class table's and a pen pal's courses of the current term are listed with the student's own`() = runBlocking {
        dataCache.saveCourses(listOf(Course("CS3001301", "Compilers"), Course("MA1010001", "Calculus", isManual = true)), term, signIn)
        people.update(signIn) { listOf(person("1", listOf("EE1010002")), person("2", listOf("CH1010004"), penPal = true)) }

        val list = lists.current()

        assertEquals(term, list.term)
        assertEquals(listOf("CH1010004", "CS3001301", "EE1010002", "MA1010001"), list.courses)
    }

    /** Plan T15: signed out, nothing is asked, so a class table imported then lists nothing either. */
    @Test
    fun `signed out, nothing is listed, not even an imported class table`() = runBlocking {
        people.update(signIn) { listOf(person("1", listOf("EE1010002"))) }
        signedIn = false

        assertEquals(emptyList<String>(), lists.current().courses)
    }

    /** As iOS's CanonicalCourseProvider, which leaves out the courses the student deleted. */
    @Test
    fun `a course the student deleted from the term is not listed, and the deletion asks again`() = runBlocking {
        dataCache.saveCourses(listOf(Course("CS3001301", "Compilers"), Course("MA1010001", "Calculus")), term, signIn)
        people.load()
        val changed = Channel<Unit>(Channel.UNLIMITED)
        val following = launch(Dispatchers.Unconfined) { lists.changes.collect { changed.send(it) } }

        dataCache.saveDeletedCourseNos(setOf(CourseTombstoneKeys.key(term, "MA1010001")), signIn)

        withTimeout(5_000) { changed.receive() }
        assertEquals(listOf("CS3001301"), lists.current().courses)
        following.cancel()
    }

    /** Risk 8 of the plan: a device whose own sync pauses its pen pals draws none, and asks for none of theirs. */
    @Test
    fun `a pen pal no class table draws is not listed`() = runBlocking {
        pausesPenPals = true
        people.update(signIn) { listOf(person("1", listOf("EE1010002")), person("2", listOf("CH1010004"), penPal = true)) }

        assertEquals(listOf("EE1010002"), lists.current().courses)
    }

    @Test
    fun `past the limit the class tables count in the switcher's order, the rotation first`() = runBlocking {
        val numbers = (0 until CourseChangeList.LIMIT).map { "CS%07d".format(it) }
        people.update(signIn) {
            listOf(
                person("1", listOf("EE1010002"), placement = ImportedPerson.Placement.OTHER),
                person("2", numbers, placement = ImportedPerson.Placement.ROTATION),
            )
        }

        assertEquals(numbers, lists.current().courses)
    }

    @Test
    fun `the list is asked again when the courses or the people change, and not for what was there before`() = runBlocking {
        people.load()
        val changed = Channel<Unit>(Channel.UNLIMITED)
        val following = launch(Dispatchers.Unconfined) { lists.changes.collect { changed.send(it) } }

        dataCache.saveCourses(listOf(Course("CS3001301", "Compilers")), term, signIn)
        withTimeout(5_000) { changed.receive() }
        people.update(signIn) { listOf(person("1", listOf("EE1010002"))) }
        withTimeout(5_000) { changed.receive() }

        assertTrue("one change each", changed.tryReceive().isFailure)
        following.cancel()
    }

    private companion object {
        val ALLOWS = PenPalAllows(latestClassTable = true, pastClassTables = true, clubs = false, assignments = false)
    }
}
