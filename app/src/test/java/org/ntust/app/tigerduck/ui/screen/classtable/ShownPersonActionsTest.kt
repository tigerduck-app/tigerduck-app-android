package org.ntust.app.tigerduck.ui.screen.classtable

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableChange
import org.ntust.app.tigerduck.penpal.ClassTableListEdits
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalPreferences
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import java.time.Instant

/**
 * A pull to refresh on someone else's class table (iOS ClassTableView.swift:92-100 and
 * ShownPersonModel): the pen pals are read first, then the term on screen is looked up again as the
 * read left it, and a person the read or the lookup took away is no failure. A pen pal's term on
 * screen is looked up when its details are missing (iOS ClassTableViewModel.reloadFromCache).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ShownPersonActionsTest {

    private val context = JvmContext()
    private val store = ImportedClassTableStore({ ImportedClassTableStore.fileIn(context) }, { "B11300000" }, Dispatchers.Unconfined)
    private val signIn = SignInSeries().current

    /** What ran, in order: "read", "request read", "lookup <numbers>", "pen pal <id> <term>". */
    private val ran = mutableListOf<String>()

    /** What the pen pals' read does to the list. */
    private var onRead: suspend () -> Unit = {}

    /** What the school answers a lookup: the courses, or null for a failure. */
    private var lookup: suspend (List<String>) -> List<Course>? = { nos -> nos.map { Course(courseNo = it, courseName = "Looked up $it") } }

    private val nickname = MutableStateFlow("")

    private val preferences = PenPalPreferences(
        context.getSharedPreferences("pen_pals", android.content.Context.MODE_PRIVATE), store, covers = { it.isDemo },
    )
    private val syncs = mutableListOf<SignIn>()
    private val edits = ClassTableListEdits(store, { preferences }, { syncs += it })

    private val actions = ShownPersonActions(
        store = store,
        lookUpTerm = { _, nos, _, _ -> ran += "lookup ${nos.joinToString()}"; lookup(nos) },
        read = { assertEquals(signIn, it); ran += "read"; onRead() },
        requestRead = { assertEquals(signIn, it); ran += "request read" },
        lookUpPenPal = { id, term, _ -> ran += "pen pal $id $term" },
        ownNickname = nickname,
        edits = edits,
    )

    private val switches = PenPalAllows(latestClassTable = true, pastClassTables = true, clubs = false, assignments = false)

    private fun person(id: String, courseNos: List<String>, penPal: Boolean, importedAt: Instant = Instant.EPOCH) = ImportedPerson(
        id = id, studentId = "B1130000${id.length}", nickname = id, importedAt = importedAt, sharedAt = null,
        terms = listOf(ImportedPerson.Term("1151", courseNos, emptyList())),
        penPal = if (penPal) PenPalRecord(id, Instant.EPOCH, switches, switches) else null,
    )

    private val lin = person(LIN, listOf("MA1010001"), penPal = true)

    private fun holding(vararg people: ImportedPerson) = runBlocking { store.update(signIn) { people.toList() } }

    /** The class table page with [id]'s on screen, on 1151, as the store holds them now. */
    private fun shown(id: String?): () -> ShownClassTable =
        { shownTableOf(emptyList(), "1151", listOf("1151"), ImportedClassTables(store.tables.value.people, id), DisplayedTable(id, "1151", 1), "1151") }

    private fun problems(of: ShownPersonActions = actions, during: suspend () -> Unit): List<ImportedTableProblem> = runBlocking {
        val seen = mutableListOf<ImportedTableProblem>()
        val watching = launch(Dispatchers.Unconfined) { of.problems.collect { seen += it } }
        during()
        watching.cancel()
        seen
    }

    @Test
    fun `a pull on a pen pal's class table reads the pen pals, then looks up the term as the read left it`() {
        holding(lin)
        onRead = { holding(person(LIN, listOf("MA1010001", "EE1010002"), penPal = true, importedAt = Instant.ofEpochSecond(60))) }

        val problems = problems { actions.refresh(shown(LIN), signIn) }

        assertEquals(listOf("read", "lookup MA1010001, EE1010002"), ran)
        assertEquals(emptyList<ImportedTableProblem>(), problems)
        assertEquals(listOf("MA1010001", "EE1010002"), store.tables.value.people.single().courses("1151").map { it.courseNo })
        assertFalse(actions.isRefreshing.value)
    }

    @Test
    fun `a pull looks up the term it was made on, though another is picked while the read is out`() {
        holding(lin.copy(terms = lin.terms + ImportedPerson.Term("1142", listOf("EE1010002"), emptyList())))
        var semester = "1151"
        onRead = { semester = "1142" }
        val shown = {
            shownTableOf(
                emptyList(), semester, listOf("1151", "1142"),
                ImportedClassTables(store.tables.value.people, LIN), DisplayedTable(LIN, semester, 1), "1151",
            )
        }

        problems { actions.refresh(shown, signIn) }

        assertEquals(listOf("read", "lookup MA1010001"), ran)
    }

    @Test
    fun `a pull refreshes the class table it was made on, though another is shown while the read is out`() {
        val ming = person("ming", listOf("CS1010001"), penPal = false)
        holding(lin, ming)
        var on: String? = LIN
        for (next in listOf("ming", null)) {
            ran.clear()
            on = LIN
            onRead = { on = next }
            assertEquals(emptyList<ImportedTableProblem>(), problems { actions.refresh({ shown(on)() }, signIn) })
            assertEquals(listOf("read", "lookup MA1010001"), ran)
        }
    }

    @Test
    fun `a pull on an imported class table follows it to the pen pal the read put in its place`() {
        val imported = person("import", listOf("CS1010001"), penPal = false)
        holding(imported)
        onRead = { holding(person(LIN, listOf("CS1010001"), penPal = true).copy(studentId = imported.studentId)) }

        problems { actions.refresh(shown("import"), signIn) }

        assertEquals(listOf("read", "lookup CS1010001"), ran)
        assertEquals(listOf("Looked up CS1010001"), store.tables.value.people.single().courses("1151").map { it.courseName })
    }

    @Test
    fun `a pull whose sign-in ends while the read is out looks nothing up`() {
        val series = SignInSeries()
        val before = series.current
        holding(lin)
        val ending = ShownPersonActions(
            store, { _, nos, _, _ -> ran += "lookup ${nos.joinToString()}"; null }, { ran += "read"; series.end() }, {}, { _, _, _ -> },
            emptyFlow(), edits = edits,
        )

        assertEquals(emptyList<ImportedTableProblem>(), problems(ending) { ending.refresh(shown(LIN), before) })
        assertEquals(listOf("read"), ran)
    }

    @Test
    fun `a lookup that fails is not told over another person's class table`() {
        val ming = person("ming", listOf("CS1010001"), penPal = false)
        holding(lin, ming)
        var on = LIN
        lookup = { on = "ming"; null }

        assertEquals(emptyList<ImportedTableProblem>(), problems { actions.refresh({ shown(on)() }, signIn) })
    }

    @Test
    fun `a pen pal the read took away is neither looked up nor a failure`() {
        holding(lin)
        onRead = { holding() }

        val problems = problems { actions.refresh(shown(LIN), signIn) }

        assertEquals(listOf("read"), ran)
        assertEquals(emptyList<ImportedTableProblem>(), problems)
    }

    @Test
    fun `a lookup that fails for a person gone meanwhile is no failure, and for one still here it is`() {
        holding(lin)
        lookup = { holding(); null }
        assertEquals(emptyList<ImportedTableProblem>(), problems { actions.refresh(shown(LIN), signIn) })

        val ming = person("ming", listOf("CS1010001"), penPal = false)
        holding(ming)
        lookup = { null }
        assertEquals(listOf(ImportedTableProblem.LOOKUP_FAILED), problems { actions.refresh(shown("ming"), signIn) })
    }

    @Test
    fun `a lookup that lands after the sign-in ended keeps nothing`() {
        val series = SignInSeries()
        val before = series.current
        holding(lin)
        val ended = ShownPersonActions(store, { _, nos, _, _ -> series.end(); nos.map { Course(courseNo = it, courseName = "Late") } }, {}, {}, { _, _, _ -> }, emptyFlow(), edits = edits)

        runBlocking { ended.refresh(shown(LIN), before) }

        assertEquals(emptyList<Course>(), store.tables.value.people.single().courses("1151"))
    }

    @Test
    fun `a pull in the demo reads the pen pals and asks the school to look nothing up`() {
        val demo = SignInSeries(demo = true).current
        val inDemo = ShownPersonActions(
            store, { _, nos, _, _ -> ran += "lookup ${nos.joinToString()}"; null }, { ran += "read" }, {}, { _, _, _ -> }, emptyFlow(),
            demo = DemoPenPals()::covers, edits = edits,
        )
        holding(lin, person("ming", listOf("CS1010001"), penPal = false))

        // As iOS ShownPersonModel.refresh(semester:for:) guards: the demo has no school to ask.
        for (id in listOf(LIN, "ming")) assertEquals(emptyList<ImportedTableProblem>(), problems(inDemo) { inDemo.refresh(shown(id), demo) })

        assertEquals(listOf("read", "read"), ran)
        assertFalse(inDemo.isRefreshing.value)
    }

    @Test
    fun `a rename from the class table's menu records a pen pal's nickname in the pen_pals document, and sends it`() {
        holding(lin)

        runBlocking { actions.rename(LIN, "阿林", signIn) }

        assertEquals("阿林", store.tables.value.people.single().nickname)
        assertEquals("阿林", preferences.stored.value.penPals.getValue(LIN).nickname?.value)
        assertEquals(listOf(signIn), syncs)
    }

    @Test
    fun `a rename or a deletion under an ended sign-in changes nothing, and a deletion never takes a pen pal`() {
        val ming = person("ming", listOf("CS1010001"), penPal = false)
        holding(lin, ming)
        val ended = SignInSeries().apply { end() }.current

        val problems = problems {
            actions.rename(LIN, "阿林", ended)
            actions.delete("ming", ended)
            actions.delete(LIN, signIn)
        }

        assertEquals(listOf(LIN, "ming"), store.tables.value.people.map { it.id })
        assertEquals(listOf(LIN, "ming"), store.tables.value.people.map { it.nickname })
        assertEquals(emptyList<ImportedTableProblem>(), problems)
        assertEquals(emptyList<SignIn>(), syncs)
        assertEquals(ImportedClassTableChange.SAVED, runBlocking { edits.delete("ming", signIn) })
    }

    @Test
    fun `a pull on the user's own class table asks for a read of the pen pals and looks nothing up`() {
        actions.requestPenPalRead(signIn)

        assertEquals(listOf("request read"), ran)
    }

    @Test
    fun `a pen pal's term on screen is looked up at each person, term or read shown, and no one else's`() = runTest {
        val ming = person("ming", listOf("CS1010001"), penPal = false)
        holding(ming, lin)
        val linOn1151 = shown(LIN)()
        val linRead = linOn1151.copy(person = lin.copy(importedAt = Instant.ofEpochSecond(60)))
        val tables = flowOf(
            shown(null)(), linOn1151, linOn1151.copy(switches = 2), shown("ming")(), linOn1151, linOn1151.copy(semester = "1142"), linRead,
        )

        actions.lookUpShown(tables) { signIn }

        assertEquals(listOf("pen pal $LIN 1151", "pen pal $LIN 1151", "pen pal $LIN 1142", "pen pal $LIN 1151"), ran)
    }

    @Test
    fun `the user's own class table goes by the own nickname, else the student ID, again at each change`() = runTest {
        var studentId: String? = "B11300000"
        val changes = MutableStateFlow(0)
        val names = mutableListOf<String?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { actions.ownName({ studentId }, changes).collect { names += it } }

        nickname.value = "Duck"
        nickname.value = ""
        studentId = null
        changes.value = 1

        assertEquals(listOf("B11300000", "Duck", "B11300000", null), names)
    }

    private companion object {
        const val LIN = "6f1c2d1e-0b8a-4a57-9a8e-3c1f0e2d4b51"
    }
}
