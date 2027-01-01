package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalAssignment
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.penpal.PenPalRefresh
import org.ntust.app.tigerduck.penpal.PenPalVersions
import org.ntust.app.tigerduck.penpal.quietListEdits
import org.ntust.app.tigerduck.ui.screen.classtable.ShownClassTable
import org.ntust.app.tigerduck.ui.screen.classtable.ShownPersonActions
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleRoutes
import org.ntust.app.tigerduck.util.JvmContext
import java.io.File
import java.time.Instant
import java.util.Date

/**
 * A pen pal's assignments on their class table (iOS SharedAssignments.swift:14-58 and
 * ClassTableSwitchingTests): the grid marks the courses of the term shown with one unfinished, the
 * course sheet lists those by due date with `pen-pal-` ids, and a row opens its own page, never
 * Moodle's. Nothing shows while the pen pal is paused, frozen or keeps them, nor on anyone else's
 * class table, and none of them is ever the user's own assignment.
 */
class PenPalShownAssignmentsTest {

    private val soon = Instant.ofEpochSecond(1_797_000_000)

    private fun assignment(id: Long, title: String, courseNo: String = "CS1010001", semester: String = "1151", due: Instant?, done: Boolean = false) =
        PenPalAssignment(id, semester, courseNo, title, due, cutoffAt = null, description = "$title\nmore", done = done)

    private val held = PenPalRefresh.HeldAssignments(
        "7",
        listOf(
            assignment(1, "Later", due = soon.plusSeconds(86_400)), assignment(2, "Sooner &amp; first", due = soon),
            assignment(3, "No due", due = null), assignment(4, "Done", due = soon, done = true),
            assignment(5, "Another course", courseNo = "MA1010001", due = soon), assignment(6, "Another term", semester = "1142", due = soon),
            assignment(7, "Only done", courseNo = "EE1010002", due = soon, done = true),
        ),
    )

    private val all = PenPalAllows(latestClassTable = true, pastClassTables = true, clubs = true, assignments = true)

    private fun record(allowsMe: PenPalAllows = all, paused: Boolean = false, assignments: String = "7") =
        PenPalRecord("Lin", Instant.EPOCH, allowsMe, all, paused = paused, listed = PenPalVersions("3", "5", assignments))

    private fun person(id: String = LIN, penPal: PenPalRecord? = record()) = ImportedPerson(
        id = id, studentId = "B11300009", nickname = "Pal", importedAt = Instant.EPOCH, sharedAt = null,
        terms = listOf(ImportedPerson.Term("1151", listOf("CS1010001"), emptyList()), ImportedPerson.Term("1142", emptyList(), emptyList())),
        penPal = penPal,
    )

    private fun table(person: ImportedPerson?, semester: String = "1151") =
        ShownClassTable(person, semester, listOf("1151", "1142"), emptyList(), switches = 1)

    private fun shown(person: ImportedPerson? = person(), semester: String = "1151", held: PenPalRefresh.HeldAssignments = this.held) =
        ShownPenPalAssignments.of(table(person, semester), mapOf(LIN to held))

    @Test
    fun `the course sheet lists the pen pal's unfinished assignments of the course and term shown, by due date`() {
        val listed = shown().listed("CS1010001")

        assertEquals(listOf("Sooner & first", "Later", "No due"), listed.map { it.title })
        assertEquals(listOf("pen-pal-2", "pen-pal-1", "pen-pal-3"), listed.map { it.assignmentId })
        assertEquals(listOf(Date.from(soon), Date.from(soon.plusSeconds(86_400)), null), listed.map { it.dueDate })
        assertTrue(listed.all { it.courseNo == "CS1010001" && it.semester == "1151" && !it.isCompleted && it.moodleUrl == null })
        assertEquals(listOf("Another term"), shown(semester = "1142").listed("CS1010001").map { it.title })
    }

    @Test
    fun `the grid marks only the courses of the term shown with an unfinished assignment`() {
        assertEquals(setOf("CS1010001", "MA1010001"), shown().courseNos)
        assertEquals(setOf("CS1010001"), shown(semester = "1142").courseNos)
        assertEquals(emptySet<String>(), shown(held = PenPalRefresh.HeldAssignments("7", listOf(assignment(4, "Done", due = soon, done = true)))).courseNos)
    }

    @Test
    fun `nothing shows while the pen pal is paused, frozen, keeps their assignments or was refused`() {
        val keeping = listOf(
            record(paused = true),
            record(allowsMe = all.copy(latestClassTable = false, pastClassTables = false)),
            record(allowsMe = all.copy(assignments = false)),
            record(assignments = PenPalVersions.REFUSED),
            record().copy(listed = null),
        )
        for (penPal in keeping) {
            val shown = shown(person(penPal = penPal))
            assertEquals(LIN, shown.personId)
            assertEquals(emptySet<String>(), shown.courseNos)
            assertEquals(emptyList<Assignment>(), shown.listed("CS1010001"))
            assertNull(shown.find(LIN, 2, "CS1010001", "1151"))
        }
    }

    @Test
    fun `none on the user's own class table, nor on an imported one`() {
        val own = shown(person = null)
        assertNull(own.personId)
        assertEquals(emptySet<String>(), own.courseNos)

        val imported = ShownPenPalAssignments.of(table(person(id = "ming", penPal = null)), mapOf(LIN to held, "ming" to held))
        assertEquals("ming", imported.personId)
        assertEquals(emptyList<Assignment>(), imported.listed("CS1010001"))
        assertNull(imported.find("ming", 2, "CS1010001", "1151"))
    }

    @Test
    fun `an open page finds its assignment while it is listed, and nothing once it is done, gone or another table shows`() {
        assertEquals("Sooner &amp; first", shown().find(LIN, 2, "CS1010001", "1151")?.title)
        assertEquals("Another term", shown().find(LIN, 6, "CS1010001", "1142")?.title)
        assertNull(shown().find(LIN, 4, "CS1010001", "1151"))
        assertNull(shown().find(LIN, 99, "CS1010001", "1151"))
        assertNull(shown().find("ming", 2, "CS1010001", "1151"))
        assertNull(shown(held = PenPalRefresh.HeldAssignments("8", emptyList())).find(LIN, 2, "CS1010001", "1151"))
    }

    @Test
    fun `an open page closes once its assignment is listed under another course or term`() {
        fun relinked(courseNo: String, semester: String) =
            shown(held = PenPalRefresh.HeldAssignments("8", listOf(assignment(2, "Sooner", courseNo = courseNo, semester = semester, due = soon))))

        assertNull("another course", relinked("MA1010001", "1151").find(LIN, 2, "CS1010001", "1151"))
        assertNull("another term", relinked("CS1010001", "1142").find(LIN, 2, "CS1010001", "1151"))
        assertEquals("Sooner", relinked("MA1010001", "1142").find(LIN, 2, "MA1010001", "1142")?.title)
    }

    @Test
    fun `badges drawn for one class table mark none on another they have not followed yet`() {
        val own = CourseBadges(null, "1151", setOf("CS1010001"))
        assertEquals(setOf("CS1010001"), own.on(table(null)))
        assertEquals("the user's own badges are no one term's", setOf("CS1010001"), own.on(table(null, "1142")))
        assertEquals(emptySet<String>(), own.on(table(person())))

        val lin = CourseBadges(LIN, "1151", setOf("CS1010001"))
        assertEquals(setOf("CS1010001"), lin.on(table(person())))
        assertEquals(emptySet<String>(), lin.on(table(null)))
        assertEquals(emptySet<String>(), lin.on(table(person(), "1142")))
        assertEquals(emptySet<String>(), lin.on(table(person(id = "ming", penPal = null))))
        assertEquals("drawn as they stop sharing them", emptySet<String>(), lin.on(table(person(penPal = record(allowsMe = all.copy(assignments = false))))))
    }

    @Test
    fun `the shown person's actions follow each class table drawn and each read of the assignments`() = runBlocking {
        val store = ImportedClassTableStore({ ImportedClassTableStore.fileIn(JvmContext()) }, { "B11300000" }, Dispatchers.Unconfined)
        val reads = MutableStateFlow(emptyMap<String, PenPalRefresh.HeldAssignments>())
        val actions = ShownPersonActions(store, { _, _, _, _ -> null }, {}, {}, { _, _, _ -> }, emptyFlow(), assignments = reads, edits = quietListEdits(store))
        val tables = MutableStateFlow(table(null))
        val seen = mutableListOf<ShownPenPalAssignments>()
        val watching = launch(Dispatchers.Unconfined) { actions.penPalAssignments(tables).collect { seen += it } }
        suspend fun now(): ShownPenPalAssignments { yield(); return seen.last() }

        assertNull(now().personId)
        tables.value = table(person())
        assertEquals(LIN to emptySet<String>(), now().let { it.personId to it.courseNos })
        reads.value = mapOf(LIN to held)
        assertEquals(setOf("CS1010001", "MA1010001"), now().courseNos)
        tables.value = table(person(), semester = "1142")
        assertEquals(setOf("CS1010001"), now().courseNos)
        tables.value = table(person(penPal = record(allowsMe = all.copy(assignments = false))))
        assertEquals(emptySet<String>(), now().courseNos)
        watching.cancel()
    }

    @Test
    fun `a row of the course sheet opens a pen pal's assignment on its own page, never Moodle, and the user's own on Moodle`() {
        val theirs = shown().listed("CS1010001").first()
        val own = Assignment("2", "CS1010001", "Data Structures", "Own", dueDate = null)

        assertEquals("penPalAssignment/$LIN/1151/CS1010001/2", PenPalAssignmentRoutes.forRow(theirs, LIN, moodleCourseId = 31))
        assertNull(PenPalAssignmentRoutes.forRow(theirs, personId = null, moodleCourseId = 31))
        assertNull(PenPalAssignmentRoutes.forRow(theirs.copy(assignmentId = "pen-pal-x"), LIN, moodleCourseId = 31))
        assertNull(PenPalAssignmentRoutes.forRow(theirs.copy(semester = null), LIN, moodleCourseId = 31))
        assertEquals(MoodleRoutes.assignment(31, "2"), PenPalAssignmentRoutes.forRow(own, LIN, moodleCourseId = 31))
        assertEquals(MoodleRoutes.assignment(0, "2"), PenPalAssignmentRoutes.forRow(own, null, moodleCourseId = null))
        assertEquals(
            PenPalAssignmentRoutes.ASSIGNMENT.replace("{personId}", LIN).replace("{semester}", "1151").replace("{courseNo}", "CS1010001")
                .replace("{assignmentId}", "2"),
            PenPalAssignmentRoutes.assignment(LIN, "1151", "CS1010001", 2),
        )
    }

    /**
     * A pen pal's assignments are never the user's own: nothing that holds or lists them names the cache, and
     * the class table's own list of assignments, which the cache keeps, is never given them.
     */
    @Test
    fun `a pen pal's assignments never reach the cache`() {
        val holders = listOf("penpal/ShownPenPalAssignments.kt", "penpal/PenPalAssignmentScreen.kt", "ShownPersonActions.kt", "CourseDetailSheetPage.kt")
        for (path in holders) {
            val text = source(path)
            for (name in listOf("DataCache", "dataCache", "saveAssignments", "updateAssignments", "storeAssignments")) {
                assertFalse("$path names $name", name in text)
            }
        }
        val viewModel = source("ClassTableViewModel.kt").lines()
        val penPal = viewModel.filter { "penPalAssignments" in it }
        assertTrue("the class table no longer holds the pen pal's assignments", penPal.isNotEmpty())
        // Their own line and the badges' alone: any other use, as a read into a local, is to be looked at here.
        assertEquals("the class table's uses of a pen pal's assignments: $penPal", 2, penPal.size)
        for (line in penPal) {
            for (name in listOf("_assignments", "dataCache", "moodleService", "notificationScheduler", "widgetUpdater")) {
                assertFalse("the class table hands a pen pal's assignments to $name: $line", name in line)
            }
        }
    }

    private fun source(path: String): String {
        val rel = "src/main/java/org/ntust/app/tigerduck/ui/screen/classtable/$path"
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            File(dir, rel).let { if (it.isFile) return it.readText() }
            File(dir, "app/$rel").let { if (it.isFile) return it.readText() }
            dir = dir.parentFile
        }
        throw AssertionError("Could not locate $rel")
    }

    private companion object {
        const val LIN = "0b8f5f2e-6a43-4c8e-9a0c-2f4b7f7b9d11"
    }
}
