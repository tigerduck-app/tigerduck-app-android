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

    private val all = PenPalAllows(liveClassTable = true, clubs = true, assignments = true)
    private val none = PenPalAllows(liveClassTable = false, clubs = false, assignments = false)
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
        allowsMe = allowsMe, iAllow = all.with(PenPalShared.ASSIGNMENTS, false), paused = false,
        pausedBy = PausedBy.ME, versions = versions,
    )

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
            assertFalse(shared.name, record(allowsMe = all.with(shared, false)).mayRead(shared))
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
        val frozen = record(allowsMe = all.with(PenPalShared.CLASS_TABLE, false))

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
        assertEquals(all.with(PenPalShared.ASSIGNMENTS, false), record.iAllow)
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
            listed(allowsMe = all.with(PenPalShared.CLUBS, false)),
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
    fun `the list marks a paused pen pal, or every pen pal while the device's own sync is off`() {
        assertEquals(PenPalMark.Paused, person(record(paused = true)).listMark(ownSyncOff = false))
        assertEquals(PenPalMark.Paused, person(record()).listMark(ownSyncOff = true))
        assertNull(person(record()).listMark(ownSyncOff = false))
    }

    @Test
    fun `a pen pal without the live class table is frozen since the last read, unless never read`() {
        val frozen = person(record(allowsMe = all.with(PenPalShared.CLASS_TABLE, false)))

        assertEquals(PenPalMark.Frozen(Instant.ofEpochSecond(1_791_500_000)), frozen.listMark(ownSyncOff = false))
        assertNull(frozen.copy(terms = emptyList()).listMark(ownSyncOff = false))
        // Paused comes first.
        assertEquals(PenPalMark.Paused, frozen.listMark(ownSyncOff = true))
    }

    @Test
    fun `an imported class table carries no mark`() {
        assertNull(person(null).listMark(ownSyncOff = true))
        assertNull(person(null, terms = emptyList()).listMark(ownSyncOff = false))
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
