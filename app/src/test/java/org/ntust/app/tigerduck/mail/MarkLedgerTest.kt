package org.ntust.app.tigerduck.mail

import org.junit.Assert.assertEquals
import org.junit.Test

/** Read-your-writes' marks (#840), kept only while a read that began before them is under way. */
class MarkLedgerTest {
    private val me = "b10000001@mail.ntust.edu.tw"

    @Test
    fun `a mark stands over a read begun before it, and is let go once no such read is under way`() {
        val before = MarkLedger.begin()
        MarkLedger.record(me, "INBOX", 7, listOf(1L), seen = true)
        val after = MarkLedger.begin()

        assertEquals(mapOf(1L to true), MarkLedger.markedSince(before.since, me, "INBOX", 7))
        assertEquals("another version names another mail", emptyMap<Long, Boolean>(), MarkLedger.markedSince(before.since, me, "INBOX", 8))
        assertEquals(emptyMap<Long, Boolean>(), MarkLedger.markedSince(after.since, me, "INBOX", 7))

        MarkLedger.end(before)
        assertEquals("only a read begun after it is left", 0, MarkLedger.size)
        MarkLedger.end(after)
        // With no read under way, a mark is not kept at all.
        MarkLedger.record(me, "INBOX", 7, listOf(2L), seen = true)
        assertEquals(0, MarkLedger.size)
    }

    @Test
    fun `a sign-out forgets every mark`() {
        MarkLedger.reading { since ->
            MarkLedger.record(me, "INBOX", 7, listOf(1L), seen = false)
            MarkLedger.clear()
            assertEquals(emptyMap<Long, Boolean>(), MarkLedger.markedSince(since, me, "INBOX", 7))
        }
    }
}
