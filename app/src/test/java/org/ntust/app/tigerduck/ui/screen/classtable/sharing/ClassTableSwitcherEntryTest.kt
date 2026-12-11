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
 * The switcher's first row (#892, iOS ClassTableSwitcher.swift): the page's switcher starts with
 * Scan; the class table tab's with Share class table while there is a share to make, signed in,
 * and with no top row signed out. Each row does its own thing once chosen.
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
            ClassTableSwitcherEntry.sections(tables, "B11300000", first = ShareClassTable),
        )
    }

    @Test
    fun `with no share to make, signed out, the tab's switcher has no top row`() {
        assertEquals(listOf(rotation), ClassTableSwitcherEntry.sections(tables, "B11300000", first = null))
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
