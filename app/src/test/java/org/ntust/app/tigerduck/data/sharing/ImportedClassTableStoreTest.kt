package org.ntust.app.tigerduck.data.sharing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.sharing.ClassTableShareCode.Format
import org.ntust.app.tigerduck.data.sharing.ClassTableShareCode.Term
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore.ETagChange
import org.ntust.app.tigerduck.penpal.PausedBy
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalClub
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.penpal.PenPalVersions
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignInSeries
import java.io.File
import java.time.Instant
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn
import android.content.Context

/**
 * [ImportedClassTableStore] over its real file, in each test's own app folders: the order
 * and replacement rules, the shown person, the file it keeps, and when it empties.
 */
class ImportedClassTableStoreTest {

    private val context: Context = JvmContext()
    private val file get() = ImportedClassTableStore.fileIn(context)

    /** The student ID the store reads as signed in; a test changes it to sign another account in. */
    private var account: String? = "B11300000"

    private fun store() = ImportedClassTableStore({ file }, { account }, Dispatchers.Unconfined)

    private fun code(studentId: String?, vararg terms: Term, sharedAt: Instant? = null) =
        ClassTableShareCode(if (studentId == null) Format.TAT2 else Format.TIGER_DUCK, studentId, sharedAt, terms.toList())

    private val fall = Term("1151", listOf("CS1010001", "MA1010001"))
    private val spring = Term("1142", listOf("EE1010002"))

    private fun ImportedClassTableStore.nicknames() = tables.value.people.map { it.nickname }

    @Test
    fun `the file is in the no-backup folder`() {
        assertEquals(context.noBackupFilesDir, file.parentFile)
    }

    private fun withdrawing() = ImportedPerson(
        id = "ming", studentId = "B11300001", nickname = "Ming", importedAt = Instant.EPOCH, sharedAt = null,
        terms = listOf(ImportedPerson.Term("1151", listOf("CS1010001"), emptyList(), withdrawnNos = listOf("MA1010001"))),
    )

    @Test
    fun `a term's withdrawn courses are looked up with the rest, kept apart, and read back from the file`() = runTest {
        val signIn = testSignIn()
        val store = store()
        store.update(signIn) { listOf(withdrawing()) }
        val term = store.tables.value.people.single().terms.single()
        assertTrue(store.tables.value.people.single().lacksDetails("1151"))

        store.updateCourses("ming", "1151", term.allNos, term.allNos.map { Course(courseNo = it, courseName = it) }, Instant.EPOCH, signIn)

        for (person in listOf(store.tables.value.people.single(), store().also { it.load() }.tables.value.people.single())) {
            assertEquals(listOf("CS1010001"), person.courses("1151").map { it.courseNo })
            assertEquals(listOf("MA1010001"), person.withdrawnCourses("1151").map { it.courseNo })
            assertFalse(person.lacksDetails("1151"))
        }
    }

    @Test
    fun `a file from before withdrawn courses reads as having none, and one with none is written as before`() = runTest {
        val store = store()
        store.update(testSignIn()) { listOf(withdrawing().let { it.copy(terms = it.terms.map { term -> term.copy(withdrawnNos = emptyList()) }) }) }

        assertFalse("withdrawn" in file.readText())
        assertEquals(emptyList<String>(), store().also { it.load() }.tables.value.people.single().terms.single().withdrawnNos)
    }

    @Test
    fun `people stay in the order they were imported`() = runTest {
        val store = store()

        store.add(code("B11300001", fall), "Ming", emptyMap())
        store.add(code("B11300002", fall), "B11300002", emptyMap())
        store.add(code(null, spring), "Hua", emptyMap())

        assertEquals(listOf("Ming", "B11300002", "Hua"), store.nicknames())
        assertTrue(store.tables.value.hasImportedClassTables)
    }

    @Test
    fun `importing a student ID again replaces its terms and keeps its nickname, entry and place`() = runTest {
        val store = store()
        val first = store.add(code("B11300001", fall), "Ming", emptyMap())!!
        store.add(code("B11300002", fall), "Hua", emptyMap())
        val sharedAt = Instant.ofEpochSecond(1_791_871_500)
        val importedAt = Instant.ofEpochSecond(1_791_900_000)

        val again = store.add(
            code("B11300001", spring, sharedAt = sharedAt),
            "Someone else",
            mapOf("1142" to listOf(Course(courseNo = "EE1010002", courseName = "Circuits"))),
            importedAt,
        )

        assertEquals(listOf("Ming", "Hua"), store.nicknames())
        assertEquals(first.id, again?.id)
        val replaced = store.tables.value.person("B11300001")!!
        assertEquals(first.id, replaced.id)
        assertEquals(sharedAt, replaced.sharedAt)
        assertEquals(importedAt, replaced.importedAt)
        assertEquals(listOf("1142"), replaced.terms.map { it.semester })
        assertEquals(listOf("EE1010002"), replaced.terms.single().courseNos)
        assertEquals(listOf("Circuits"), replaced.terms.single().courses.map { it.courseName })
    }

    @Test
    fun `a new person needs a nickname, an update keeps its own, and a code without a student ID is always new`() = runTest {
        val store = store()

        assertNull(store.add(code("B11300001", fall), "  \n", emptyMap()))
        store.add(code("B11300001", fall), "Ming", emptyMap())
        assertNotNull(store.add(code("B11300001", spring), "", emptyMap()))
        store.add(code(null, fall), "Hua", emptyMap())
        store.add(code(null, fall), " Hua ", emptyMap())

        assertEquals(listOf("Ming", "Hua", "Hua"), store.nicknames())
    }

    @Test
    fun `rename changes the nickname but not to a blank one, and delete removes the person`() = runTest {
        val store = store()
        val ming = store.add(code("B11300001", fall), "Ming", emptyMap())!!
        val hua = store.add(code("B11300002", fall), "Hua", emptyMap())!!

        store.rename(ming.id, " Xiao Ming ", signIn)
        store.rename(hua.id, " ", signIn)
        assertEquals(listOf("Xiao Ming", "Hua"), store.nicknames())

        store.delete(ming.id, signIn)
        assertEquals(listOf(hua.id), store.tables.value.people.map { it.id })
        assertEquals(listOf("Hua"), store().load().people.map { it.nickname })
    }

    @Test
    fun `deleting the shown person shows the user's own class table again, as a relaunch does`() = runTest {
        val store = store()
        val ming = store.add(code("B11300001", fall), "Ming", emptyMap())!!
        val hua = store.add(code("B11300002", fall), "Hua", emptyMap())!!

        store.show(hua.id)
        store.show("someone never imported")
        assertEquals(hua.id, store.tables.value.shownPerson?.id)
        assertNull(store().load().shownPersonId)

        store.delete(ming.id, signIn)
        assertEquals(hua.id, store.tables.value.shownPersonId)
        store.delete(hua.id, signIn)
        assertNull(store.tables.value.shownPersonId)
        assertNull(store.tables.value.shownPerson)
    }

    @Test
    fun `a new store reads back everything the last one kept`() = runTest {
        val store = store()
        val importedAt = Instant.ofEpochMilli(1_791_900_000_500)
        val sharedAt = Instant.ofEpochSecond(1_791_871_500)
        val course = Course.fromSchedule(
            courseNo = "CS1010001",
            // Data structures, in Chinese, as most course names and nicknames are.
            courseName = "\u8CC7\u6599\u7D50\u69CB",
            instructor = "Teacher",
            credits = 3f,
            classroom = "TR-313",
            schedule = mapOf(2 to listOf("3", "4")),
            classroomMap = mapOf("2-3" to "TR-313", "2-4" to "TR-313"),
        )
        store.add(
            code("B11300001", fall, spring, sharedAt = sharedAt), "\u5C0F\u660E", mapOf("1151" to listOf(course)), importedAt,
        )
        store.add(code(null, spring), "Hua", emptyMap(), importedAt)

        val reloaded = store().load().people

        assertEquals(store.tables.value.people, reloaded)
        assertEquals(listOf("\u5C0F\u660E", "Hua"), reloaded.map { it.nickname })
        assertEquals(listOf("B11300001", null), reloaded.map { it.studentId })
        assertEquals(listOf(importedAt, importedAt), reloaded.map { it.importedAt })
        assertEquals(listOf(sharedAt, null), reloaded.map { it.sharedAt })
        val terms = reloaded.first().terms
        assertEquals(listOf("1151", "1142"), terms.map { it.semester })
        assertEquals(listOf(listOf("CS1010001", "MA1010001"), listOf("EE1010002")), terms.map { it.courseNos })
        val detail = terms.first().courses.single()
        assertEquals("\u8CC7\u6599\u7D50\u69CB", detail.courseName)
        assertEquals(mapOf(2 to listOf("3", "4")), detail.schedule)
        assertEquals("TR-313", detail.classroom(2, "4"))
        assertTrue(terms.last().courses.isEmpty())
    }

    @Test
    fun `lists the caller changes after an import do not change the person imported`() = runTest {
        val store = store()
        val courseNos = mutableListOf("CS1010001")
        val courses = mutableListOf(Course(courseNo = "CS1010001", courseName = "Circuits"))

        store.add(code("B11300001", Term("1151", courseNos)), "Ming", mapOf("1151" to courses))
        courseNos.clear()
        courses.clear()

        val term = store.tables.value.people.single().terms.single()
        assertEquals(listOf("CS1010001"), term.courseNos)
        assertEquals(listOf("Circuits"), term.courses.map { it.courseName })
        assertEquals(store.tables.value.people, store().load().people)
    }

    @Test
    fun `a file that does not decode, as one from a later layout might not, is not written over`() = runTest {
        for (kept in listOf(
            """{"version":1,"people":"written by a later version"}""",
            """{"version":2,"owner":null,"people":[]}""",
            """{"version":1,"owner":null,"people":[{"id":"x","importedAtMillis":0,"terms":[]}]}""",
            "not JSON",
        )) {
            file.parentFile!!.mkdirs()
            file.writeText(kept)
            val store = store()

            // Refused rather than kept in memory only, where a relaunch would lose it.
            assertNull(store.add(code("B11300001", fall), "Ming", emptyMap()))

            assertEquals(kept, file.readText())
            assertTrue(store.nicknames().isEmpty())
        }
    }

    @Test
    fun `a file that cannot be read is not written over`() = runTest {
        val kept = """{"version":1,"owner":null,"people":[]}"""
        file.parentFile!!.mkdirs()
        file.writeText(kept)
        // Skipped where the test runs as a user who reads every file anyway.
        assumeTrue(file.setReadable(false) && !file.canRead())
        try {
            assertNull(store().add(code("B11300001", fall), "Ming", emptyMap()))
        } finally {
            file.setReadable(true)
        }

        assertEquals(kept, file.readText())
    }

    // --- When the store empties ---

    @Test
    fun `signing out empties the store and its file`() = runTest {
        val store = store()
        val ming = store.add(code("B11300001", fall), "Ming", emptyMap())!!
        store.show(ming.id)

        store.clearForSignOut()

        assertEquals(ImportedClassTables(), store.tables.value)
        assertFalse(store.tables.value.hasImportedClassTables)
        assertFalse(file.exists())
        assertTrue(store().load().people.isEmpty())
    }

    @Test
    fun `a sign-out before the store was read still deletes what an earlier run kept`() = runTest {
        store().add(code("B11300001", fall), "Ming", emptyMap())

        store().clearForSignOut()

        assertFalse(file.exists())
    }

    // A process death between the write's temporary file and its rename leaves that file, which
    // holds the departing student's classmates.
    @Test
    fun `a sign-out deletes what a write cut short left behind`() = runTest {
        val unfinished = File(file.parentFile, "${file.name}.tmp").apply { writeText("{}") }

        store().clearForSignOut()

        assertFalse(unfinished.exists())
    }

    @Test
    fun `a file whose account is no longer the one signed in is emptied, not read back`() = runTest {
        // The app stopped before a sign-out emptied the store, or before another account's sign-in did.
        for (next in listOf(null, "B11399999")) {
            account = "B11300000"
            store().add(code("B11300001", fall), "Ming", emptyMap())

            account = next
            assertTrue(store().load().people.isEmpty())
            assertFalse(file.exists())
        }
    }

    @Test
    fun `people imported while no one was signed in are read back`() = runTest {
        account = null
        store().add(code("B11300001", fall), "Ming", emptyMap())

        assertEquals(listOf("Ming"), store().load().people.map { it.nickname })
        account = "B11300000"
        assertEquals(listOf("Ming"), store().load().people.map { it.nickname })
    }

    @Test
    fun `another student ID signing in empties the store, and the same one signing in again keeps it`() = runTest {
        val store = store()
        store.add(code("B11300001", fall), "Ming", emptyMap())

        store.accountDidSignIn("B11300000")
        assertEquals(1, store.tables.value.people.size)
        assertEquals(1, store().load().people.size)

        store.accountDidSignIn("B11399999")
        assertTrue(store.tables.value.people.isEmpty())
        assertTrue(store().load().people.isEmpty())
    }

    @Test
    fun `a store owned by one account is read as that account's after a relaunch`() = runTest {
        store().add(code("B11300001", fall), "Ming", emptyMap())

        val relaunched = store()
        relaunched.accountDidSignIn("B11399999")

        assertTrue(relaunched.tables.value.people.isEmpty())
    }

    @Test
    fun `people imported while signed out stay with the first account that signs in`() = runTest {
        account = null
        val store = store()
        store.add(code("B11300001", fall), "Ming", emptyMap())

        store.accountDidSignIn("B11300000")
        assertEquals(1, store.tables.value.people.size)

        store.accountDidSignIn("B11399999")
        assertTrue(store.tables.value.people.isEmpty())
    }

    @Test
    fun `once its last person is deleted, the store belongs to whoever imports next`() = runTest {
        val store = store()
        val ming = store.add(code("B11300001", fall), "Ming", emptyMap())!!
        store.delete(ming.id, signIn)

        account = "B11399999"
        store.accountDidSignIn("B11399999")
        store.add(code("B11300002", fall), "Hua", emptyMap())
        store().accountDidSignIn("B11399999")

        assertEquals(listOf("Hua"), store().load().people.map { it.nickname })
    }

    @Test
    fun `an import under another account than the store's drops the earlier account's people`() = runTest {
        val store = store()
        store.add(code("B11300001", fall), "Ming", emptyMap())

        account = "B11399999"
        store.add(code("B11300002", fall), "Hua", emptyMap())

        assertEquals(listOf("Hua"), store.nicknames())
    }

    // --- Saves that fail (#213) ---

    @Test
    fun `an import whose first write is blocked reports it, keeps nothing, and a retry once unblocked keeps the person`() =
        runTest {
            // A folder that cannot be made, as a file already has its name.
            val obstacle = File(context.noBackupFilesDir, "obstacle").apply { parentFile!!.mkdirs(); writeText("") }
            val blocked = File(obstacle, "imported_class_tables.json")
            val store = ImportedClassTableStore({ blocked }, { account }, Dispatchers.Unconfined)

            assertNull(store.add(code("B11300001", fall), "Ming", emptyMap()))
            assertTrue(store.nicknames().isEmpty())
            assertFalse(blocked.exists())

            assertTrue(obstacle.delete())
            assertNotNull(store.add(code("B11300001", fall), "Ming", emptyMap()))
            assertEquals(listOf("Ming"), store.nicknames())
            val relaunched = ImportedClassTableStore({ blocked }, { account }, Dispatchers.Unconfined)
            assertEquals(listOf("Ming"), relaunched.load().people.map { it.nickname })
        }

    @Test
    fun `a failed replacement of the file leaves the people, the shown one and the file as they were`() = runTest {
        val store = store()
        val ming = store.add(code("B11300001", fall), "Ming", emptyMap())!!
        store.show(ming.id)
        val before = store.tables.value
        // A folder with something in it where the file goes, which the written copy cannot be moved over.
        assertTrue(file.delete())
        assertTrue(File(file, "kept").apply { parentFile!!.mkdirs() }.createNewFile())

        assertNull(store.add(code("B11300002", spring), "Hua", emptyMap()))
        assertNull(store.add(code("B11300001", spring), "", emptyMap()))
        assertEquals(ImportedClassTableChange.FAILED, store.rename(ming.id, "Xiao Ming", signIn))
        assertEquals(
            ImportedClassTableChange.FAILED,
            store.updateCourses(ming.id, "1151", fall.courseNos, emptyList(), ming.importedAt),
        )
        assertEquals(ImportedClassTableChange.FAILED, store.delete(ming.id, signIn))

        assertEquals(before, store.tables.value)
        assertTrue(file.isDirectory)
        assertFalse(File(file.parentFile, "${file.name}.tmp").exists())

        // Once the obstacle is gone the same changes go through, and a relaunch reads them back.
        assertTrue(file.deleteRecursively())
        assertEquals(ImportedClassTableChange.SAVED, store.rename(ming.id, "Xiao Ming", signIn))
        assertEquals(listOf("Xiao Ming"), store().load().people.map { it.nickname })
    }

    @Test
    fun `a rename, a move or a deletion under a sign-in that has ended writes nothing`() = runTest {
        val store = store()
        val ming = store.add(code("B11300001", fall), "Ming", emptyMap())!!
        val ended = SignInSeries().apply { end() }.current

        assertEquals(ImportedClassTableChange.SKIPPED, store.rename(ming.id, "Xiao Ming", ended))
        assertEquals(ImportedClassTableChange.SKIPPED, store.move(ming.id, ImportedPerson.Placement.OTHER, null, ended))
        assertEquals(ImportedClassTableChange.SKIPPED, store.delete(ming.id, ended))

        val kept = store().load().people.single()
        assertEquals("Ming" to ImportedPerson.Placement.ROTATION, kept.nickname to kept.placement)
        assertEquals(listOf(kept), store.tables.value.people)
    }

    @Test
    fun `changes to someone no longer here are skipped, not failed`() = runTest {
        val store = store()
        val ming = store.add(code("B11300001", fall), "Ming", emptyMap())!!
        store.delete(ming.id, signIn)

        assertEquals(ImportedClassTableChange.SKIPPED, store.rename(ming.id, "Xiao Ming", signIn))
        assertEquals(ImportedClassTableChange.SKIPPED, store.delete(ming.id, signIn))
        assertEquals(
            ImportedClassTableChange.SKIPPED,
            store.updateCourses(ming.id, "1151", fall.courseNos, emptyList(), ming.importedAt),
        )
    }

    // --- Looking a term up again ---

    @Test
    fun `a new lookup replaces that term's courses and keeps the rest`() = runTest {
        val store = store()
        val circuits = Course(courseNo = "EE1010002", courseName = "Circuits")
        val ming = store.add(
            code("B11300001", fall, spring), "Ming", mapOf("1142" to listOf(circuits)),
        )!!
        val calculus = Course(courseNo = "MA1010001", courseName = "Calculus")

        val change = store.updateCourses(ming.id, "1151", fall.courseNos, listOf(calculus), ming.importedAt)

        assertEquals(ImportedClassTableChange.SAVED, change)
        val person = store().load().people.single()
        assertEquals(listOf("Calculus"), person.courses("1151").map { it.courseName })
        assertEquals(listOf("Circuits"), person.courses("1142").map { it.courseName })
        assertEquals(ming.importedAt, person.importedAt)
    }

    @Test
    fun `a lookup that started before the person was imported again is skipped`() = runTest {
        val store = store()
        val ming = store.add(code("B11300001", fall), "Ming", emptyMap(), Instant.ofEpochSecond(1_000))!!
        store.add(code("B11300001", fall), "", emptyMap(), Instant.ofEpochSecond(2_000))
        val stale = Course(courseNo = "CS1010001", courseName = "Old")

        val change = store.updateCourses(ming.id, "1151", fall.courseNos, listOf(stale), ming.importedAt)

        assertEquals(ImportedClassTableChange.SKIPPED, change)
        assertTrue(store.tables.value.people.single().courses("1151").isEmpty())
    }

    // --- Switching ---

    @Test
    fun `next goes through the user's own class table and then each person in import order`() = runTest {
        val store = store()
        val ming = store.add(code("B11300001", fall), "Ming", emptyMap())!!
        val hua = store.add(code("B11300002", fall), "Hua", emptyMap())!!

        val shown = (1..4).map {
            store.showNext()
            store.tables.value.shownPersonId
        }

        assertEquals(listOf(ming.id, hua.id, null, ming.id), shown)
    }

    @Test
    fun `previous swaps between the last two class tables, and goes on to the next with none to go back to`() =
        runTest {
            val store = store()
            val ming = store.add(code("B11300001", fall), "Ming", emptyMap())!!
            val hua = store.add(code("B11300002", fall), "Hua", emptyMap())!!

            // Before the first switch there is nothing to go back to.
            store.showPrevious()
            assertEquals(ming.id, store.tables.value.shownPersonId)

            store.show(hua.id)
            store.showPrevious()
            assertEquals(ming.id, store.tables.value.shownPersonId)
            store.showPrevious()
            assertEquals(hua.id, store.tables.value.shownPersonId)

            // Back to the user's own, which counts as a class table to go back to.
            store.show(null)
            store.showPrevious()
            assertEquals(hua.id, store.tables.value.shownPersonId)
            store.showPrevious()
            assertNull(store.tables.value.shownPersonId)

            // Once the one to go back to is deleted, the next one shows.
            store.show(ming.id)
            store.show(hua.id)
            store.delete(ming.id, signIn)
            store.showPrevious()
            assertNull(store.tables.value.shownPersonId)
        }

    @Test
    fun `a collector that switches as soon as it sees a class table leaves both flows on the one it switched to`() = runTest {
        val store = store()
        val ming = store.add(code("B11300001", fall), "Ming", emptyMap())!!
        val hua = store.add(code("B11300002", fall), "Hua", emptyMap())!!
        // Unconfined, so it runs inside the store's own publication.
        val switcher = launch(Dispatchers.Unconfined) {
            store.tables.collect { if (it.shownPersonId == ming.id) store.show(hua.id) }
        }
        try {
            store.show(ming.id)

            assertEquals(hua.id, store.tables.value.shownPersonId)
            assertEquals(hua.id, store.drawnTables.value.shownPersonId)
        } finally {
            switcher.cancel()
        }
    }

    @Test
    fun `deleting the shown person makes it the one to go back to, which then is gone`() = runTest {
        val store = store()
        val ming = store.add(code("B11300001", fall), "Ming", emptyMap())!!
        store.add(code("B11300002", fall), "Hua", emptyMap())
        store.show(ming.id)

        store.delete(ming.id, signIn)
        assertNull(store.tables.value.shownPersonId)
        store.showPrevious()

        assertEquals("Hua", store.tables.value.shownPerson?.nickname)
    }

    @Test
    fun `a person opens on the term on screen when they shared it, else on their latest`() {
        val person = ImportedPerson(
            id = "x", studentId = null, nickname = "Ming", importedAt = Instant.EPOCH, sharedAt = null,
            terms = listOf(
                ImportedPerson.Term("1142", emptyList(), emptyList()),
                ImportedPerson.Term("114H", emptyList(), emptyList()),
                ImportedPerson.Term("1151", emptyList(), emptyList()),
            ),
        )

        assertEquals(listOf("1151", "114H", "1142"), person.semesters)
        assertEquals("1142", person.semester(keeping = "1142"))
        assertEquals("1151", person.semester(keeping = "1132"))
    }

    @Test
    fun `the sign-out asks first only when it would delete imported class tables`() = runTest {
        val store = store()
        val asked = mutableListOf<String>()

        store.tables.value.requestSignOut(confirm = { asked += "confirm" }, signOut = { asked += "sign out" })
        store.add(code("B11300001", fall), "Ming", emptyMap())
        store.tables.value.requestSignOut(confirm = { asked += "confirm" }, signOut = { asked += "sign out" })

        assertEquals(listOf("sign out", "confirm"), asked)
    }

    // --- Pen pals ---

    private val signIn = SignInSeries().current
    private val liveOnly = PenPalAllows(liveClassTable = true, clubs = false, assignments = false)

    /** A pen pal as the list's read would add one; [id] is the pairing's. */
    private fun penPal(studentId: String, id: String = "6f1c2d1e-0b8a-4a57-9a8e-3c1f0e2d4b5${studentId.last()}") =
        ImportedPerson(
            id = id, studentId = studentId, nickname = studentId, importedAt = Instant.ofEpochMilli(1_791_900_000_500),
            sharedAt = null, terms = listOf(ImportedPerson.Term("1151", listOf("CS1010001"), emptyList())),
            penPal = PenPalRecord(
                name = "Lin", pairedAt = Instant.ofEpochMilli(1_791_000_000_123), allowsMe = liveOnly, iAllow = liveOnly,
            ),
        )

    private fun ImportedPerson.withPenPal(change: PenPalRecord.() -> PenPalRecord) = copy(penPal = penPal!!.change())

    /** What 4.1.x wrote, captured from its writer: no `penPal` and no `penPalsETag`. */
    private val fileBeforePenPals = """{"version":1,"owner":"B11300000","people":[{"id":"14a4c0f4-f086-447c-9080-f8ee54303d5c","nickname":"Hua","importedAtMillis":1791900000500,"terms":[{"semester":"1142","courseNos":["EE1010002"],"courses":[]}],"placement":"rotation"},{"id":"40637abf-241a-43ea-a9af-0bfe00ef9104","studentId":"B11300001","nickname":"Ming","importedAtMillis":1791900000500,"sharedAtMillis":1791871500000,"terms":[{"semester":"1151","courseNos":["CS1010001","MA1010001"],"courses":[{"courseNo":"CS1010001","courseName":"Data structures","instructor":"Teacher","credits":3.0,"classroom":"TR-313","enrolledCount":0,"maxCount":0,"scheduleJson":"{\"2\":[\"3\",\"4\"]}","classroomMapJson":"{\"2-3\":\"TR-313\",\"2-4\":\"TR-313\"}","isManual":false}]},{"semester":"1142","courseNos":["EE1010002"],"courses":[]}],"placement":"longPressMenu"}]}"""

    @Test
    fun `a file from before pen pals reads as imported class tables and is written back as it was`() = runTest {
        file.parentFile!!.mkdirs()
        file.writeText(fileBeforePenPals)
        val store = store()

        val people = store.load().people

        assertEquals(listOf("Hua", "Ming"), people.map { it.nickname })
        assertEquals(listOf(null, "B11300001"), people.map { it.studentId })
        assertEquals(listOf(null, Instant.ofEpochMilli(1_791_871_500_000)), people.map { it.sharedAt })
        assertEquals(listOf(ImportedPerson.Placement.ROTATION, ImportedPerson.Placement.LONG_PRESS_MENU), people.map { it.placement })
        assertEquals(listOf(null, null), people.map { it.penPal })
        val course = people.last().courses("1151").single()
        assertEquals("Data structures", course.courseName)
        assertEquals("TR-313", course.classroom(2, "4"))
        val tables = store.tables.value
        assertNull(tables.penPalsETag)
        assertTrue(tables.hasImportedClassTables)
        assertFalse(tables.hasPenPals)

        assertEquals(ImportedClassTableChange.SAVED, store.update(signIn) { it })
        assertEquals(fileBeforePenPals, file.readText())
        assertEquals(ImportedClassTableChange.SAVED, store.rename(people.first().id, "Hua", signIn))
        assertEquals(fileBeforePenPals, file.readText())
    }

    @Test
    fun `pen pals and the list's ETag are read back as they were kept`() = runTest {
        val full = penPal("B11300001").withPenPal {
            copy(
                paused = true, pausedBy = PausedBy.THEM, listed = PenPalVersions("3", "5", PenPalVersions.REFUSED),
                applied = PenPalRecord.Applied(classTable = "3"),
                clubs = listOf(PenPalClub(12, "#336699"), PenPalClub(40, null)),
                colors = mapOf("1151" to mapOf("CS1010001" to "#FF8000"), "1142" to emptyMap()),
            )
        }.copy(placement = ImportedPerson.Placement.OTHER, nickname = "\u5C0F\u6797")
        val bare = penPal("B11300002").withPenPal { copy(name = null) }.copy(terms = emptyList())
        val store = store()
        store.add(code("B11300003", fall), "Hua", emptyMap())

        assertEquals(ImportedClassTableChange.SAVED, store.update(signIn, ETagChange.Set("W/\"7\"")) { it + full + bare })

        val relaunched = store()
        assertEquals(store.tables.value.people, relaunched.load().people)
        assertEquals(full, relaunched.tables.value.people[1])
        assertEquals("W/\"7\"", relaunched.tables.value.penPalsETag)
    }

    /** The file keeps what the build before could read: the same ETag would hide what this one reads besides (tigerduck-backend#402). */
    @Test
    fun `after an app update the pen pals show as they were, with no ETag and no version read`() = runTest {
        fun build(version: Int) = ImportedClassTableStore({ file }, { account }, Dispatchers.Unconfined, appVersion = version)
        val lin = penPal("B11300001").withPenPal {
            copy(
                listed = PenPalVersions("3", "5", "8"), applied = PenPalRecord.Applied("3", "5"),
                clubs = listOf(PenPalClub(12, null)), colors = mapOf("1151" to mapOf("CS1010001" to "#FF8000")),
            )
        }
        build(1).update(signIn, ETagChange.Set("W/\"7\"")) { listOf(lin) }
        val written = file.readText()
        assertEquals("W/\"7\"", build(1).load().penPalsETag)

        val unread = lin.withPenPal { copy(applied = PenPalRecord.Applied()) }
        val updated = build(2)
        assertNull(updated.load().penPalsETag)
        assertEquals(listOf(unread), updated.tables.value.people)

        // A file from before the key was written by another build too.
        file.writeText(written.replace(",\"penPalsReadBy\":1", ""))
        assertNotEquals(written, file.readText())
        val legacy = build(1)
        assertNull(legacy.load().penPalsETag)
        assertEquals("the pen pal survives, to be read again", listOf(unread), legacy.tables.value.people)

        // A write before the first run's answer leaves them to be read again.
        file.writeText(written)
        val renaming = build(2)
        renaming.rename(lin.id, "Mei", signIn)
        val relaunched = build(2)
        assertNull(relaunched.load().penPalsETag)
        assertEquals(listOf(unread.copy(nickname = "Mei")), relaunched.tables.value.people)
        relaunched.update(signIn, ETagChange.Set("W/\"8\"")) { it }
        assertEquals("W/\"8\"", build(2).load().penPalsETag)
    }

    @Test
    fun `a pen pal's value this build does not know, or a key it does not know, reads as absent`() = runTest {
        val lin = penPal("B11300001").withPenPal { copy(pausedBy = PausedBy.BOTH) }
        store().update(signIn) { listOf(lin) }
        val kept = file.readText()
        file.writeText(kept.replace("\"pausedBy\":\"both\"", "\"pausedBy\":\"someone new\",\"sharesSomethingNew\":true"))
        assertNotEquals(kept, file.readText())

        assertEquals(listOf(lin.withPenPal { copy(pausedBy = null) }), store().load().people)
    }

    @Test
    fun `a pen pal's value of another shape reads as absent, and what it came from is read again`() = runTest {
        val lin = penPal("B11300001").withPenPal {
            copy(
                name = "Lin", listed = PenPalVersions("3", "5", "8"), applied = PenPalRecord.Applied("3", "5"),
                clubs = listOf(PenPalClub(12, null)), colors = mapOf("1151" to mapOf("CS1010001" to "#FF8000")),
            )
        }
        store().update(signIn) { listOf(lin) }
        val kept = file.readText()
        file.writeText(
            kept.replace("\"name\":\"Lin\"", "\"name\":5")
                .replace("\"assignments\":\"8\"", "\"assignments\":8")
                .replace(Regex("\"clubs\":\\[[^\\]]*\\]"), "\"clubs\":\"twelve\"")
                .replace(Regex("\"colors\":\\{.*?\\}\\}"), "\"colors\":[]"),
        )

        val read = store().load().people.single().penPal!!

        assertNull(read.name)
        assertNull(read.listed)
        // Without the clubs or the colors, the version they were read at goes too, so the next run reads them again.
        assertTrue(read.clubs.isEmpty())
        assertTrue(read.colors.isEmpty())
        assertEquals(PenPalRecord.Applied(), read.applied)
        assertEquals(lin.penPal!!.pairedAt, read.pairedAt)
    }

    @Test
    fun `a pen pal missing its pairing time or a side's switches leaves the file unread and unwritten`() = runTest {
        store().update(signIn) { listOf(penPal("B11300001")) }
        val good = file.readText()

        for (broken in listOf(
            good.replace(Regex("\"pairedAtMillis\":\\d+,"), ""),
            good.replace(Regex("\"pairedAtMillis\":\\d+"), "\"pairedAtMillis\":\"soon\""),
            good.replace(Regex("\"allowsMe\":\\{[^}]*\\},"), ""),
            good.replace(Regex("\"iAllow\":\\{[^}]*\\},"), ""),
            good.replace("\"clubs\":false", "\"clubs\":\"no\""),
            good.replace("\"penPal\":{", "\"penPal\":\"yes\",\"was\":{"),
        )) {
            assertNotEquals(good, broken)
            file.writeText(broken)
            val store = store()

            assertNull(store.add(code("B11300002", fall), "Hua", emptyMap()))
            assertEquals(ImportedClassTableChange.FAILED, store.update(signIn) { it })
            assertEquals(broken, file.readText())
            assertTrue(store.tables.value.people.isEmpty())
        }
    }

    @Test
    fun `the share code of a pen pal whose class table is not live takes its place, and a live one is read again`() = runTest {
        val store = store()
        val at = Instant.ofEpochMilli(1_791_950_000_000)
        val sharedAt = Instant.ofEpochSecond(1_791_871_500)
        val circuits = listOf(Course(courseNo = "EE1010002", courseName = "Circuits"))
        val read = penPal("B11300001").copy(nickname = "Lin", placement = ImportedPerson.Placement.OTHER).withPenPal {
            copy(listed = PenPalVersions("3", "5", ""), applied = PenPalRecord.Applied("3", "5"))
        }
        val notLive = listOf(
            read.withPenPal { copy(allowsMe = allowsMe.copy(liveClassTable = false)) },
            read.withPenPal { copy(paused = true) },
            read.withPenPal { copy(listed = PenPalVersions(PenPalVersions.REFUSED, "5", "")) },
        )
        for (person in notLive) {
            store.update(signIn) { listOf(person) }
            assertTrue(store.takesShareCode(person))

            val added = store.add(code("B11300001", spring, sharedAt = sharedAt), "Someone", mapOf("1142" to circuits), importedAt = at)

            // The code's table under the pen pal's own id, name and place; read again once it is live.
            val expected = person.copy(
                importedAt = at, sharedAt = sharedAt, terms = listOf(ImportedPerson.Term("1142", spring.courseNos, circuits)),
            ).withPenPal { copy(applied = applied.copy(classTable = null), tableFromCode = true) }
            assertEquals(expected, added)
            assertEquals(listOf(expected), store.tables.value.people)
            assertEquals(listOf(expected), store().load().people)
            // On this phone alone, so a sign-out asks first; a table the backend serves again is not.
            assertFalse(ImportedClassTables(listOf(person)).hasImportedClassTables)
            assertTrue(store().load().hasImportedClassTables)
            assertFalse(ImportedClassTables(listOf(expected.copy(penPal = read.penPal!!.copy(tableFromCode = true)))).hasImportedClassTables)
        }
    }

    @Test
    fun `no pen pal takes a share code while the device's own sync hides them`() = runTest {
        val person = penPal("B11300001").withPenPal { copy(allowsMe = allowsMe.copy(liveClassTable = false)) }
        val hidden = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined) { true }
        assertFalse(hidden.takesShareCode(person))
        assertTrue(hidden.takesShareCode(person.copy(penPal = null)))
    }

    @Test
    fun `a pen pal's share code adds nothing and returns the pen pal`() = runTest {
        val store = store()
        val lin = penPal("B11300001").withPenPal { copy(listed = PenPalVersions("3", "5", "")) }
        store.update(signIn) { listOf(lin) }
        val kept = file.readText()

        val added = store.add(
            code("B11300001", spring, sharedAt = Instant.ofEpochSecond(1_791_871_500)), "Someone",
            mapOf("1142" to listOf(Course(courseNo = "EE1010002", courseName = "Circuits"))),
        )

        assertEquals(lin, added)
        assertEquals(listOf(lin), store.tables.value.people)
        assertEquals(kept, file.readText())
    }

    @Test
    fun `a pen pal is not deleted, as only ending the pairing removes one`() = runTest {
        val store = store()
        val lin = penPal("B11300001")
        store.update(signIn) { listOf(lin) }

        assertEquals(ImportedClassTableChange.SKIPPED, store.delete(lin.id, signIn))

        assertEquals(listOf(lin), store.tables.value.people)
        assertEquals(listOf(lin), store().load().people)
    }

    @Test
    fun `an update for a sign-in that ended writes nothing`() = runTest {
        val series = SignInSeries()
        val ended = series.current
        val store = store()
        store.add(code("B11300001", fall), "Ming", emptyMap())
        val kept = file.readText()
        series.end()

        // The edit is not even run, as what it looks for may be gone with the sign-out's clearing.
        val change = store.update(ended, ETagChange.Set("W/\"1\"")) { error("edited for a sign-in that ended") }

        assertEquals(ImportedClassTableChange.SKIPPED, change)
        assertEquals(kept, file.readText())
        assertEquals(listOf("Ming"), store.nicknames())
        assertNull(store.tables.value.penPalsETag)
    }

    @Test
    fun `an update whose sign-in ends while it runs writes nothing`() = runTest {
        val series = SignInSeries()
        val store = store()
        store.add(code("B11300001", fall), "Ming", emptyMap())
        val kept = file.readText()

        val change = store.update(series.current, ETagChange.Set("W/\"1\"")) { people ->
            series.end()
            people + penPal("B11300002")
        }

        assertEquals(ImportedClassTableChange.SKIPPED, change)
        assertEquals(kept, file.readText())
        assertEquals(listOf("Ming"), store.nicknames())
        assertNull(store.tables.value.penPalsETag)
    }

    @Test
    fun `signing out drops the pen pals and the list's ETag with the imported class tables, drawn ones too`() = runTest {
        val store = store()
        val ming = store.add(code("B11300002", fall), "Ming", emptyMap())!!
        val lin = penPal("B11300001")
        store.update(signIn, ETagChange.Set("W/\"7\"")) { it + lin }
        store.show(lin.id)
        assertEquals(listOf(ming.id, lin.id), store.drawnTables.value.people.map { it.id })

        store.clearForSignOut()

        assertEquals(ImportedClassTables(), store.tables.value)
        assertEquals(ImportedClassTables(), store.drawnTables.value)
        assertFalse(file.exists())
        val relaunched = store().load()
        assertTrue(relaunched.people.isEmpty())
        assertNull(relaunched.penPalsETag)
    }

    @Test
    fun `a list's ETag kept with no one in the list is still the signed-in account's`() = runTest {
        store().update(signIn, ETagChange.Set("W/\"7\"")) { emptyList() }
        assertEquals("W/\"7\"", store().load().penPalsETag)
        val inMemory = store().also { it.load() }
        inMemory.accountDidSignIn("B11399999")
        assertNull(inMemory.tables.value.penPalsETag)
        assertFalse(file.exists())

        // Deleting the last imported class table leaves the ETag the account's too.
        val store = store()
        val ming = store.add(code("B11300001", fall), "Ming", emptyMap())!!
        store.update(signIn, ETagChange.Set("W/\"8\"")) { it }
        store.delete(ming.id, signIn)
        account = "B11399999"
        assertNull(store().load().penPalsETag)
        assertFalse(file.exists())
    }

    @Test
    fun `a person whose record is written as null is an imported class table`() = runTest {
        file.parentFile!!.mkdirs()
        file.writeText(fileBeforePenPals.replace("\"placement\":\"rotation\"}", "\"placement\":\"rotation\",\"penPal\":null}"))

        val people = store().load().people

        assertEquals(listOf("Hua", "Ming"), people.map { it.nickname })
        assertEquals(listOf(null, null), people.map { it.penPal })
    }

    @Test
    fun `an update that removes the shown person shows the user's own class table`() = runTest {
        val store = store()
        val hua = store.add(code("B11300003", fall), "Hua", emptyMap())!!
        val lin = penPal("B11300001")
        store.update(signIn) { it + lin }
        store.show(lin.id)

        store.update(signIn) { people -> people.map { if (it.id == lin.id) it.copy(nickname = "Lin") else it } }
        assertEquals(lin.id, store.tables.value.shownPersonId)

        assertEquals(ImportedClassTableChange.SAVED, store.update(signIn) { people -> people.filter { it.id != lin.id } })
        assertNull(store.tables.value.shownPersonId)
        // As after a deletion, the one gone is no class table to go back to.
        store.showPrevious()
        assertEquals(hua.id, store.tables.value.shownPersonId)
    }

    @Test
    fun `the list's ETag stays through other changes until an update sets or clears it`() = runTest {
        val store = store()
        val ming = store.add(code("B11300002", fall), "Ming", emptyMap())!!
        store.update(signIn, ETagChange.Set("W/\"7\"")) { it + penPal("B11300001") }

        store.rename(ming.id, "Xiao Ming", signIn)
        store.update(signIn) { it }
        assertEquals("W/\"7\"", store.tables.value.penPalsETag)
        assertEquals("W/\"7\"", store().load().penPalsETag)

        assertEquals(ImportedClassTableChange.SAVED, store.update(signIn, ETagChange.Clear) { it })
        assertNull(store.tables.value.penPalsETag)
        assertNull(store().load().penPalsETag)
        assertFalse(file.readText().contains("penPalsETag"))
        store.update(signIn, ETagChange.Set(null)) { it }
        assertNull(store().load().penPalsETag)
    }

    @Test
    fun `pen pals an update brings to an empty store are the signed-in account's`() = runTest {
        store().update(signIn) { listOf(penPal("B11300001")) }
        assertEquals(1, store().load().people.size)

        account = "B11399999"
        assertTrue(store().load().people.isEmpty())
        assertFalse(file.exists())
    }

    @Test
    fun `the sign-out asks only for imported class tables, while the list and the switcher count pen pals too`() = runTest {
        val store = store()
        val asked = mutableListOf<String>()
        store.update(signIn) { listOf(penPal("B11300001")) }

        val penPalsOnly = store.tables.value
        assertTrue(penPalsOnly.hasPeople)
        assertTrue(penPalsOnly.hasPenPals)
        assertFalse(penPalsOnly.hasImportedClassTables)
        penPalsOnly.requestSignOut(confirm = { asked += "confirm" }, signOut = { asked += "sign out" })
        store.add(code("B11300002", fall), "Hua", emptyMap())
        store.tables.value.requestSignOut(confirm = { asked += "confirm" }, signOut = { asked += "sign out" })

        assertEquals(listOf("sign out", "confirm"), asked)
        assertFalse(ImportedClassTables().hasPeople)
    }

    @Test
    fun `drawn people leave the pen pals out while the device's own sync pauses them`() = runTest {
        val ming = ImportedPerson("m", "B11300002", "Ming", Instant.EPOCH, null, emptyList())
        val lin = penPal("B11300001")
        val showingLin = ImportedClassTables(listOf(ming, lin), shownPersonId = lin.id, penPalsETag = "W/\"7\"")

        assertSame(showingLin, showingLin.drawn(ownSyncPausesPenPals = false))
        val drawn = showingLin.drawn(ownSyncPausesPenPals = true)
        assertEquals(listOf(ming), drawn.people)
        assertNull(drawn.shownPersonId)
        assertEquals(ming.id, showingLin.copy(shownPersonId = ming.id).drawn(ownSyncPausesPenPals = true).shownPersonId)

        // Until the device's own sync is wired in, every class table draws everyone.
        val store = store()
        store.update(signIn) { listOf(ming, lin) }
        assertEquals(store.tables.value, store.drawnTables.value)
    }
}
