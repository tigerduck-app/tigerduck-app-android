package org.ntust.app.tigerduck.mail.imap

import jakarta.mail.Flags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The `UID STORE` a batch of mark-reads sends: its UID set names those UIDs and no other. */
class UidStoreTest {
    @Test
    fun `consecutive UIDs make a range, and the set comes in ascending order`() {
        assertEquals("3,5:7,10", uidSet(listOf(10L, 6L, 3L, 5L, 7L)))
        assertEquals("42", uidSet(listOf(42L)))
        assertEquals("1:2", uidSet(listOf(2L, 1L, 2L)))
    }

    @Test
    fun `a range takes no UID between two that are not in the batch`() {
        assertEquals("1,3,5", uidSet(listOf(5L, 1L, 3L)))
    }

    @Test
    fun `the command marks read with +FLAGS and unread with -FLAGS`() {
        assertEquals("UID STORE 1,3:5 +FLAGS (\\Seen)", seenStore(listOf(4L, 1L, 3L, 5L), seen = true))
        assertEquals("UID STORE 8 -FLAGS (\\Seen)", seenStore(listOf(8L), seen = false))
    }

    @Test
    fun `the flag command flags with +FLAGS and unflags with -FLAGS`() {
        assertEquals("UID STORE 1,3:5 +FLAGS (\\Flagged)", flaggedStore(listOf(4L, 1L, 3L, 5L), flagged = true))
        assertEquals("UID STORE 8 -FLAGS (\\Flagged)", flaggedStore(listOf(8L), flagged = false))
    }

    /** RFC 3501 §7.1: a folder keeps a flag its PERMANENTFLAGS name, or any flag under `\*` (Angus' USER). */
    @Test
    fun `a folder keeps Flagged only when its PERMANENTFLAGS name it or the wildcard`() {
        assertTrue(keepsFlagged(Flags(Flags.Flag.FLAGGED)))
        assertTrue(keepsFlagged(Flags(Flags.Flag.USER)))
        assertFalse("a folder that keeps only Seen and Deleted", keepsFlagged(Flags().apply { add(Flags.Flag.SEEN); add(Flags.Flag.DELETED) }))
        assertFalse("an EXAMINE lists none", keepsFlagged(Flags()))
        assertFalse(keepsFlagged(null))
    }
}
