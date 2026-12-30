package org.ntust.app.tigerduck.mail.compose

import org.junit.Assert.assertEquals
import org.junit.Test

class DraftRecipientsTest {
    @Test
    fun `those that can be read come first, the others stay last, and none is dropped`() {
        val read = DraftRecipients.ofHeaders(
            to = "wrong, Team: a@x.tw, \r\n =?UTF-8?B?546L5aSn5piO?= <b@x.tw>;, Postmaster <root>",
            cc = null,
            bcc = "c@x.tw",
        )
        assertEquals(listOf("a@x.tw", "王大明 <b@x.tw>", "wrong", "Postmaster <root>"), read.to)
        assertEquals(emptyList<String>(), read.cc)
        assertEquals(listOf("c@x.tw"), read.bcc)
    }

    @Test
    fun `a name that needs quotes reads back as one recipient`() {
        assertEquals(listOf("\"Wang, Amy\" <a@x.tw>"), DraftRecipients.ofHeaders("\"Wang, Amy\" <a@x.tw>", null, null).to)
    }

    private fun to(header: String) = DraftRecipients.ofHeaders(header, null, null).to
    private fun sendable(header: String) = to(header).mapNotNull { ComposeRules.sendableAddress(it)?.address }

    @Test
    fun `a group's name may hold an address in a comment or in quotes, and it is no recipient`() {
        assertEquals(listOf("actual@x.tw"), to("Team (was old@x.tw): actual@x.tw;"))
        assertEquals(listOf("actual@x.tw"), to("Team (was <old@x.tw>): actual@x.tw;"))
        assertEquals(listOf("actual@x.tw"), to("\"a@b.tw\" : actual@x.tw;"))
        assertEquals(listOf("actual@x.tw", "c@x.tw"), to("\"Lab <a@b.tw>\" : actual@x.tw;, c@x.tw"))
    }

    @Test
    fun `an address in a comment or in a quoted name is never the one written to`() {
        assertEquals(emptyList<String>(), sendable("someone (was <old@x.tw>)"))
        assertEquals(emptyList<String>(), sendable("\"Al <old@x.tw>\""))
        assertEquals(listOf("new@x.tw"), sendable("<new@x.tw> \"was <old@x.tw>\""))
    }

    @Test
    fun `an entry that may stand for two recipients is left to correct, not read as one of them`() {
        for (header in listOf("Al <a@x.tw> Bob <b@x.tw>", "<a@x.tw> b@x.tw")) {
            assertEquals(listOf(header), to(header))
            assertEquals(emptyList<String>(), sendable(header))
        }
    }

    @Test
    fun `an address before the brackets is another recipient, unless it is the same one as its own name`() {
        assertEquals(emptyList<String>(), sendable("a@x.tw Bob <b@x.tw>"))
        assertEquals(emptyList<String>(), sendable("a@x.tw <b@x.tw>"))
        assertEquals(emptyList<String>(), sendable("a@x.tw\tBob <b@x.tw>"))
        assertEquals(listOf("a@x.tw"), sendable("A@x.tw <a@x.tw>"))
        assertEquals(listOf("b@x.tw"), sendable("\"a@x.tw\" (a@x.tw) <b@x.tw>"))
        assertEquals(listOf("b@x.tw"), sendable("Bob @ Lab <b@x.tw>"))
    }

    @Test
    fun `a quote or a bracket nobody closed takes no one after it along`() {
        assertEquals(listOf("a@x.tw", "b@x.tw"), sendable("Al \"x <a@x.tw>, b@x.tw"))
        assertEquals(listOf("a@x.tw", "b@x.tw"), sendable("O\"Brien <a@x.tw>, \"Bob\" <b@x.tw>"))
        assertEquals(listOf("Bob <b@x.tw>", "Al <a@x.tw"), to("Al <a@x.tw, Bob <b@x.tw>"))
    }
}
