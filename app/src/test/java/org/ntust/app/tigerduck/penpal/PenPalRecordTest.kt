package org.ntust.app.tigerduck.penpal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import java.time.Instant

/**
 * [PenPalRecord], the pen-pal half of an [ImportedPerson], and what a person shows for it, as
 * iOS's PenPalRecord.swift and ClassTableListMark.swift decide.
 */
class PenPalRecordTest {

    private val all = PenPalAllows(latestClassTable = true, pastClassTables = true, clubs = true, assignments = true)
    private val none = PenPalAllows(latestClassTable = false, pastClassTables = false, clubs = false, assignments = false)
    private val versions = PenPalVersions(classTable = "3", clubs = "5", assignments = "8")

    private fun record(
        allowsMe: PenPalAllows = all,
        paused: Boolean = false,
        listed: PenPalVersions? = versions,
    ) = PenPalRecord(
        name = "Wang", pairedAt = Instant.ofEpochSecond(1_791_000_000), allowsMe = allowsMe, iAllow = none,
        paused = paused, listed = listed,
    )

    private fun listed(
        allowsMe: PenPalAllows = all,
        versions: PenPalVersions? = this.versions,
        pairedAt: Instant = Instant.ofEpochSecond(1_791_000_000),
    ) = ListedPenPal(
        id = "6f1c2d1e-0b8a-4a57-9a8e-3c1f0e2d4b5a", studentId = "B11300001", name = "Lin", pairedAt = pairedAt,
        allowsMe = allowsMe, iAllow = all.with(PenPalSwitch.ASSIGNMENTS, false), paused = false,
        pausedBy = PausedBy.ME, versions = versions,
    )

    /** Every switch but the ones that share [shared]. */
    private fun without(shared: PenPalShared) = when (shared) {
        PenPalShared.CLASS_TABLE -> all.copy(latestClassTable = false, pastClassTables = false)
        PenPalShared.CLUBS -> all.copy(clubs = false)
        PenPalShared.ASSIGNMENTS -> all.copy(assignments = false)
    }

    private fun person(penPal: PenPalRecord?, terms: List<ImportedPerson.Term> = listOf(ImportedPerson.Term("1151", listOf("CS1010001"), emptyList()))) =
        ImportedPerson(
            id = "6f1c2d1e-0b8a-4a57-9a8e-3c1f0e2d4b5a", studentId = "B11300001", nickname = "Lin",
            importedAt = Instant.ofEpochSecond(1_791_500_000), sharedAt = null, terms = terms, penPal = penPal,
        )

    // --- mayRead ---

    @Test
    fun `a read is allowed only while not paused, listed, switched on and not refused`() {
        for (shared in PenPalShared.entries) {
            assertTrue(shared.name, record().mayRead(shared))
            assertFalse(shared.name, record(paused = true).mayRead(shared))
            // Before a list named any version, as after a pairing's own answer.
            assertFalse(shared.name, record(listed = null).mayRead(shared))
            assertFalse(shared.name, record(allowsMe = without(shared)).mayRead(shared))
            val refused = PenPalVersions(
                classTable = if (shared == PenPalShared.CLASS_TABLE) PenPalVersions.REFUSED else "3",
                clubs = if (shared == PenPalShared.CLUBS) PenPalVersions.REFUSED else "5",
                assignments = if (shared == PenPalShared.ASSIGNMENTS) PenPalVersions.REFUSED else "8",
            )
            assertFalse(shared.name, record(listed = refused).mayRead(shared))
        }
    }

    @Test
    fun `assignments need the live class table too, and clubs do not`() {
        val frozen = record(allowsMe = all.copy(latestClassTable = false, pastClassTables = false))

        assertFalse(frozen.mayRead(PenPalShared.CLASS_TABLE))
        assertFalse(frozen.mayRead(PenPalShared.ASSIGNMENTS))
        assertTrue(frozen.mayRead(PenPalShared.CLUBS))
    }

    @Test
    fun `a refusal of one read leaves the others allowed`() {
        val record = record(listed = versions.copy(classTable = PenPalVersions.REFUSED))

        assertFalse(record.mayRead(PenPalShared.CLASS_TABLE))
        assertTrue(record.mayRead(PenPalShared.CLUBS))
        assertTrue(record.mayRead(PenPalShared.ASSIGNMENTS))
    }

    // --- took and of ---

    @Test
    fun `a new record takes everything the list says, to the millisecond`() {
        val pairedAt = Instant.parse("2026-12-01T08:00:00.123456Z")

        val record = PenPalRecord.of(listed(pairedAt = pairedAt))

        assertEquals("Lin", record.name)
        assertEquals(Instant.parse("2026-12-01T08:00:00.123Z"), record.pairedAt)
        assertEquals(all, record.allowsMe)
        assertEquals(all.with(PenPalSwitch.ASSIGNMENTS, false), record.iAllow)
        assertFalse(record.paused)
        assertEquals(PausedBy.ME, record.pausedBy)
        assertEquals(versions, record.listed)
        assertEquals(PenPalRecord.Applied(), record.applied)
        assertTrue(record.clubs.isEmpty())
        assertTrue(record.colors.isEmpty())
    }

    @Test
    fun `taking the list keeps what was read while clubs may still be read`() {
        val read = record().copy(
            applied = PenPalRecord.Applied(classTable = "3", clubs = "5"),
            clubs = listOf(PenPalClub(12, "#336699")),
            colors = mapOf("1151" to mapOf("CS1010001" to "#FF0000")),
        )

        val took = read.took(listed(versions = versions.copy(classTable = "4")))

        assertEquals(read.applied, took.applied)
        assertEquals(read.clubs, took.clubs)
        assertEquals(read.colors, took.colors)
        assertEquals(versions.copy(classTable = "4"), took.listed)
        assertEquals("Lin", took.name)
    }

    @Test
    fun `taking a list that no longer lets clubs be read drops them and their version`() {
        val read = record().copy(
            applied = PenPalRecord.Applied(classTable = "3", clubs = "5"),
            clubs = listOf(PenPalClub(12, null)),
            colors = mapOf("1151" to mapOf("CS1010001" to "#FF0000")),
        )

        for (list in listOf(
            listed(allowsMe = all.with(PenPalSwitch.CLUBS, false)),
            listed(versions = versions.copy(clubs = PenPalVersions.REFUSED)),
            listed(versions = null),
            listed().copy(paused = true),
        )) {
            val took = read.took(list)

            assertTrue(took.clubs.isEmpty())
            assertNull(took.applied.clubs)
            // The class table stays as last read; only a refused read drops more.
            assertEquals("3", took.applied.classTable)
            assertEquals(read.colors, took.colors)
        }
    }

    @Test
    fun `without clubs keeps everything else`() {
        val read = record().copy(applied = PenPalRecord.Applied("3", "5"), clubs = listOf(PenPalClub(12, null)))

        assertEquals(read.copy(applied = PenPalRecord.Applied("3", null), clubs = emptyList()), read.withoutClubs())
    }

    // --- What a person shows ---

    @Test
    fun `a pen pal is paused while the pairing is, or while the device's own sync is off, and an import never`() {
        assertTrue(person(record(paused = true)).isPaused(ownSyncOff = false))
        assertTrue(person(record()).isPaused(ownSyncOff = true))
        assertFalse(person(record()).isPaused(ownSyncOff = false))
        assertFalse(person(null).isPaused(ownSyncOff = true))
    }

    // --- The class tables no longer shared ---

    private fun term(semester: String) = ImportedPerson.Term(semester, listOf("CS1010001"), emptyList())

    /** Three terms read, the middle one the current one. */
    private fun holding(allowsMe: PenPalAllows) = person(
        record(allowsMe = allowsMe).copy(
            applied = PenPalRecord.Applied(classTable = "3", clubs = "5"),
            colors = listOf("1152", "1151", "1142").associateWith { mapOf("CS1010001" to "#FF0000") },
        ),
        terms = listOf(term("1152"), term("1151"), term("1142")),
    )

    @Test
    fun `a switch turned off takes the class tables it shared, those of this term on or the earlier ones`() {
        val past = holding(all.copy(latestClassTable = false)).withoutUnsharedClassTables(all, "1151")
        assertEquals(listOf("1142"), past.terms.map { it.semester })
        assertEquals(setOf("1142"), past.penPal!!.colors.keys)
        assertNull("the rest is read again", past.penPal!!.applied.classTable)
        assertEquals("5", past.penPal!!.applied.clubs)

        val latest = holding(all.copy(pastClassTables = false)).withoutUnsharedClassTables(all, "1151")
        assertEquals(listOf("1152", "1151"), latest.terms.map { it.semester })
    }

    @Test
    fun `no class table shared leaves none, whatever was shared before`() {
        for (before in listOf(all, none, null)) {
            val person = holding(none).withoutUnsharedClassTables(before, "1151")
            assertTrue(person.terms.isEmpty())
            assertTrue(person.penPal!!.colors.isEmpty())
        }
    }

    @Test
    fun `a switch turned on, or one that took nothing held, leaves the person as they are`() {
        val person = holding(all)
        assertEquals(person, person.withoutUnsharedClassTables(none, "1151"))
        assertEquals(person, person.withoutUnsharedClassTables(all, "1151"))
        val onlyLatest = holding(all.copy(pastClassTables = false)).copy(terms = listOf(term("1151")))
        assertEquals(onlyLatest, onlyLatest.withoutUnsharedClassTables(all, "1151"))
    }

    /** The student was given the share code apart from the pairing. */
    @Test
    fun `a class table from a share code stays with every switch off`() {
        val imported = holding(none).let { it.copy(penPal = it.penPal!!.copy(tableFromCode = true)) }
        assertEquals(imported, imported.withoutUnsharedClassTables(all, "1151"))
        assertEquals(person(null), person(null).withoutUnsharedClassTables(null, "1151"))
    }

    @Test
    fun `the default nickname is the school's name, else the student ID`() {
        assertEquals("Wang", person(record()).defaultNickname)
        assertEquals("B11300001", person(record().copy(name = null)).defaultNickname)
        assertEquals("B11300001", person(record().copy(name = "")).defaultNickname)
        assertEquals("B11300001", person(null).defaultNickname)
        assertEquals("", person(null).copy(studentId = null).defaultNickname)
    }

    @Test
    fun `the owner's colors are a pen pal's for that term, skipping any that is no color`() {
        val colored = person(
            record().copy(
                colors = mapOf(
                    "1151" to mapOf("CS1010001" to "#FF8000", "MA1010001" to "#ff8000", "EE1010002" to "orange"),
                    "1142" to mapOf("CS1010001" to "#000001"),
                ),
            ),
        )

        assertEquals(mapOf("CS1010001" to 0xFF8000, "MA1010001" to 0xFF8000), colored.ownerColors("1151"))
        assertEquals(mapOf("CS1010001" to 0x000001), colored.ownerColors("1142"))
        assertTrue(colored.ownerColors("1132").isEmpty())
        assertTrue(person(null).ownerColors("1151").isEmpty())
    }
}
