package org.ntust.app.tigerduck.penpal

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.ntust.app.tigerduck.data.sharing.ImportedPerson.Placement
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.HUA
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.at
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.entry
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.push.Stamped

/** The `pen_pals` document's JSON, as iOS's PenPalsDocumentTests read and write it. */
class PenPalsWireTest {

    @Test
    fun `the document is written as the backend and the iPhone read it, keys sorted and pairing IDs in lower case`() {
        val document = PenPalsDocument()
            .withNickname("阿明", MING.uppercase(), at(1))
            .withSection("other", MING, at(2))
            .recorded(listOf(penPal(HUA), penPal(MING, "阿明", placement = Placement.OTHER)), at(3))
            .withOwnNickname("小華", at(4))

        assertEquals(
            """{"order":{"at":"${at(3).text}","ids":["$HUA","$MING"]},""" +
                """"own":{"nickname":"小華","nickname_at":"${at(4).text}"},""" +
                """"pen_pals":{"$MING":{"nickname":"阿明","nickname_at":"${at(1).text}","section":"other","section_at":"${at(2).text}"}}}""",
            PenPalsWire.json(document).toString(),
        )
        assertEquals(document, PenPalsWire.read(PenPalsWire.json(document)))
        assertEquals(document, PenPalsWire.read(PenPalsWire.json(document).toString()))
    }

    @Test
    fun `entries come out sorted by pairing ID, and an empty document still names its pen pals`() {
        val document = PenPalsDocument(penPals = mapOf(HUA to entry(nickname = "小華", nicknameAt = 1), MING to entry(section = "other", sectionAt = 2)))

        assertEquals(listOf(MING, HUA), PenPalsWire.json(document).getAsJsonObject("pen_pals").keySet().toList())
        assertEquals("""{"pen_pals":{}}""", PenPalsWire.json(PenPalsDocument()).toString())
    }

    @Test
    fun `a value without its time, of the wrong type or under an ID in upper case is read as far as it can be`() {
        val document = PenPalsWire.read(
            """
            {"pen_pals": {"${MING.uppercase()}": {"nickname": "阿明", "nickname_at": "2026-12-09T02:00:00.123456+00:00", "section": "other"},
                          "$HUA": {"nickname": 7, "nickname_at": "2026-12-09T02:00:00.000Z"}},
             "order": {"ids": ["${MING.uppercase()}"], "at": "never"}, "own": "?"}
            """,
        )

        assertEquals(setOf(MING), document.penPals.keys)
        assertEquals("阿明", document.penPals[MING]?.nickname?.value)
        assertEquals("2026-12-09T02:00:00.123456+00:00", document.penPals[MING]?.nickname?.at?.text)
        assertNull(document.penPals[MING]?.section)
        assertNull(document.order)
        assertNull(document.ownNickname)
    }

    @Test
    fun `an ID in two cases takes each value from the one that set it later`() {
        val twice = PenPalsWire.read(
            """
            {"pen_pals": {"${MING.uppercase()}": {"nickname": "old", "nickname_at": "2026-12-09T02:00:00.000Z"},
                          "$MING": {"nickname": "new", "nickname_at": "2026-12-09T03:00:00.000Z"},
                          "${MING.replaceFirst("f", "F")}": {"section": "other", "section_at": "2026-12-09T01:00:00.000Z"}}}
            """,
        )

        assertEquals(setOf(MING), twice.penPals.keys)
        assertEquals("new", twice.penPals[MING]?.nickname?.value)
        assertEquals("other", twice.penPals[MING]?.section?.value)
    }

    @Test
    fun `the order is read in lower case, and one with an ID that is not text is not read`() {
        val read = PenPalsWire.read("""{"order": {"ids": ["${HUA.uppercase()}", "$MING"], "at": "${at(1).text}"}}""")
        assertEquals(Stamped(listOf(HUA, MING), at(1)), read.order)

        assertNull(PenPalsWire.read("""{"order": {"ids": ["$HUA", 7], "at": "${at(1).text}"}}""").order)
        assertNull(PenPalsWire.read("""{"order": {"ids": "$HUA", "at": "${at(1).text}"}}""").order)
        assertNull(PenPalsWire.read("""{"order": {"ids": ["$HUA"]}}""").order)
    }

    @Test
    fun `the own nickname needs its time, and an entry that is not an object is skipped`() {
        val read = PenPalsWire.read(
            """{"own": {"nickname": "我", "nickname_at": "${at(2).text}"}, "pen_pals": {"$MING": "阿明", "$HUA": {"section": "other", "section_at": "${at(1).text}"}}}""",
        )

        assertEquals(Stamped("我", at(2)), read.ownNickname)
        assertEquals(setOf(HUA), read.penPals.keys)
        assertNull(PenPalsWire.read("""{"own": {"nickname": "我"}}""").ownNickname)
        assertEquals(PenPalsDocument(), PenPalsWire.read("""{"pen_pals": ["$MING"]}"""))
    }

    @Test
    fun `nothing readable is the empty document`() {
        assertEquals(PenPalsDocument(), PenPalsWire.read("[]"))
        assertEquals(PenPalsDocument(), PenPalsWire.read("not json {"))
        assertEquals(PenPalsDocument(), PenPalsWire.read(null as String?))
        assertEquals(PenPalsDocument(), PenPalsWire.read(JsonParser.parseString("{}").asJsonObject))
    }
}
