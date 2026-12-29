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
}
