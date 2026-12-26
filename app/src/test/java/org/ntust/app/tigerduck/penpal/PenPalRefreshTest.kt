package org.ntust.app.tigerduck.penpal

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.data.sharing.ImportedPerson.Placement
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.HUA
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.push.DocumentStamp
import org.ntust.app.tigerduck.push.Stamped
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncPolicy
import org.ntust.app.tigerduck.util.JvmContext
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * The read loop, as iOS's PenPalRefreshTests run it: the list with its ETag, then only the reads
 * whose version changed, each answer kept only while the newest record still allows it.
 */
class PenPalRefreshTest {

    private val context: Context = JvmContext()
    private val file get() = File(context.noBackupFilesDir, "imported_class_tables.json")
    private val list = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined)
    private val preferences = PenPalPreferences(
        context.getSharedPreferences("pen_pals", Context.MODE_PRIVATE), list, covers = { it.isDemo }, now = { NOW },
    )
    private val backend = FakePenPalBackend()
    @Volatile private var tigerSync = true
    private val gate = PenPalGate(
        { SyncPolicy(cloudSync = tigerSync, flavorSyncs = true, switchedOn = setOf(SyncCategory.COURSES), held = emptySet()) },
        { it.isDemo },
    )
    private val documentSyncs = mutableListOf<SignIn>()
    private var clock = NOW
    private val series = SignInSeries()
    private val signIn = series.current
    /** What the widgets were told, each time imported class tables turned into pen pals in their place. */
    private val replacedPeople = mutableListOf<Map<String, String>>()
    private val refresh = PenPalRefresh(
        list, { preferences }, backend, gate, { documentSyncs += it }, { clock }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        peopleReplaced = { replacedPeople += it },
    )

    private val people get() = list.tables.value.people
    private val record get() = people.first { it.penPal != null }.penPal!!

    private fun refreshed() = runBlocking { refresh.refresh(signIn) }

    private fun listing(etag: String, vararg penPals: ListedPenPal) =
        backend.answer("list") { ETagged(PenPalList(penPals.toList(), lastSharingDevice = null, version = "v"), etag) }

    private fun unchanged() = backend.answer("list") { null }

    private fun holding(vararg people: ImportedPerson) = runBlocking { list.update(signIn) { people.toList() } }

    @Test
    fun `a new pen pal joins the list with their class table, and an unchanged list is one request`() {
        listing("\"v1\"", listed())
        backend.answer("class-table $MING") { classTable() }
        unchanged()

        refreshed()
        refreshed()

        val person = people.single()
        assertEquals(Triple(MING, "B11300009", "王小明"), Triple(person.id, person.studentId, person.nickname))
        assertEquals(listOf("1151"), person.terms.map { it.semester })
        assertEquals(listOf("CS1010001", "MA1010001"), person.terms.single().courseNos)
        assertEquals(mapOf("1151" to mapOf("CS1010001" to "#D35400", "MA1010001" to "#D35400")), record.colors)
        assertEquals("a1", record.applied.classTable)
        assertEquals(NOW, person.importedAt)
        assertEquals("\"v1\"", list.tables.value.penPalsETag)
        assertEquals(listOf(null, "\"v1\""), backend.listETags)
        assertEquals(listOf("list", "class-table $MING", "list"), backend.requests)
    }

    /** The list and the shares are kept decoded, so an update that reads more of them asks for them whole (tigerduck-backend#402). */
    @Test
    fun `after an app update one run reads the list and every share again, and a refused share goes`() {
        val allows = allows(clubs = true)
        listing("\"v1\"", listed(allowsMe = allows, versions = versions(clubs = "b1")))
        backend.answer("class-table $MING") { classTable("a1") }
        backend.answer("clubs $MING") { PenPalClubs(listOf(PenPalClub(93, "#2ECC71")), "b1") }
        refreshed()

        val updated = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined, appVersion = -1)
        val job = SupervisorJob()
        val afterUpdate = PenPalRefresh(
            updated, { preferences }, backend, gate, { documentSyncs += it }, { clock }, CoroutineScope(job + Dispatchers.Unconfined),
        )
        listing("\"v1\"", listed(allowsMe = allows, versions = versions(clubs = "b1")))
        unchanged()
        backend.answer("class-table $MING") { classTable("a1") }
        repeat(2) { backend.answer("clubs $MING") { throw PenPalRefusedException(PenPalRefusal.NOT_ALLOWED, 403) } }
        runBlocking { repeat(2) { afterUpdate.refresh(signIn) } }
        job.cancel()

        assertEquals(listOf(null, null, "\"v1\""), backend.listETags)
        assertEquals("read once more, then unchanged", 2, backend.count("class-table $MING"))
        assertEquals(emptyList<PenPalClub>(), updated.tables.value.people.single().penPal!!.clubs)
    }

    @Test
    fun `only the read whose version changed is made, and it keeps the version the answer names`() {
        val allows = allows(clubs = true)
        listing("\"v1\"", listed(allowsMe = allows, versions = versions(clubs = "b1")))
        backend.answer("class-table $MING") { classTable("a1") }
        backend.answer("clubs $MING") { PenPalClubs(listOf(PenPalClub(93, "#2ECC71")), "b1") }
        refreshed()

        listing("\"v2\"", listed(allowsMe = allows, versions = versions(classTable = "a2", clubs = "b1")))
        backend.answer("class-table $MING") { classTable("a3", "CS1010001") }
        refreshed()

        assertEquals("the answer's own version", "a3", record.applied.classTable)
        assertEquals(listOf("CS1010001"), people.single().terms.single().courseNos)
        assertEquals(2, backend.count("class-table $MING"))
        assertEquals(1, backend.count("clubs $MING"))
        assertEquals(0, backend.count("assignments $MING"))
    }

    @Test
    fun `a class table read that failed is read again after the list answers that it has not changed`() {
        listing("\"v1\"", listed())
        backend.answer("class-table $MING") { throw IOException("HTTP 500") }
        refreshed()
        assertTrue(people.single().terms.isEmpty())
        assertNull(record.applied.classTable)

        unchanged()
        backend.answer("class-table $MING") { classTable() }
        refreshed()

        assertEquals(listOf("CS1010001", "MA1010001"), people.single().terms.single().courseNos)
        val reloaded = runBlocking { ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined).load() }
        assertEquals("a1", reloaded.people.single().penPal?.applied?.classTable)
        assertEquals("\"v1\"", reloaded.penPalsETag)
    }

    @Test
    fun `an answer that arrives after a newer record turned its switch off is not kept`() = runBlocking {
        val clubs = CompletableDeferred<Unit>()
        listing("\"v1\"", listed(allowsMe = allows(clubs = true), versions = versions(clubs = "b1")))
        backend.answer("class-table $MING") { classTable() }
        backend.answer("clubs $MING") {
            clubs.await()
            PenPalClubs(listOf(PenPalClub(93, null)), "b1")
        }

        val running = launch(start = CoroutineStart.UNDISPATCHED) { refresh.refresh(signIn) }
        assertEquals(1, backend.count("clubs $MING"))
        list.update(signIn) { people -> people.map { it.copy(penPal = it.penPal?.copy(allowsMe = allows(clubs = false))) } }
        clubs.complete(Unit)
        running.join()

        assertTrue(record.clubs.isEmpty())
        assertNull(record.applied.clubs)
    }

    @Test
    fun `TigerSync turned off while a read is out keeps its answer out and sends no further read`() = runBlocking {
        val table = CompletableDeferred<Unit>()
        listing("\"v1\"", listed(allowsMe = allows(clubs = true), versions = versions(clubs = "b1")))
        backend.answer("class-table $MING") {
            table.await()
            classTable()
        }

        val running = launch(start = CoroutineStart.UNDISPATCHED) { refresh.refresh(signIn) }
        tigerSync = false
        table.complete(Unit)
        running.join()

        assertTrue(people.single().terms.isEmpty())
        assertNull(record.applied.classTable)
        assertEquals(0, backend.count("clubs $MING"))
    }

    @Test
    fun `a new club is read with its colors`() {
        listing("\"v1\"", listed(allowsMe = allows(clubs = true), versions = versions(clubs = "b1")))
        backend.answer("class-table $MING") { classTable() }
        backend.answer("clubs $MING") { PenPalClubs(listOf(PenPalClub(93, "#2ECC71"), PenPalClub(33, null)), "b1") }

        refreshed()

        assertEquals(listOf(PenPalClub(93, "#2ECC71"), PenPalClub(33, null)), record.clubs)
        assertEquals("b1", record.applied.clubs)
    }

    @Test
    fun `clubs withdrawn go with their version, so the same clubs allowed again are read again`() {
        val clubs = PenPalClubs(listOf(PenPalClub(93, null)), "b1")
        listing("\"v1\"", listed(allowsMe = allows(clubs = true), versions = versions(clubs = "b1")))
        backend.answer("class-table $MING") { classTable() }
        backend.answer("clubs $MING") { clubs }
        refreshed()
        assertEquals(listOf(93), record.clubs.map { it.id })

        listing("\"v2\"", listed())
        refreshed()
        assertTrue(record.clubs.isEmpty())
        assertNull(record.applied.clubs)

        listing("\"v3\"", listed(allowsMe = allows(clubs = true), versions = versions(clubs = "b1")))
        backend.answer("clubs $MING") { clubs }
        refreshed()

        assertEquals(listOf(93), record.clubs.map { it.id })
        assertEquals(2, backend.count("clubs $MING"))
    }

    @Test
    fun `a pairing that ended leaves the list, and the class table shown goes back to the user's own`() {
        listing("\"v1\"", listed(), listed(HUA, studentId = "B11300010"))
        backend.answer("class-table $MING") { classTable() }
        backend.answer("class-table $HUA") { classTable() }
        refreshed()
        list.show(MING)
        assertEquals(MING, list.drawnTables.value.shownPersonId)

        listing("\"v2\"", listed(HUA, studentId = "B11300010"))
        refreshed()

        assertEquals(listOf(HUA), people.map { it.id })
        assertNull(list.tables.value.shownPersonId)
        assertNull(list.drawnTables.value.shownPersonId)
    }

    @Test
    fun `paused keeps the class table last read and drops the clubs and the assignments, with no read`() {
        val all = allows(clubs = true, assignments = true)
        readingAll(all)

        listing("\"v2\"", listed(allowsMe = all, paused = true, versions = versions(classTable = "0", clubs = "0", assignments = "0")))
        refreshed()

        assertTrue(record.paused)
        assertEquals(listOf("CS1010001", "MA1010001"), people.single().terms.single().courseNos)
        assertEquals("a1", record.applied.classTable)
        assertTrue(record.clubs.isEmpty())
        assertTrue(refresh.assignments.value.isEmpty())
        assertEquals(listOf("list", "class-table $MING", "clubs $MING", "assignments $MING", "list"), backend.requests)
    }

    @Test
    fun `frozen keeps the class table, marked, drops the assignments and keeps the clubs while they are allowed`() {
        val frozen = allows(live = false, clubs = true, assignments = true)
        readingAll(allows(clubs = true, assignments = true))

        listing("\"v2\"", listed(allowsMe = frozen, versions = versions(classTable = "0", clubs = "b1", assignments = "0")))
        refreshed()

        assertEquals(listOf("CS1010001", "MA1010001"), people.single().terms.single().courseNos)
        assertEquals(PenPalMark.Frozen(NOW), people.single().listMark(ownSyncOff = false))
        assertEquals(listOf(93), record.clubs.map { it.id })
        assertTrue(refresh.assignments.value.isEmpty())
        assertEquals(1, backend.count("class-table $MING"))
        assertEquals(1, backend.count("clubs $MING"))

        listing("\"v3\"", listed(allowsMe = frozen, versions = versions(classTable = "0", clubs = "b2", assignments = "0")))
        backend.answer("clubs $MING") { throw PenPalRefusedException(PenPalRefusal.NOT_ALLOWED, 403) }
        refreshed()

        assertTrue(record.clubs.isEmpty())
        assertNull(record.applied.clubs)
    }

    @Test
    fun `a refused read keeps the class table, drops the clubs with their version and the assignments`() {
        val all = allows(clubs = true, assignments = true)
        readingAll(all)

        listing("\"v2\"", listed(allowsMe = all, versions = versions(classTable = "a2", clubs = "b2", assignments = "c2")))
        backend.answer("class-table $MING") { throw PenPalRefusedException(PenPalRefusal.CLASS_TABLE_FROZEN, 403) }
        backend.answer("clubs $MING") { throw PenPalRefusedException(PenPalRefusal.PAUSED, 409) }
        backend.answer("assignments $MING") { throw PenPalRefusedException(PenPalRefusal.NOT_ALLOWED, 403) }
        refreshed()

        assertEquals(listOf("CS1010001", "MA1010001"), people.single().terms.single().courseNos)
        assertEquals("a1", record.applied.classTable)
        assertTrue(record.clubs.isEmpty())
        assertNull(record.applied.clubs)
        assertTrue(refresh.assignments.value.isEmpty())
    }

    @Test
    fun `an imported class table of the pen pal becomes the pen pal in its place, still named and still shown`() {
        val first = imported("B11300001", "First")
        val copy = imported("B11234567", "阿明", Placement.OTHER).copy(sharedAt = Instant.ofEpochSecond(1_796_000_000))
        val last = imported("B11300002", "Last", Placement.OTHER)
        holding(first, copy, last)
        list.show(copy.id)
        listing("\"v1\"", listed(studentId = "B11234567"))
        backend.answer("class-table $MING") { classTable() }

        refreshed()

        assertEquals(listOf(first.id, MING, last.id), people.map { it.id })
        assertEquals(listOf("First", "阿明", "Last"), people.map { it.nickname })
        assertEquals(Placement.OTHER, people[1].placement)
        assertEquals(copy.sharedAt, people[1].sharedAt)
        assertEquals(listOf("1151"), people[1].terms.map { it.semester })
        assertEquals(MING, list.tables.value.shownPersonId)
        val paired = DocumentStamp.of(PAIRED)
        assertEquals(Stamped("阿明", paired), preferences.stored.value.penPals[MING]?.nickname)
        assertEquals(Stamped("other", paired), preferences.stored.value.penPals[MING]?.section)
        assertTrue(preferences.hasUnsentChanges)
        assertEquals(listOf(signIn), documentSyncs)

        // A name another device gave since wins.
        val later = DocumentStamp.of(NOW.plusSeconds(60))
        runBlocking { preferences.adopt(PenPalsDocument(penPals = mapOf(MING to PenPalsDocument.Entry(nickname = Stamped("小明", later)))), signIn) }
        assertEquals("小明", people[1].nickname)
        assertEquals(Placement.OTHER, people[1].placement)
    }

    /** iOS keeps the copy's courses too; here a sign-out also asks before it deletes them. */
    @Test
    fun `an imported class table that became a pen pal stays the phone's alone until the live one is read`() {
        val copy = imported("B11234567", "阿明")
        holding(copy)
        listing("\"v1\"", listed(studentId = "B11234567", allowsMe = PenPalAllows(liveClassTable = false, clubs = false, assignments = false)))
        refreshed()

        assertEquals(copy.terms, people.single().terms)
        assertTrue(people.single().penPal!!.tableFromCode)
        assertTrue(list.tables.value.hasImportedClassTables)

        listing("\"v2\"", listed(studentId = "B11234567"))
        backend.answer("class-table $MING") { classTable() }
        refreshed()

        assertFalse(people.single().penPal!!.tableFromCode)
        assertFalse(list.tables.value.hasImportedClassTables)
    }

    /** A Today or Week widget set to the copy follows it to the pen pal, rather than fall back to the user's own. */
    @Test
    fun `the widgets are told each imported class table that became a pen pal, its id to the pairing's`() {
        val copy = imported("B11234567", "阿明")
        holding(imported("B11300001", "First"), copy)
        listing("\"v1\"", listed(studentId = "B11234567"))
        backend.answer("class-table $MING") { classTable() }

        refreshed()

        assertEquals(listOf(mapOf(copy.id to MING)), replacedPeople)

        // A list that turns no one into a pen pal tells them nothing.
        listing("\"v2\"", listed(studentId = "B11234567"))
        refreshed()
        assertEquals(1, replacedPeople.size)
    }

    @Test
    fun `a nickname given before the list holds the pen pal is given by the read that lists them`() = runBlocking {
        backend.answer("list") { throw IOException("HTTP 500") }
        refresh.name(MING, "  阿明 ", signIn)
        assertTrue(people.isEmpty())

        listing("\"v1\"", listed(), listed(HUA, studentId = "B11300010"))
        backend.answer("class-table $MING") { classTable() }
        backend.answer("class-table $HUA") { classTable() }
        refresh.refresh(signIn)

        assertEquals(listOf("阿明", "王小明"), people.map { it.nickname })
        assertEquals("阿明", preferences.stored.value.penPals[MING]?.nickname?.value)
        assertEquals(listOf(signIn), documentSyncs)

        val reads = backend.count("list")
        refresh.name(HUA, "小華", signIn)
        refresh.name(HUA, "  ", signIn)

        assertEquals("a pen pal the list holds is named at once", listOf("阿明", "小華"), people.map { it.nickname })
        assertEquals("小華", preferences.stored.value.penPals[HUA]?.nickname?.value)
        assertEquals(reads, backend.count("list"))
        assertEquals(listOf(signIn, signIn), documentSyncs)
    }

    @Test
    fun `nothing is read while TigerSync is off, for the demo account, or for a sign-in that ended`() = runBlocking {
        tigerSync = false
        refresh.refresh(signIn)
        refresh.requestRefresh(signIn)
        tigerSync = true
        refresh.refresh(SignInSeries(demo = true).current)
        refresh.refresh(SignInSeries().apply { end() }.current)

        assertEquals(emptyList<String>(), backend.requests)
        assertTrue(people.isEmpty())
    }

    @Test
    fun `a sign-in that ends while the list is out keeps nothing of it`() = runBlocking {
        val answer = CompletableDeferred<Unit>()
        backend.answer("list") {
            answer.await()
            ETagged(PenPalList(listOf(listed()), lastSharingDevice = null, version = "v"), "\"v1\"")
        }

        val running = launch(start = CoroutineStart.UNDISPATCHED) { refresh.refresh(signIn) }
        series.end()
        answer.complete(Unit)
        running.join()

        assertTrue(people.isEmpty())
        assertNull(list.tables.value.penPalsETag)
        assertEquals(listOf("list"), backend.requests)
    }

    @Test
    fun `one run goes at a time, and the calls made during it get one more run`() = runBlocking {
        val answer = CompletableDeferred<Unit>()
        backend.answer("list") {
            answer.await()
            ETagged(PenPalList(emptyList(), lastSharingDevice = null, version = "v"), "\"v1\"")
        }
        unchanged()

        val first = launch(start = CoroutineStart.UNDISPATCHED) { refresh.refresh(signIn) }
        val second = launch(start = CoroutineStart.UNDISPATCHED) { refresh.refresh(signIn) }
        val third = launch(start = CoroutineStart.UNDISPATCHED) { refresh.refresh(signIn) }
        assertEquals(1, backend.count("list"))
        answer.complete(Unit)
        listOf(first, second, third).forEach { it.join() }

        assertEquals(listOf(null, "\"v1\""), backend.listETags)
    }

    @Test
    fun `a class table read keeps the course details looked up for the courses still listed`() {
        val looked = Course(courseNo = "CS1010001", courseName = "資料結構")
        val held = ImportedPerson(
            id = MING, studentId = "B11300009", nickname = "王小明", importedAt = NOW.minusSeconds(3600), sharedAt = null,
            terms = listOf(ImportedPerson.Term("1151", listOf("CS1010001", "XX0000000"), listOf(looked))),
            penPal = PenPalRecord.of(listed()).copy(applied = PenPalRecord.Applied(classTable = "a1")),
        )
        holding(held)
        clock = NOW.plusSeconds(60)
        listing("\"v2\"", listed(versions = versions(classTable = "a2")))
        backend.answer("class-table $MING") { classTable("a2", "CS1010001", "MA1010001") }

        refreshed()

        val term = people.single().terms.single()
        assertEquals(listOf("CS1010001", "MA1010001"), term.courseNos)
        assertEquals(listOf(looked), term.courses)
        assertEquals(NOW.plusSeconds(60), people.single().importedAt)
        assertEquals("a2", record.applied.classTable)
    }

    @Test
    fun `the assignments are held in memory, and the account's sign-out drops them with the nicknames held`() = runBlocking {
        readingAll(allows(clubs = true, assignments = true))
        assertEquals(listOf(4411L), refresh.assignments.value[MING]?.items?.map { it.id })
        assertEquals("c1", refresh.assignments.value[MING]?.version)
        backend.answer("list") { throw IOException("HTTP 500") }
        refresh.name(HUA, "小華", signIn)

        refresh.forgetAccount()

        assertTrue(refresh.assignments.value.isEmpty())
        listing("\"v2\"", listed(), listed(HUA, studentId = "B11300010"))
        backend.answer("class-table $HUA") { classTable() }
        refresh.refresh(signIn)
        assertEquals("王小明", people.single { it.id == HUA }.nickname)
    }

    @Test
    fun `after the sign-out's wipe, the next account's first list read sends no ETag of the last one's`() = runBlocking {
        listing("\"v1\"", listed())
        backend.answer("class-table $MING") { classTable() }
        refreshed()
        unchanged()
        refreshed()
        assertEquals(listOf(null, "\"v1\""), backend.listETags)

        series.end()
        refresh.forgetAccount()
        list.clearForSignOut()
        series.open()
        listing("\"v9\"")
        refresh.refresh(series.current)

        assertEquals(listOf(null, "\"v1\"", null), backend.listETags)
        assertTrue(people.isEmpty())
    }

    @Test
    fun `a pen pal's unfinished assignments are those not done, of one course in one term, and the demo's are shown as given`() {
        val items = listOf(
            assignment(1, "CS1010001", "1151"),
            assignment(2, "CS1010001", "1151", done = true),
            assignment(3, "MA1010001", "1151"),
            assignment(4, "CS1010001", "1142"),
        )

        refresh.show(items, MING)

        val held = refresh.assignments.value.getValue(MING)
        assertEquals(PenPalRefresh.HeldAssignments("", items), held)
        assertEquals(listOf(1L), held.unfinished("CS1010001", "1151").map { it.id })
    }

    /** One pen pal allowing [allowsMe], with their class table, clubs and assignments read. */
    private fun readingAll(allowsMe: PenPalAllows) {
        listing("\"v1\"", listed(allowsMe = allowsMe, versions = versions(clubs = "b1", assignments = "c1")))
        backend.answer("class-table $MING") { classTable() }
        backend.answer("clubs $MING") { PenPalClubs(listOf(PenPalClub(93, null)), "b1") }
        backend.answer("assignments $MING") { PenPalAssignments(listOf(assignment(4411, "CS1010001", "1151")), "c1") }
        refreshed()
        assertEquals(listOf(4411L), refresh.assignments.value[MING]?.items?.map { it.id })
        assertEquals(listOf(93), record.clubs.map { it.id })
    }

    companion object {
        val NOW: Instant = Instant.ofEpochSecond(1_796_780_700)

        /** As the backend writes it, past the millisecond the app keeps. */
        val PAIRED: Instant = Instant.parse("2026-12-09T01:45:00.123456Z")

        fun allows(live: Boolean = true, clubs: Boolean = false, assignments: Boolean = false) =
            PenPalAllows(liveClassTable = live, clubs = clubs, assignments = assignments)

        fun versions(classTable: String = "a1", clubs: String = "0", assignments: String = "0") =
            PenPalVersions(classTable, clubs, assignments)

        fun listed(
            id: String = MING,
            studentId: String = "B11300009",
            allowsMe: PenPalAllows = allows(),
            paused: Boolean = false,
            versions: PenPalVersions = versions(),
        ) = ListedPenPal(
            id = id, studentId = studentId, name = "王小明", pairedAt = PAIRED, allowsMe = allowsMe, iAllow = allows(),
            paused = paused, pausedBy = if (paused) PausedBy.THEM else null, versions = versions,
        )

        fun classTable(version: String = "a1", vararg courseNos: String = arrayOf("CS1010001", "MA1010001")) = PenPalClassTable(
            listOf(PenPalClassTable.Term("1151", courseNos.map { PenPalClassTable.Course(it, "#D35400") })),
            version,
        )

        fun imported(studentId: String, nickname: String, placement: Placement = Placement.ROTATION) = ImportedPerson(
            id = UUID.randomUUID().toString(), studentId = studentId, nickname = nickname, importedAt = NOW.minusSeconds(86_400),
            sharedAt = null, terms = listOf(ImportedPerson.Term("1142", listOf("EE1010002"), emptyList())), placement = placement,
        )

        fun assignment(id: Long, courseNo: String, semester: String, done: Boolean = false) = PenPalAssignment(
            id = id, semester = semester, courseNo = courseNo, title = "HW $id", dueAt = NOW.plus(7, ChronoUnit.DAYS),
            cutoffAt = null, description = "Read chapter 5.", done = done,
        )
    }

    @Test
    fun `a run ends with the lookups of the current term, none after a failed list, and the sign-out forgets them`() = runBlocking {
        val asked = mutableListOf<List<String>>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val lookups = PenPalCourseLookups(list, { _, nos -> asked += nos; emptyList() }, { "1151" }, scope, { "zh" })
        val looking = PenPalRefresh(list, { preferences }, backend, gate, {}, { clock }, scope, lookups)
        listing("\"v1\"", listed())
        backend.answer("class-table $MING") { classTable() }
        looking.refresh(signIn)
        unchanged()
        looking.refresh(signIn)
        assertEquals("once while the app runs", listOf(listOf("CS1010001", "MA1010001")), asked)

        looking.forgetAccount()
        backend.answer("list") { throw IOException("HTTP 500") }
        looking.refresh(signIn)
        assertEquals(1, asked.size)
        unchanged()
        looking.refresh(signIn)

        assertEquals(2, asked.size)
    }

    @Test
    fun `a run called off while it gives a held nickname has already dropped the assignments the list no longer allows`() = runBlocking {
        var calls = 0
        var holdAt = Int.MAX_VALUE
        val holding = PenPalRefresh(
            list, { if (++calls == holdAt) awaitCancellation(); preferences }, backend, gate, {}, { clock },
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        listing("\"v1\"", listed(allowsMe = allows(assignments = true), versions = versions(assignments = "c1")))
        backend.answer("class-table $MING") { classTable() }
        backend.answer("assignments $MING") { PenPalAssignments(listOf(assignment(4411, "CS1010001", "1151")), "c1") }
        holding.refresh(signIn)
        assertEquals(listOf(4411L), holding.assignments.value[MING]?.items?.map { it.id })
        backend.answer("list") { throw IOException("HTTP 500") }
        holding.name(HUA, "小華", signIn)

        // The take asks for the preferences once; the held nickname's rename asks next, and is called off there.
        holdAt = calls + 2
        listing("\"v2\"", listed(), listed(HUA, studentId = "B11300010"))
        launch(start = CoroutineStart.UNDISPATCHED) { holding.refresh(signIn) }.cancelAndJoin()

        assertEquals(listOf(MING, HUA), people.map { it.id })
        assertTrue(holding.assignments.value.isEmpty())
    }

    @Test
    fun `a call for a sign-in that ended never takes the place of the next sign-in's`() = runBlocking {
        val answer = CompletableDeferred<Unit>()
        var onCheck: (() -> Unit)? = null
        val checking = PenPalGate(
            {
                onCheck?.also { onCheck = null }?.invoke()
                SyncPolicy(cloudSync = true, flavorSyncs = true, switchedOn = setOf(SyncCategory.COURSES), held = emptySet())
            },
            { it.isDemo },
        )
        val reading = PenPalRefresh(list, { preferences }, backend, checking, {}, { clock }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        backend.answer("list") {
            answer.await()
            ETagged(PenPalList(emptyList(), lastSharingDevice = null, version = "v"), "\"v1\"")
        }
        unchanged()
        val first = launch(start = CoroutineStart.UNDISPATCHED) { reading.refresh(signIn) }
        // A late call of the old sign-in passes the gate; the account then signs out, and the next one asks first.
        var next: Job? = null
        onCheck = {
            series.end()
            series.open()
            next = launch(start = CoroutineStart.UNDISPATCHED) { reading.refresh(series.current) }
        }
        val late = launch(start = CoroutineStart.UNDISPATCHED) { reading.refresh(signIn) }
        answer.complete(Unit)
        listOf(first, late, next!!).forEach { it.join() }

        assertEquals("the next sign-in's list is read", 2, backend.count("list"))
    }

    /**
     * [answer], given as another write takes the store's lock, which it holds until TigerSync has
     * gone off with the answer's own write waiting for that lock: every check made before the write
     * took the lock finds TigerSync on, and only one made under it finds it off.
     */
    private fun <T> asTheLockIsTaken(answer: () -> T): suspend () -> T = {
        val held = CountDownLatch(1)
        val refreshing = Thread.currentThread()
        val answered = AtomicBoolean(false)
        val parked = setOf(Thread.State.WAITING, Thread.State.TIMED_WAITING)
        thread {
            runBlocking {
                list.update(signIn) { people ->
                    held.countDown()
                    // Until the answer's write waits for the lock: the refresh's thread, past the
                    // answer, parks there, as nothing it does on the way to the lock waits. Never
                    // seen, TigerSync stays on, and the write the test keeps out lands.
                    val deadline = System.currentTimeMillis() + 5_000
                    while (!(answered.get() && refreshing.state in parked) && System.currentTimeMillis() < deadline) Thread.sleep(1)
                    if (answered.get() && refreshing.state in parked) tigerSync = false
                    people
                }
            }
        }
        held.await(5, TimeUnit.SECONDS)
        answer().also { answered.set(true) }
    }

    @Test
    fun `TigerSync turned off while a class table waits to be written keeps it out`() {
        listing("\"v1\"", listed())
        backend.answer("class-table $MING", asTheLockIsTaken { classTable() })

        refreshed()

        assertTrue(people.single().terms.isEmpty())
        assertNull(record.applied.classTable)
    }

    @Test
    fun `TigerSync turned off while the list waits to be written keeps it and its ETag out`() {
        val copy = imported("B11300009", "阿明")
        holding(copy)
        backend.answer("list", asTheLockIsTaken { ETagged(PenPalList(listOf(listed()), lastSharingDevice = null, version = "v"), "\"v1\"") })

        refreshed()

        assertEquals(listOf(copy.id), people.map { it.id })
        assertNull(list.tables.value.penPalsETag)
        assertTrue(preferences.stored.value.penPals.isEmpty())
    }

    @Test
    fun `the user's own class table picked while the copy on screen turns into the pen pal stays on screen`() {
        val copy = imported("B11300009", "阿明")
        holding(copy)
        list.show(copy.id)
        var picked = false
        // The user picks their own class table as the list's write is under way.
        val picking = PenPalRefresh(
            list, { preferences }, backend, gate, {},
            {
                if (!picked) list.show(null).also { picked = true }
                clock
            },
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        listing("\"v1\"", listed())
        backend.answer("class-table $MING") { classTable() }

        runBlocking { picking.refresh(signIn) }

        assertEquals(listOf(MING), people.map { it.id })
        assertNull(list.tables.value.shownPersonId)
    }

    @Test
    fun `a nickname is never held for a sign-in that ended`() = runBlocking {
        val ended = SignInSeries().apply { end() }.current
        refresh.name(MING, "阿明", ended)

        assertEquals(emptyList<String>(), backend.requests)
        assertFalse(people.any { it.nickname == "阿明" })
    }
}
