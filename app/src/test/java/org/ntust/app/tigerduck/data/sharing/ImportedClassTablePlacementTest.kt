package org.ntust.app.tigerduck.data.sharing

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.ntust.app.tigerduck.data.sharing.ClassTableShareCode.Format
import org.ntust.app.tigerduck.data.sharing.ClassTableShareCode.Term
import org.ntust.app.tigerduck.data.sharing.ImportedPerson.Placement
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import java.time.Instant

/**
 * Where the class table switcher lists each imported person: the double tap's rotation, the
 * long-press menu or Other, kept in the store's file. Ported from iOS `ImportedClassTableStoreTests`.
 */
class ImportedClassTablePlacementTest {

    /** The sign-in the list is edited under. */
    private val signIn = SignInSeries().current

    private val context: Context = JvmContext()
    private val file get() = ImportedClassTableStore.fileIn(context)

    private fun store() = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined)

    private val fall = Term("1151", listOf("CS1010001"))

    private suspend fun ImportedClassTableStore.import(studentId: String, nickname: String) =
        add(ClassTableShareCode(Format.TIGER_DUCK, studentId, null, listOf(fall)), nickname, emptyMap())!!

    private fun ImportedClassTableStore.placements() = tables.value.people.map { it.nickname to it.placement }

    @Test
    fun `a new import goes in the rotation, and an import again, a rename and a new lookup keep its placement`() = runTest {
        val store = store()
        val ming = store.import("B11300001", "Ming")
        assertEquals(Placement.ROTATION, ming.placement)

        store.move(ming.id, Placement.OTHER, before = null, signIn)
        store.import("B11300001", "Someone else")
        store.rename(ming.id, "Xiao Ming", signIn)
        val importedAt = store.tables.value.people.single().importedAt
        store.updateCourses(ming.id, "1151", listOf("CS1010001"), listOf(Course(courseNo = "CS1010001", courseName = "C")), importedAt)

        assertEquals(listOf("Xiao Ming" to Placement.OTHER), store.placements())
    }

    @Test
    fun `a move puts someone right before another of that placement, or after everyone there`() = runTest {
        val store = store()
        val ming = store.import("B11300001", "Ming")
        val hua = store.import("B11300002", "Hua")
        val wen = store.import("B11300003", "Wen")
        val lin = store.import("B11300004", "Lin")

        assertEquals(ImportedClassTableChange.SAVED, store.move(wen.id, Placement.LONG_PRESS_MENU, before = null, signIn))
        store.move(ming.id, Placement.LONG_PRESS_MENU, before = wen.id, signIn)
        // Hua is not in the long-press menu, so Lin goes after everyone there.
        store.move(lin.id, Placement.LONG_PRESS_MENU, before = hua.id, signIn)
        assertEquals(
            listOf(
                "Hua" to Placement.ROTATION, "Ming" to Placement.LONG_PRESS_MENU,
                "Wen" to Placement.LONG_PRESS_MENU, "Lin" to Placement.LONG_PRESS_MENU,
            ),
            store.placements(),
        )
        assertEquals(ImportedClassTableChange.SKIPPED, store.move(hua.id, Placement.OTHER, before = hua.id, signIn))
        assertEquals(ImportedClassTableChange.SKIPPED, store.move("gone", Placement.OTHER, before = null, signIn))
        store.move(wen.id, Placement.ROTATION, before = hua.id, signIn)

        assertEquals(
            listOf(
                "Wen" to Placement.ROTATION, "Hua" to Placement.ROTATION,
                "Ming" to Placement.LONG_PRESS_MENU, "Lin" to Placement.LONG_PRESS_MENU,
            ),
            store.placements(),
        )
        assertEquals(store.tables.value.people, store().load().people)
    }

    @Test
    fun `a file from before placements, or with one this build does not know, reads as the rotation`() = runTest {
        val store = store()
        store.import("B11300001", "Ming")
        store.import("B11300002", "Hua")
        val text = file.readText()
        val people = store.tables.value.people
        file.writeText(
            text.replaceFirst(",\"placement\":\"rotation\"", "")
                .replaceFirst("\"placement\":\"rotation\"", "\"placement\":\"pinned\""),
        )
        assertEquals(1, Regex("\"placement\"").findAll(file.readText()).count())

        assertEquals(people.map { it.copy(placement = Placement.ROTATION) }, store().load().people)
    }

    @Test
    fun `next goes through the user's own class table and the rotation only`() = runTest {
        val store = store()
        val ming = store.import("B11300001", "Ming")
        val hua = store.import("B11300002", "Hua")
        val wen = store.import("B11300003", "Wen")
        store.move(hua.id, Placement.LONG_PRESS_MENU, before = null, signIn)
        store.move(wen.id, Placement.OTHER, before = null, signIn)

        val shown = (1..3).map {
            store.showNext()
            store.tables.value.shownPersonId
        }
        assertEquals(listOf(ming.id, null, ming.id), shown)

        // From someone outside the rotation, the next is the rotation's first.
        store.show(wen.id)
        store.showNext()
        assertEquals(ming.id, store.tables.value.shownPersonId)
        store.move(ming.id, Placement.OTHER, before = null, signIn)
        store.show(hua.id)
        store.showNext()
        assertNull(store.tables.value.shownPersonId)
    }

    @Test
    fun `an unknown placement on a person read back is the rotation, as is a missing one`() {
        assertEquals(Placement.ROTATION, Placement.stored(null))
        assertEquals(Placement.ROTATION, Placement.stored("pinned"))
        assertEquals(Placement.LONG_PRESS_MENU, Placement.stored("longPressMenu"))
        assertEquals(Placement.OTHER, Placement.stored(Placement.OTHER.stored))
    }

    // --- Pen pals while the device's own sync pauses them ---

    private val switches = PenPalAllows(latestClassTable = true, pastClassTables = true, clubs = false, assignments = false)

    private fun penPal(studentId: String) = ImportedPerson(
        id = "6f1c2d1e-0b8a-4a57-9a8e-3c1f0e2d4b5a", studentId = studentId, nickname = "Lin",
        importedAt = Instant.ofEpochMilli(1_791_900_000_500), sharedAt = null, terms = emptyList(),
        penPal = PenPalRecord(name = null, pairedAt = Instant.ofEpochMilli(1_791_000_000_000), allowsMe = switches, iAllow = switches),
    )

    /** Ming, the pen pal Lin and Hua, all three in the rotation, in a store whose pen pals [paused] says are paused. */
    private suspend fun rotation(paused: Boolean): Triple<ImportedClassTableStore, List<String>, String> {
        val store = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined, pausesPenPals = { paused })
        val ming = store.import("B11300001", "Ming")
        val lin = penPal("B11300002")
        store.update(SignInSeries().current) { it + lin }
        val hua = store.import("B11300003", "Hua")
        return Triple(store, listOf(ming.id, lin.id, hua.id), lin.id)
    }

    private fun ImportedClassTableStore.nextFour() = (1..4).map {
        showNext()
        tables.value.shownPersonId
    }

    @Test
    fun `next goes through pen pals in the rotation like anyone else`() = runTest {
        val (store, ids, _) = rotation(paused = false)

        assertEquals(ids + null, store.nextFour())
    }

    @Test
    fun `while the device's own sync pauses pen pals, next, previous and show skip them`() = runTest {
        val (store, ids, lin) = rotation(paused = true)
        val (ming, _, hua) = ids

        assertEquals(listOf(ming, hua, null, ming), store.nextFour())
        store.show(lin)
        assertEquals(ming, store.tables.value.shownPersonId)
        store.showPrevious()
        assertNull(store.tables.value.shownPersonId)

        // The list still names Lin; no class table draws Lin.
        assertEquals(ids, store.tables.value.people.map { it.id })
        assertEquals(listOf(ming, hua), store.drawnTables.value.people.map { it.id })
    }

    @Test
    fun `the switches read the device's own sync as it is now, before the class tables are drawn again`() = runTest {
        var paused = false
        val store = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined, pausesPenPals = { paused })
        val ming = store.import("B11300001", "Ming")
        store.update(SignInSeries().current) { it + penPal("B11300002") }
        val hua = store.import("B11300003", "Hua")
        store.show(ming.id)

        paused = true
        store.showNext()

        assertEquals(hua.id, store.tables.value.shownPersonId)
    }

    @Test
    fun `a write that puts someone in the shown person's place shows them, and a pick made before it stands`() = runTest {
        val store = store()
        val signIn = SignInSeries().current
        val ming = store.import("B11300001", "Ming")
        val lin = penPal("B11300001")
        val becomesLin = { people: List<ImportedPerson> -> people.map { if (it.id == ming.id) lin else it } }

        store.show(ming.id)
        store.update(signIn, renamed = { mapOf(ming.id to lin.id) }, edit = becomesLin)
        assertEquals(lin.id, store.tables.value.shownPersonId)

        store.update(signIn) { listOf(ming) }
        store.show(ming.id)
        store.show(null)
        store.update(signIn, renamed = { mapOf(ming.id to lin.id) }, edit = becomesLin)
        assertNull("the user's own, picked before the write", store.tables.value.shownPersonId)
    }

    @Test
    fun `someone put in the shown person's place while no class table draws them shows nothing of theirs later`() = runTest {
        var paused = true
        val store = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined, pausesPenPals = { paused })
        val signIn = SignInSeries().current
        val ming = store.import("B11300001", "Ming")
        val lin = penPal("B11300001")
        store.show(ming.id)

        store.update(signIn, renamed = { mapOf(ming.id to lin.id) }) { people -> people.map { if (it.id == ming.id) lin else it } }
        paused = false
        store.redraw()

        assertNull("the pen pal shows only once picked", store.tables.value.shownPersonId)
    }

    @Test
    fun `previous after the shown copy turned into the pen pal goes back to the user's own`() = runTest {
        val store = store()
        val signIn = SignInSeries().current
        val ming = store.import("B11300001", "Ming")
        val hua = store.import("B11300002", "Hua")
        val lin = penPal("B11300001")
        store.show(hua.id)
        store.show(ming.id)

        store.update(signIn, renamed = { mapOf(ming.id to lin.id) }) { people -> people.map { if (it.id == ming.id) lin else it } }
        assertEquals(lin.id, store.tables.value.shownPersonId)
        store.showPrevious()

        // iOS's update gives the copy's place to the user's own before the pen pal shows.
        assertNull("not on to Hua, the next in the rotation", store.tables.value.shownPersonId)
    }

    @Test
    fun `a pen pal the pause hid is not the class table to go back to`() = runTest {
        var paused = false
        val store = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined, pausesPenPals = { paused })
        val ming = store.import("B11300001", "Ming")
        val lin = penPal("B11300002")
        store.update(SignInSeries().current) { it + lin }
        store.import("B11300003", "Hua")
        store.show(lin.id)
        paused = true
        // Any change draws the class tables again: the user's own shows.
        store.rename(ming.id, "Ming", signIn)
        assertNull(store.drawnTables.value.shownPersonId)

        store.showNext()
        assertEquals(ming.id, store.drawnTables.value.shownPersonId)
        store.showPrevious()

        assertNull(store.drawnTables.value.shownPersonId)
    }

    @Test
    fun `a pen pal shown as the device's own sync comes to pause them gives way to the user's own at the redraw`() = runTest {
        var paused = false
        val store = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined, pausesPenPals = { paused })
        val ming = store.import("B11300001", "Ming")
        val lin = penPal("B11300002")
        store.update(SignInSeries().current) { it + lin }
        store.show(lin.id)

        paused = true
        store.redraw()

        assertNull(store.tables.value.shownPersonId)
        assertEquals(listOf(ming.id), store.drawnTables.value.people.map { it.id })
        assertEquals(listOf(ming.id), store.loadDrawn().people.map { it.id })
        // Lin is the class table to go back to, and not drawn: previous goes on to the next.
        store.showPrevious()
        assertEquals(ming.id, store.tables.value.shownPersonId)

        paused = false
        store.redraw()

        assertEquals(listOf(ming.id, lin.id), store.drawnTables.value.people.map { it.id })
        assertEquals("the class table on screen stays", ming.id, store.tables.value.shownPersonId)
    }

    @Test
    fun `the user's own class table picked after the redraw is not its own one to go back to`() = runTest {
        var paused = false
        val store = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined, pausesPenPals = { paused })
        val ming = store.import("B11300001", "Ming")
        val lin = penPal("B11300002")
        store.update(SignInSeries().current) { it + lin }
        store.show(lin.id)
        paused = true
        store.redraw()

        store.show(null)
        store.showPrevious()

        assertEquals("previous goes on to the next, as on iOS", ming.id, store.tables.value.shownPersonId)
    }

    @Test
    fun `the redraw keeps an imported class table on screen, and a pen pal while their reads go on`() = runTest {
        var paused = false
        val store = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined, pausesPenPals = { paused })
        val ming = store.import("B11300001", "Ming")
        val lin = penPal("B11300002")
        store.update(SignInSeries().current) { it + lin }

        store.show(lin.id)
        store.redraw()
        assertEquals(lin.id, store.drawnTables.value.shownPersonId)

        store.show(ming.id)
        paused = true
        store.redraw()
        assertEquals(ming.id, store.tables.value.shownPersonId)
        assertEquals(ming.id, store.drawnTables.value.shownPersonId)
    }
}
