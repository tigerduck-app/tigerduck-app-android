package org.ntust.app.tigerduck.ui.screen.classtable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.clubs.ClubColors
import org.ntust.app.tigerduck.clubs.SubscribedClub
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalClub
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherEntry
import java.time.Instant

/** Whose class table the page draws, the term a switch opens on, the tab's double taps and the switcher's rows. */
class ClassTableShownTableTest {

    private val own = listOf(Course(courseNo = "CS1010001", courseName = "Mine"))
    private val calculus = Course(courseNo = "MA1010001", courseName = "Calculus")
    private val circuits = Course(courseNo = "EE1010002", courseName = "Circuits")

    private val ming = ImportedPerson(
        id = "ming", studentId = "B11300001", nickname = "Ming", importedAt = Instant.EPOCH, sharedAt = null,
        terms = listOf(
            ImportedPerson.Term("1142", listOf("EE1010002"), listOf(circuits)),
            ImportedPerson.Term("1151", listOf("MA1010001"), listOf(calculus)),
        ),
    )
    private val hua = ming.copy(id = "hua", studentId = "B11300002", nickname = "Hua")

    private fun tables(shown: String? = null) = ImportedClassTables(listOf(ming, hua), shown)

    @Test
    fun `the user's own class table shows their courses and terms`() {
        val shown = shownTableOf(own, "1151", listOf("1151", "1142", "1141"), tables(), DisplayedTable(null, null, 3), "1151")

        assertNull(shown.person)
        assertEquals(own, shown.courses)
        assertEquals(listOf("1151", "1142", "1141"), shown.semesters)
        assertEquals(3, shown.switches)
    }

    @Test
    fun `withdrawn courses are drawn, and are none of the term's courses`() {
        val shown = shownTableOf(emptyList(), "1151", listOf("1151"), tables(), DisplayedTable(null, null, 0), "1151", listOf(circuits))
        assertTrue(shown.courses.isEmpty())
        assertEquals(listOf(circuits), shown.drawnCourses)
        assertTrue(shown.isWithdrawn(circuits.courseNo) && shown.exportsPicture)
        assertFalse("a term of them alone is not an empty one", shown.showsNoCourses(settled = true, isLoading = false))

        // The user's own never show on someone else's class table, whose own come with it.
        val theirs = ming.copy(terms = listOf(ImportedPerson.Term("1151", emptyList(), emptyList(), listOf("MA1010001"), listOf(calculus))))
        val someone = shownTableOf(own, "1151", listOf("1151"), ImportedClassTables(listOf(theirs), "ming"), DisplayedTable("ming", "1151", 1), "1151", listOf(circuits))
        assertEquals(listOf(calculus), someone.withdrawn)
        assertTrue(someone.courses.isEmpty())

        val off = shownTableOf(own, "1151", listOf("1151"), ImportedClassTables(listOf(theirs), "ming"), DisplayedTable("ming", "1151", 1), "1151", withdrawn = null)
        assertTrue("with the switch off nobody's are drawn", off.drawnCourses.isEmpty())
    }

    @Test
    fun `someone else's class table shows only their terms, on the one picked`() {
        val shown = shownTableOf(own, "1151", listOf("1151"), tables("ming"), DisplayedTable("ming", "1142", 1), "1151")

        assertEquals("Ming", shown.person?.nickname)
        assertTrue(shown.isSomeoneElses)
        assertEquals("1142", shown.semester)
        assertEquals(listOf("1151", "1142"), shown.semesters)
        assertEquals(listOf(circuits), shown.courses)
    }

    @Test
    fun `a person imported again without the term on screen opens on the user's term, or their latest`() {
        val shown = shownTableOf(own, "1151", listOf("1151"), tables("ming"), DisplayedTable("ming", "1132", 1), "1151")
        assertEquals("1151", shown.semester)

        val gone = shownTableOf(own, "1151", listOf("1151"), ImportedClassTables(), DisplayedTable("ming", "1142", 1), "1151")
        assertNull(gone.person)
        assertEquals(own, gone.courses)
    }

    @Test
    fun `the user's own empty term says so once its first load has settled, and not during a fetch`() {
        val empty = shownTableOf(emptyList(), "1151", listOf("1151"), tables(), DisplayedTable(null, null, 0), "1151")

        assertTrue(empty.showsNoCourses(settled = true, isLoading = false))
        assertFalse("before the first load has settled", empty.showsNoCourses(settled = false, isLoading = false))
        assertFalse("while a fetch runs", empty.showsNoCourses(settled = true, isLoading = true))

        val filled = shownTableOf(own, "1151", listOf("1151"), tables(), DisplayedTable(null, null, 0), "1151")
        assertFalse(filled.showsNoCourses(settled = true, isLoading = false))
    }

    @Test
    fun `someone else's empty term says so whatever the user's own fetch is doing`() {
        val lookedUpNothing = ming.copy(terms = listOf(ImportedPerson.Term("1151", listOf("MA1010001"), emptyList())))
        val shown = shownTableOf(
            own, "1151", listOf("1151"),
            ImportedClassTables(listOf(lookedUpNothing), "ming"), DisplayedTable("ming", "1151", 1), "1151",
        )

        assertTrue(shown.showsNoCourses(settled = false, isLoading = true))
    }

    @Test
    fun `only a class table with courses exports its picture, which leaves the clubs out`() {
        assertTrue(shownTableOf(own, "1151", listOf("1151"), tables(), DisplayedTable(null, null, 0), "1151").exportsPicture)
        assertFalse(shownTableOf(emptyList(), "1151", listOf("1151"), tables(), DisplayedTable(null, null, 0), "1151").exportsPicture)

        val clubsAlone = lin.copy(terms = listOf(ImportedPerson.Term("1151", emptyList(), emptyList())))
        val shown = shownTableOf(own, "1151", listOf("1151"), ImportedClassTables(listOf(clubsAlone), LIN), DisplayedTable(LIN, "1151", 1), "1151")
        assertTrue(shown.sharedClubs.isNotEmpty())
        assertFalse("a pen pal's clubs alone", shown.exportsPicture)
    }

    /** A pen pal, who shares clubs and gave some of their courses colors of their own. */
    private val lin = ming.copy(
        id = LIN, studentId = "B11300003", nickname = "Lin",
        penPal = PenPalRecord(
            name = "林", pairedAt = Instant.EPOCH, allowsMe = shares, iAllow = shares,
            clubs = listOf(PenPalClub(12, "#D35400"), PenPalClub(7, null), PenPalClub(9, "teal")),
            colors = mapOf(
                "1151" to mapOf("MA1010001" to "#D35400", "EE1010002" to "orange"),
                "1142" to mapOf("EE1010002" to "#2E86C1"),
            ),
        ),
    )

    private fun penPalOn(term: String, own: List<String> = listOf("1151", "1142"), current: String = "1151") =
        shownTableOf(this.own, own.last(), own, ImportedClassTables(listOf(ming, lin), LIN), DisplayedTable(LIN, term, 1), current)

    @Test
    fun `a pen pal's class table carries the colors they gave its term's courses, and no one else's does`() {
        val newest = penPalOn("1151")
        assertEquals(listOf(calculus), newest.courses)
        assertEquals("a color that is no #RRGGBB is none", mapOf("MA1010001" to 0xD35400), newest.ownerColors)
        assertEquals(mapOf("EE1010002" to 0x2E86C1), penPalOn("1142").ownerColors)

        assertNull(shownTableOf(own, "1151", listOf("1151"), tables("ming"), DisplayedTable("ming", "1151", 1), "1151").ownerColors)
        assertNull(shownTableOf(own, "1151", listOf("1151"), tables(), DisplayedTable(null, null, 0), "1151").ownerColors)
    }

    @Test
    fun `clubs are drawn on the calendar's current term while course selection lists the next, a pen pal's in the order and colors they share`() {
        // Course selection has opened 115-2 while 115-1 is still in session (tigerduck-app#1200).
        val picker = listOf("1152", "1151", "1142")
        assertTrue(shownTableOf(own, "1151", picker, tables(), DisplayedTable(null, null, 0), currentTerm = "1151").onClubTerm)
        assertFalse(
            "course selection's newest term",
            shownTableOf(own, "1152", picker, tables(), DisplayedTable(null, null, 0), currentTerm = "1151").onClubTerm,
        )
        assertFalse(shownTableOf(own, "1142", picker, tables(), DisplayedTable(null, null, 0), currentTerm = "1151").onClubTerm)

        val current = penPalOn("1151", own = picker)
        assertTrue("the user's own term on screen is not the one that counts", current.onClubTerm)
        assertEquals(
            listOf(SubscribedClub(12, 0xD35400), SubscribedClub(7, ClubColors.defaultColor(7)), SubscribedClub(9, ClubColors.defaultColor(9))),
            current.sharedClubs,
        )
        val older = penPalOn("1142")
        assertFalse(older.onClubTerm)
        assertEquals(emptyList<SubscribedClub>(), older.sharedClubs)
        assertEquals("the calendar's current term, not the pen pal's latest", emptyList<SubscribedClub>(), penPalOn("1151", current = "1152").sharedClubs)
        assertEquals(
            emptyList<SubscribedClub>(),
            shownTableOf(own, "1151", listOf("1151"), tables("ming"), DisplayedTable("ming", "1151", 1), currentTerm = "1151").sharedClubs,
        )
    }

    @Test
    fun `the switcher's user row takes the own nickname, and a pen pal the device's own sync pauses is left out`() {
        val people = ImportedClassTables(listOf(ming, lin), shownPersonId = null)

        assertEquals(
            listOf(
                listOf(ClassTableSwitcherEntry.ImportClassTable),
                listOf(
                    ClassTableSwitcherEntry.User("Duck", isShown = true),
                    ClassTableSwitcherEntry.Person("ming", "Ming", isShown = false),
                ),
            ),
            ClassTableSwitcherEntry.sections(people.drawn(ownSyncPausesPenPals = true), ShownPersonActions.ownName("Duck", "B11300000")!!),
        )
        assertEquals("B11300000", ShownPersonActions.ownName("", "B11300000"))
        assertNull("no student ID, no name", ShownPersonActions.ownName("Duck", null))
        assertNull(ShownPersonActions.ownName("Duck", " "))
    }

    @Test
    fun `a switch keeps the term on screen when the person shared it, else opens on their latest`() {
        val start = DisplayedTable(null, null, 0)

        val keeps = nextDisplayedTable(start, tables("ming"), shownSemester = "1142")
        assertEquals(DisplayedTable("ming", "1142", 1), keeps)

        val latest = nextDisplayedTable(start, tables("ming"), shownSemester = "1132")
        assertEquals(DisplayedTable("ming", "1151", 1), latest)

        val back = nextDisplayedTable(DisplayedTable("ming", "1151", 1), tables(null), shownSemester = "1151")
        assertEquals(DisplayedTable(null, null, 2), back)
    }

    @Test
    fun `a store change that keeps the class table shown is no switch`() {
        assertNull(nextDisplayedTable(DisplayedTable("ming", "1151", 4), tables("ming"), "1151"))
        assertNull(nextDisplayedTable(DisplayedTable(null, null, 4), tables(null), "1151"))
        // Shown but no longer imported: the user's own.
        assertNull(nextDisplayedTable(DisplayedTable(null, null, 4), ImportedClassTables(emptyList(), "ming"), "1151"))
    }

    @Test
    fun `a double tap within one and a half seconds of the last steps on, and one after a pause swaps back`() {
        var now = 10_000L
        val taps = ClassTableTabDoubleTaps { now }

        assertFalse(taps.stepsOn())
        now += 1_500
        assertTrue(taps.stepsOn())
        now += 1_499
        assertTrue(taps.stepsOn())
        now += 1_501
        assertFalse(taps.stepsOn())
    }

    @Test
    fun `the switcher lists import, the user with the rotation, the long-press menu, then Other, a check on the one shown`() {
        val wen = ming.copy(id = "wen", nickname = "Wen", placement = ImportedPerson.Placement.OTHER)
        val lin = ming.copy(id = "lin", nickname = "Lin", placement = ImportedPerson.Placement.LONG_PRESS_MENU)
        val sections = ClassTableSwitcherEntry.sections(ImportedClassTables(listOf(wen, ming, lin, hua), "wen"), "B11300000")

        assertEquals(
            listOf(
                listOf(ClassTableSwitcherEntry.ImportClassTable),
                listOf(
                    ClassTableSwitcherEntry.User("B11300000", isShown = false),
                    ClassTableSwitcherEntry.Person("ming", "Ming", isShown = false),
                    ClassTableSwitcherEntry.Person("hua", "Hua", isShown = false),
                ),
                listOf(ClassTableSwitcherEntry.Person("lin", "Lin", isShown = false)),
                listOf(ClassTableSwitcherEntry.Others(listOf(ClassTableSwitcherEntry.Person("wen", "Wen", isShown = true)))),
            ),
            sections,
        )
        assertEquals(
            listOf(
                listOf(ClassTableSwitcherEntry.ImportClassTable),
                listOf(ClassTableSwitcherEntry.User("B11300000", isShown = true)),
            ),
            ClassTableSwitcherEntry.sections(ImportedClassTables(), "B11300000"),
        )
    }

    @Test
    fun `a switch scrolls by how far the first visible row moved`() {
        val before = ClassTableRowTops(1, mapOf("1" to 400f, "2" to 500f, "3" to 600f, "4" to 700f))
        // Today's courses left the top of the page, so every row moved up 150.
        val after = ClassTableRowTops(2, mapOf("1" to 250f, "2" to 350f, "3" to 450f, "4" to 550f))

        assertEquals(-150f, ClassTableRowTops.shift(before, after, visibleTop = 450f), 0f)
    }

    @Test
    fun `only rows both class tables have count, and with all above the window the last one does`() {
        // The other class table has a row above the first one both have.
        val before = ClassTableRowTops(1, mapOf("1" to 100f, "2" to 200f))
        val after = ClassTableRowTops(2, mapOf("0" to 100f, "1" to 200f, "2" to 300f))

        assertEquals(100f, ClassTableRowTops.shift(before, after, visibleTop = 150f), 0f)
        assertEquals(100f, ClassTableRowTops.shift(before, after, visibleTop = 900f), 0f)
        assertEquals(0f, ClassTableRowTops.shift(before, ClassTableRowTops(2, mapOf("9" to 1f)), 0f), 0f)
    }

    private companion object {
        const val LIN = "6f1c2d1e-0b8a-4a57-9a8e-3c1f0e2d4b51"
        val shares = PenPalAllows(liveClassTable = true, clubs = true, assignments = false)
    }
}
