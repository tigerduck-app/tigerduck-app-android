package org.ntust.app.tigerduck.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Each mark's place among the marks of its mail (#840), held no longer than a mark or a change of it is. */
class IssuedMarksTest {
    private val marks = IssuedMarks()
    private val me = "b10000001@mail.ntust.edu.tw"

    @Test
    fun `a mark made after another outranks it, under the same version or where one knew none`() {
        marks.issue(me, "INBOX", 7, listOf(1L), seen = true, revision = 5)
        marks.issue(me, "INBOX", 7, listOf(1L), seen = false, revision = 6)
        marks.issue(me, "INBOX", null, listOf(2L), seen = true, revision = 8)

        assertEquals(false, marks.newerThan(me, "INBOX", 7, 1, 5))
        assertNull(marks.newerThan(me, "INBOX", 7, 1, 6))
        assertNull("another version names another mail", marks.newerThan(me, "INBOX", 8, 1, 5))
        assertEquals(true, marks.newerThan(me, "INBOX", 7, 2, 7))
        assertEquals(false, marks.newerThan(me, "INBOX", null, 1, 0))
        assertNull("another student's", marks.newerThan("b10000002@mail.ntust.edu.tw", "INBOX", 7, 1, 0))
    }

    @Test
    fun `a mail is let go once no mark of it is under way and no change of it queued`() {
        marks.issue(me, "INBOX", 7, listOf(1L, 2L), seen = true, revision = 5)
        marks.issue(me, "INBOX", 7, listOf(2L), seen = false, revision = 6)

        marks.done(me, "INBOX", listOf(1L, 2L), queued = setOf(Triple(me, "INBOX", 1L)))
        // 1 is queued still, 2 has a mark under way.
        assertEquals(2, marks.size)

        marks.done(me, "INBOX", listOf(2L), queued = setOf(Triple(me, "INBOX", 1L)))
        assertEquals(1, marks.size)

        // Once 1 has left the queue, the next mark to end lets it go too.
        marks.issue(me, "Sent", 7, listOf(9L), seen = true, revision = 7)
        marks.done(me, "Sent", listOf(9L), queued = emptySet())
        assertEquals(0, marks.size)
    }
}
