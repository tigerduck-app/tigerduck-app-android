package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.data.sharing.ImportedPerson.Placement
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalMark
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableListRows.Header
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableListRows.Row
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableListRows.User
import java.time.Instant

/** The Class tables list's sections and its drags, as iOS `ClassTableListTests`. */
class ClassTableListRowsTest {

    private fun person(name: String, placement: Placement = Placement.ROTATION) =
        ImportedPerson(name, null, name, Instant.EPOCH, null, emptyList(), placement)

    private val ming = person("Ming")
    private val hua = person("Hua", Placement.OTHER)
    private val wen = person("Wen")

    private fun names(rows: List<Row>?) = rows?.map {
        when (it) {
            is Header -> it.placement.stored
            User -> "me"
            is ClassTableListRows.Person -> it.person.nickname
        }
    }

    private val rows = ClassTableListRows.of(listOf(ming, hua, wen))

    /** A pen pal [name] whose live class table is [live], read once on a term unless [terms] is empty. */
    private fun penPal(name: String, live: Boolean = true, paused: Boolean = false, terms: Boolean = true): ImportedPerson {
        val allows = PenPalAllows(liveClassTable = live, clubs = false, assignments = false)
        return person(name).copy(
            importedAt = Instant.ofEpochSecond(1_796_780_700),
            terms = if (terms) listOf(ImportedPerson.Term("1151", listOf("CS1010001"), emptyList())) else emptyList(),
            penPal = PenPalRecord(name, Instant.EPOCH, allowsMe = allows, iAllow = allows, paused = paused),
        )
    }

    private fun people(rows: List<Row>) = rows.filterIsInstance<ClassTableListRows.Person>()

    @Test
    fun `the sections run rotation, long-press menu, Other, the user first and empty ones kept`() {
        assertEquals(listOf("rotation", "me", "Ming", "Wen", "longPressMenu", "other", "Hua"), names(rows))
    }

    @Test
    fun `pen pals and imported class tables share a section in the list's order, the user first`() {
        val mixed = ClassTableListRows.of(listOf(ming, penPal("Lin"), wen, penPal("Yun").copy(placement = Placement.OTHER)))

        assertEquals(listOf("rotation", "me", "Ming", "Lin", "Wen", "longPressMenu", "other", "Yun"), names(mixed))
        assertEquals(listOf(false, true, false, true), people(mixed).map { it.isPenPal })
    }

    @Test
    fun `a pen pal's row carries its mark, paused for the device's own sync too, and an imported one none`() {
        val frozen = penPal("Frozen", live = false)
        val listed = listOf(ming, penPal("Live"), penPal("Paused", paused = true), frozen, penPal("Never read", live = false, terms = false))

        assertEquals(
            listOf(null, null, PenPalMark.Paused, PenPalMark.Frozen(frozen.importedAt), null),
            people(ClassTableListRows.of(listed)).map { it.mark },
        )
        assertEquals(
            listOf(null, PenPalMark.Paused, PenPalMark.Paused, PenPalMark.Paused, PenPalMark.Paused),
            people(ClassTableListRows.of(listed, ownSyncPausesPenPals = true)).map { it.mark },
        )
    }

    @Test
    fun `a drag passes over a pen pal as over anyone, and never takes one above the user`() {
        val mixed = ClassTableListRows.of(listOf(penPal("Lin"), ming))

        val down = ClassTableListRows.step(mixed, 3, down = false)!!
        assertEquals(listOf("rotation", "me", "Ming", "Lin", "longPressMenu", "other"), names(down))
        assertEquals(Placement.ROTATION to "Lin", ClassTableListRows.target(down, 2))
        assertNull(ClassTableListRows.step(mixed, 2, down = false))
        assertTrue(people(down).last().isPenPal)
        assertFalse(people(down).first().isPenPal)
    }

    @Test
    fun `a drag moves a person past the next row, into an empty section under its header too`() {
        val down = ClassTableListRows.step(rows, 3, down = true)
        assertEquals(listOf("rotation", "me", "Ming", "longPressMenu", "Wen", "other", "Hua"), names(down))
        assertEquals(Placement.LONG_PRESS_MENU to null, ClassTableListRows.target(down!!, 4))

        val further = ClassTableListRows.step(down, 4, down = true)
        assertEquals(listOf("rotation", "me", "Ming", "longPressMenu", "other", "Wen", "Hua"), names(further))
        assertEquals(Placement.OTHER to "Hua", ClassTableListRows.target(further!!, 5))
    }

    @Test
    fun `a drop goes before the next person the section still holds, past one moved away meanwhile`() {
        val four = ClassTableListRows.of(listOf(person("A"), person("B"), person("C"), person("D")))
        val dropped = ClassTableListRows.step(four, 2, down = true)!!
        assertEquals(listOf("rotation", "me", "B", "A", "C", "D", "longPressMenu", "other"), names(dropped))

        assertEquals(Placement.ROTATION to "C", ClassTableListRows.target(dropped, 3))
        assertEquals(Placement.ROTATION to "D", ClassTableListRows.target(dropped, 3) { id, _ -> id != "C" })
        assertEquals(Placement.ROTATION to null, ClassTableListRows.target(dropped, 3) { _, _ -> false })
    }

    @Test
    fun `a drag up goes to the end of the section above, and never above the user`() {
        val up = ClassTableListRows.step(rows, 6, down = false)
        assertEquals(listOf("rotation", "me", "Ming", "Wen", "longPressMenu", "Hua", "other"), names(up))
        assertEquals(Placement.LONG_PRESS_MENU to null, ClassTableListRows.target(up!!, 5))

        val top = ClassTableListRows.step(rows, 3, down = false)!!
        assertEquals(Placement.ROTATION to "Ming", ClassTableListRows.target(top, 2))
        assertNull("not above the user", ClassTableListRows.step(top, 2, down = false))
        assertNull("not past the end", ClassTableListRows.step(rows, 6, down = true))
        assertNull("the user stays", ClassTableListRows.step(rows, 1, down = true))
        assertNull("a header stays", ClassTableListRows.step(rows, 4, down = true))
    }

    private fun height(row: Row): Float = if (row is Header) 40f else 56f

    @Test(timeout = 5_000)
    fun `a drag of exactly half the next row stays put rather than swapping back and forth`() {
        val (still, left) = ClassTableListRows.dragged(rows, "Wen", 20f, ::height)
        assertEquals(names(rows), names(still))
        assertEquals(20f, left, 0f)
    }

    @Test
    fun `a drag passes each row it has gone more than half of, and keeps the rest of the way`() {
        val (once, left) = ClassTableListRows.dragged(rows, "Wen", 21f, ::height)
        assertEquals(listOf("rotation", "me", "Ming", "longPressMenu", "Wen", "other", "Hua"), names(once))
        assertEquals(-19f, left, 0f)

        val (twice, rest) = ClassTableListRows.dragged(rows, "Wen", 61f, ::height)
        assertEquals(listOf("rotation", "me", "Ming", "longPressMenu", "other", "Wen", "Hua"), names(twice))
        assertEquals(-19f, rest, 0f)

        val (up, back) = ClassTableListRows.dragged(rows, "Wen", -200f, ::height)
        assertEquals(names(rows.toMutableList().apply { add(2, removeAt(3)) }), names(up))
        assertEquals("held at the user, at most half over it", -28f, back, 0f)
    }

    @Test
    fun `a row that can't go further stays within half a row of its place, and at the end at its place`() {
        val (blocked, over) = ClassTableListRows.dragged(rows, "Ming", -200f, ::height)
        assertEquals(names(rows), names(blocked))
        assertEquals(-28f, over, 0f)

        val (last, past) = ClassTableListRows.dragged(rows, "Hua", 300f, ::height)
        assertEquals(names(rows), names(last))
        assertEquals(0f, past, 0f)
    }

    @Test
    fun `a finger heads the way it went past the slop, keeps it through a tremble, and turns once it goes back`() {
        val heading = DragHeading(slop = 8f)
        heading.track(5f)
        assertEquals(0, heading.heading)
        heading.track(4f)
        assertEquals(1, heading.heading)

        heading.track(-3f)
        heading.track(1f)
        heading.track(-3f)
        assertEquals("a tremble", 1, heading.heading)

        heading.track(-40f)
        assertEquals(-1, heading.heading)
        heading.track(30f)
        assertEquals("back toward the bottom, though still above where it began", 1, heading.heading)
    }
}
