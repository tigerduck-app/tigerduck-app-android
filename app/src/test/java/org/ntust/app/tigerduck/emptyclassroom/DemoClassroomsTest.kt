package org.ntust.app.tigerduck.emptyclassroom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** The demo account's rooms from `assets/demo.json`, which the store reviewer sees in the finder. */
class DemoClassroomsTest {
    private val json = File("src/main/assets/demo.json").readText()

    @Test
    fun `the demo week gives rooms on a weekday and none on a weekend`() {
        val demo = requireNotNull(DemoClassrooms.parse(json, "en"))
        val wednesday = demo.usage(LocalDate.of(2026, 10, 14))

        assertTrue(wednesday.rooms.size >= 20)
        assertTrue(wednesday.rooms.all { it.slots.size == 14 })
        assertEquals("研揚大樓", wednesday.buildingNames["TR"])
        assertTrue(demo.usage(LocalDate.of(2026, 10, 17)).rooms.isEmpty())
    }

    @Test
    fun `the demo student's own classes sit in their rooms, in the language asked for`() {
        val en = requireNotNull(DemoClassrooms.parse(json, "en")).usage(LocalDate.of(2026, 10, 12))
        val zh = requireNotNull(DemoClassrooms.parse(json, "zh")).usage(LocalDate.of(2026, 10, 12))

        // Marketing Data Science meets in MA-519 on Mondays at periods 2 to 4.
        assertEquals(RoomSlotUse.Course("Marketing Data Science", "Yeh Shu-Hao"), en.rooms.first { it.room == "MA-519" }.slots[1])
        assertEquals(RoomSlotUse.Course("行銷資料科學", "葉書豪"), zh.rooms.first { it.room == "MA-519" }.slots[3])
        assertEquals(RoomSlotUse.Booked, en.rooms.first { it.room == "MA-519" }.slots[7])
        assertEquals(RoomSlotUse.Free, en.rooms.first { it.room == "MA-519" }.slots[0])
    }

    @Test
    fun `a file without the section has no demo rooms`() {
        assertNull(DemoClassrooms.parse("{}", "en"))
    }
}
