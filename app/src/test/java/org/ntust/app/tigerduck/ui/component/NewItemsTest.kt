package org.ntust.app.tigerduck.ui.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.ui.screen.mail.MailPlace

/** Which of a list's items fade in, by the iPhone's rules (`NewItemsTests.swift`). */
class NewItemsTest {
    private val items = NewItems<Int>()

    private fun arrived(vararg ids: Int, list: String = "incomplete", isNew: (Int, Set<Int>) -> Boolean = { _, _ -> true }) =
        items.arrivedIn(ids.toList(), list, isNew)

    @Test
    fun `an item that joins a list is new until the list changes again`() {
        assertEquals("a first load", emptySet<Int>(), arrived(1, 2))
        assertEquals(setOf(3), arrived(3, 1, 2))
        assertEquals("drawn again", setOf(3), arrived(3, 1, 2))
        assertEquals(emptySet<Int>(), arrived(1, 2))
    }

    @Test
    fun `one that joins a list whose last one left is new, unlike a first load's and one that comes back`() {
        assertEquals(emptySet<Int>(), arrived())
        assertEquals("a first load", emptySet<Int>(), arrived(1))
        arrived()
        assertEquals(setOf(2), arrived(1, 2))
        assertEquals("another filter", emptySet<Int>(), arrived(list = "all"))
        assertEquals(emptySet<Int>(), arrived(2, list = "all"))
    }

    @Test
    fun `a filter's other items, another list's and those only read later are not new`() {
        arrived(1, 2)
        assertEquals(emptySet<Int>(), arrived(1, 2, 3, list = "all"))
        arrived(1, 2)
        assertEquals(emptySet<Int>(), arrived(4, 5))
        assertEquals(emptySet<Int>(), arrived(4, 5, 6) { _, _ -> false })
    }

    @Test
    fun `a mail is new above the newest of its folder, not on an older page or in a folder read for the first time`() {
        val held = setOf(MailPlace("INBOX", 40), MailPlace("INBOX", 42), MailPlace("Sent", 90))
        assertTrue(MailPlace("INBOX", 43).arrivedAfter(held))
        assertFalse(MailPlace("INBOX", 41).arrivedAfter(held))
        assertFalse(MailPlace("Archive", 7).arrivedAfter(held))
    }
}
