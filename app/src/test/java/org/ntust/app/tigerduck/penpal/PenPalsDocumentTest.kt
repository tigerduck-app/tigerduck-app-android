package org.ntust.app.tigerduck.penpal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.data.sharing.ImportedPerson.Placement
import org.ntust.app.tigerduck.penpal.PenPalsDocument.Entry
import org.ntust.app.tigerduck.push.DocumentStamp
import org.ntust.app.tigerduck.push.Stamped
import java.time.Instant
import java.util.UUID

/** The `pen_pals` document's merge, setters, order and how it applies to the list, as iOS's PenPalsDocumentTests. */
class PenPalsDocumentTest {

    companion object {
        const val MING = "0b6f2b0e-52c7-4b0c-9e0f-6a1f4c1d2e3f"
        const val HUA = "1c7a3c1f-63d8-4c1d-af10-7b2a5d2e3f40"
        const val YUN = "2d8b4d20-74e9-4d2e-b021-8c3b6e3f4051"

        /** When the test pen pals paired, unless a test says otherwise. */
        val PAIRED: Instant = Instant.ofEpochSecond(1_796_700_000)

        fun at(minute: Int): DocumentStamp = DocumentStamp.of(Instant.ofEpochSecond(1_796_780_700L + minute * 60L))

        fun entry(nickname: String? = null, nicknameAt: Int = 0, section: String? = null, sectionAt: Int = 0) = Entry(
            nickname = nickname?.let { Stamped(it, at(nicknameAt)) },
            section = section?.let { Stamped(it, at(sectionAt)) },
        )

        private val liveOnly = PenPalAllows(latestClassTable = true, pastClassTables = true, clubs = false, assignments = false)

        /** A pen pal the school names 王小明, shown under that name unless [nickname] says otherwise. */
        fun penPal(
            id: String,
            nickname: String? = null,
            placement: Placement = Placement.ROTATION,
            pairedAt: Instant = PAIRED,
        ) = ImportedPerson(
            id = id, studentId = "B11300009", nickname = nickname ?: "王小明",
            importedAt = Instant.ofEpochSecond(1_796_780_700), sharedAt = null, terms = emptyList(), placement = placement,
            penPal = PenPalRecord(name = "王小明", pairedAt = pairedAt, allowsMe = liveOnly, iAllow = liveOnly),
        )

        fun imported(nickname: String, placement: Placement = Placement.ROTATION) = ImportedPerson(
            id = UUID.randomUUID().toString(), studentId = null, nickname = nickname,
            importedAt = Instant.ofEpochSecond(1_796_780_700), sharedAt = null, terms = emptyList(), placement = placement,
        )
    }

    @Test
    fun `each value takes the side that set it later, and a tie keeps the server's`() {
        val local = PenPalsDocument(
            penPals = mapOf(
                MING to entry(nickname = "阿明", nicknameAt = 5, section = "rotation", sectionAt = 1),
                HUA to entry(nickname = "小華", nicknameAt = 2),
            ),
            order = Stamped(listOf(HUA), at(3)),
            ownNickname = Stamped("mine", at(1)),
        )
        val server = PenPalsDocument(
            penPals = mapOf(
                MING to entry(nickname = "Ming", nicknameAt = 1, section = "other", sectionAt = 4),
                YUN to entry(nickname = "雲", nicknameAt = 3),
            ),
            order = Stamped(listOf(MING), at(3)),
            ownNickname = Stamped("theirs", at(2)),
        )

        val merged = PenPalsDocument.merged(local = local, server = server)

        assertEquals(entry(nickname = "阿明", nicknameAt = 5, section = "other", sectionAt = 4), merged.penPals[MING])
        assertEquals(entry(nickname = "小華", nicknameAt = 2), merged.penPals[HUA])
        assertEquals(entry(nickname = "雲", nicknameAt = 3), merged.penPals[YUN])
        assertEquals(listOf(MING), merged.order?.value)
        assertEquals("theirs", merged.ownNickname?.value)
    }

    @Test
    fun `an edit is stamped after every value the document holds, so one a wrong clock stamped ahead cannot outlast it`() {
        val ahead = DocumentStamp.read("2099-01-01T00:00:00.000Z")!!
        val now = Instant.ofEpochSecond(1_796_780_700)

        assertEquals(DocumentStamp.of(now), PenPalsDocument().stamp(now))
        listOf(
            PenPalsDocument().withOwnNickname("mine", ahead),
            PenPalsDocument().withNickname("阿明", MING, ahead),
            PenPalsDocument().withSection("other", MING, ahead),
            PenPalsDocument(order = Stamped(listOf(MING), ahead)),
        ).forEach { document ->
            assertEquals(ahead.instant.plusMillis(1), document.stamp(now).instant)
        }
    }

    @Test
    fun `a pairing ID in upper case is kept in lower case`() {
        val document = PenPalsDocument()
            .withNickname("阿明", MING.uppercase(), at(1))
            .withSection("other", MING.uppercase(), at(2))

        assertEquals(setOf(MING), document.penPals.keys)
        assertEquals(entry(nickname = "阿明", nicknameAt = 1, section = "other", sectionAt = 2), document.penPals[MING])
        assertEquals(MING, PenPalsDocument.key(MING.uppercase()))
        assertSame(document, document.withNickname("阿明", MING.uppercase(), at(3)))
        assertEquals(setOf(MING), document.keepingEntries(setOf(MING.uppercase())).penPals.keys)
        assertEquals(listOf(MING), PenPalsDocument.byPairing(listOf(penPal(MING.uppercase()))))
    }

    @Test
    fun `a setter that changes nothing returns the document itself`() {
        val empty = PenPalsDocument()
        // An empty nickname is none, which a pen pal never named has; a missing section is the rotation.
        assertSame(empty, empty.withNickname("", MING, at(1)))
        assertSame(empty, empty.withSection(PenPalsDocument.FIRST_SECTION, MING, at(1)))
        assertSame(empty, empty.withOwnNickname("", at(1)))
        assertSame(empty, empty.recorded(listOf(penPal(MING), imported("Imported")), at(1)))
        assertSame(empty, empty.withOrderOf(listOf(penPal(MING)), at(1)))

        val named = empty.withNickname("阿明", MING, at(1)).withSection("other", MING, at(1)).withOwnNickname("我", at(1))
        assertSame(named, named.withNickname("阿明", MING, at(2)))
        assertSame(named, named.withSection("other", MING, at(2)))
        assertSame(named, named.withOwnNickname("我", at(2)))
    }

    @Test
    fun `recording the list stamps only what changed, and a pen pal never named or moved gets no entry`() {
        var document = PenPalsDocument()

        document = document.recorded(listOf(penPal(MING), imported("Imported"), penPal(HUA)), at(1))
        assertEquals(PenPalsDocument(), document)

        document = document.recorded(listOf(penPal(MING, "阿明"), penPal(HUA, placement = Placement.LONG_PRESS_MENU)), at(2))
        assertEquals(entry(nickname = "阿明", nicknameAt = 2), document.penPals[MING])
        assertEquals(entry(section = "longPressMenu", sectionAt = 2), document.penPals[HUA])
        assertNull(document.order)

        // A nickname set back to the school's name is stored as none.
        document = document.recorded(listOf(penPal(MING), penPal(HUA, placement = Placement.LONG_PRESS_MENU)), at(3))
        assertEquals(entry(nickname = "", nicknameAt = 3), document.penPals[MING])
    }

    @Test
    fun `a new order keeps, after the pen pals the device lists, the pairings it does not know`() {
        var document = PenPalsDocument(order = Stamped(listOf(YUN, MING, HUA), at(1)))

        document = document.withOrderOf(listOf(penPal(MING), penPal(HUA)), at(2))
        assertEquals(at(1), document.order?.at)

        document = document.recorded(listOf(penPal(HUA), penPal(MING)), at(3))
        assertEquals(Stamped(listOf(HUA, MING, YUN), at(3)), document.order)
    }

    @Test
    fun `the document's order moves the pen pals among themselves and leaves each imported class table where it was`() {
        val first = imported("First")
        val last = imported("Last", placement = Placement.OTHER)
        val people = listOf(first, penPal(MING), penPal(HUA), last, penPal(YUN))
        val document = PenPalsDocument(
            penPals = mapOf(
                HUA to entry(nickname = "小華", nicknameAt = 1, section = "other", sectionAt = 1),
                MING to entry(nickname = "", nicknameAt = 1, section = "somewhere new", sectionAt = 1),
            ),
            order = Stamped(listOf(YUN, "9e9c5e31-85fa-4e3f-c132-9d4c7f405162", HUA), at(1)),
        )

        val shown = document.appliedTo(people)

        assertEquals(listOf(first.id, YUN, HUA, last.id, MING), shown.map { it.id })
        assertEquals(listOf("First", "王小明", "小華", "Last", "王小明"), shown.map { it.nickname })
        assertEquals(
            listOf(Placement.ROTATION, Placement.ROTATION, Placement.OTHER, Placement.OTHER, Placement.ROTATION),
            shown.map { it.placement },
        )
        // A pen pal with no nickname in the document shows the default, whatever the list held.
        assertEquals("王小明", PenPalsDocument().appliedTo(listOf(penPal(MING, "王大明 B11300009"))).single().nickname)
        // An unknown section leaves the placement as it was.
        val moved = penPal(MING, placement = Placement.LONG_PRESS_MENU)
        assertEquals(Placement.LONG_PRESS_MENU, document.appliedTo(listOf(moved)).single().placement)
        // What the list shows, recorded, changes nothing.
        val recorded = document.recorded(shown, at(9))
        assertEquals(document.order, recorded.order)
        assertEquals(document.penPals[HUA], recorded.penPals[HUA])
    }

    @Test
    fun `without an order, pen pals go by the time they paired, then by key`() {
        val later = PAIRED.plusSeconds(60)
        val imported = imported("Imported")
        val people = listOf(penPal(HUA, pairedAt = later), imported, penPal(YUN), penPal(MING))

        assertEquals(listOf(MING, YUN, HUA), PenPalsDocument.byPairing(people.filter { it.penPal != null }))
        assertEquals(listOf(MING, imported.id, YUN, HUA), PenPalsDocument().appliedTo(people).map { it.id })
    }

    @Test
    fun `pen pals missing from the order come after the listed ones, by the time they paired`() {
        val people = listOf(
            penPal(MING, pairedAt = PAIRED.plusSeconds(120)),
            penPal(YUN, pairedAt = PAIRED),
            penPal(HUA, pairedAt = PAIRED.plusSeconds(60)),
        )
        val document = PenPalsDocument(order = Stamped(listOf(HUA), at(1)))

        assertEquals(listOf(HUA, YUN, MING), document.appliedTo(people).map { it.id })
        assertEquals(listOf(HUA, MING, YUN), document.ordered(listOf(MING, HUA, YUN)))
        assertEquals(listOf(MING, YUN), document.ordered(listOf(MING, YUN)))
    }

    @Test
    fun `keeping entries keeps the order and the own nickname`() {
        val document = PenPalsDocument(
            penPals = mapOf(MING to entry(nickname = "阿明", nicknameAt = 1), HUA to entry(nickname = "小華", nicknameAt = 1)),
            order = Stamped(listOf(HUA, MING), at(1)),
            ownNickname = Stamped("我", at(1)),
        )

        val kept = document.keepingEntries(setOf(MING))

        assertEquals(setOf(MING), kept.penPals.keys)
        assertEquals(document.order, kept.order)
        assertEquals(document.ownNickname, kept.ownNickname)
        assertTrue(document.keepingEntries(emptySet()).penPals.isEmpty())
    }
}
