package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.data.sharing.ImportedPerson.Placement
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherEntry.ImportClassTable
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherEntry.Person
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherEntry.ShareClassTable
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherEntry.User
import java.time.Instant

/**
 * The switcher's first row (#892, #913, iOS ClassTableSwitcher.swift): the page's switcher starts
 * with Scan; the class table tab's with Share class table while there is a share to make, signed
 * in, on the user's own class table, and with Scan otherwise. Each row does its own thing once
 * chosen.
 */
class ClassTableSwitcherEntryTest {

    private val ming = ImportedPerson("ming", null, "Ming", Instant.EPOCH, null, emptyList(), Placement.ROTATION)
    private val tables = ImportedClassTables(listOf(ming))
    private val rotation = listOf(User("B11300000", isShown = true), Person("ming", "Ming", isShown = false))

    @Test
    fun `the page's switcher starts with Scan`() {
        assertEquals(listOf(listOf(ImportClassTable), rotation), ClassTableSwitcherEntry.sections(tables, "B11300000"))
    }

    @Test
    fun `the tab's switcher starts with Share class table, in Scan's place`() {
        assertEquals(
            listOf(listOf(ShareClassTable), rotation),
            ClassTableSwitcherEntry.sections(tables, "B11300000", first = ClassTableSwitcherEntry.tabFirst(canShare = true, tables)),
        )
    }

    @Test
    fun `while someone else's class table is shown, the tab's switcher starts with Scan`() {
        // A pen pal's or an imported class table is never passed on (#913): Scan takes Share's
        // place, and the scanner's own Share still shares the user's table.
        val mingShown = tables.copy(shownPersonId = "ming")
        assertEquals(
            listOf(listOf(ImportClassTable), listOf(User("B11300000", isShown = false), Person("ming", "Ming", isShown = true))),
            ClassTableSwitcherEntry.sections(mingShown, "B11300000", first = ClassTableSwitcherEntry.tabFirst(canShare = true, mingShown)),
        )
    }

    @Test
    fun `a shown person no longer imported leaves the user's own table on screen, so Share stays`() {
        val gone = tables.copy(shownPersonId = "someone-removed")
        assertEquals(ShareClassTable, ClassTableSwitcherEntry.tabFirst(canShare = true, gone))
    }

    @Test
    fun `with no share to make, signed out with nobody imported, the tab's switcher keeps Scan on top`() {
        // Home off the bar, the page's switcher hidden with nobody imported, and no share or
        // pairing code signed out: this row is the class table's one way to the scanner.
        assertEquals(
            listOf(listOf(ImportClassTable), listOf(User("B11300000", isShown = true))),
            ClassTableSwitcherEntry.sections(ImportedClassTables(), "B11300000", first = ClassTableSwitcherEntry.tabFirst(canShare = false, ImportedClassTables())),
        )
    }

    @Test
    fun `each row does its own thing once chosen`() {
        val done = mutableListOf<String>()
        val show = { id: String? -> done += "show $id" }
        val scan = { done += "scan" }
        val share = { done += "share" }

        listOf(ImportClassTable, ShareClassTable, Person("ming", "Ming", isShown = false), User("B11300000", isShown = true))
            .forEach { it.choose(show, scan, share) }

        assertEquals(listOf("scan", "share", "show ming", "show null"), done)
    }
}
