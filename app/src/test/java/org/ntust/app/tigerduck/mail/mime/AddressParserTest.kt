package org.ntust.app.tigerduck.mail.mime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.mail.model.MailAddress

class AddressParserTest {
    @Test
    fun `display name in encoded words is decoded`() {
        assertEquals(
            listOf(MailAddress("中文", "b1xxxxxxx@mail.ntust.edu.tw")),
            AddressParser.parseList("\"=?utf-8?B?5Lit5paH?=\" <b1xxxxxxx@mail.ntust.edu.tw>"),
        )
    }

    @Test
    fun `lists split on commas outside quotes and brackets`() {
        val parsed = AddressParser.parseList("\"Wang, Da\" <a@x.tw>, b@y.tw; C <c@z.tw>")
        assertEquals(
            listOf(MailAddress("Wang, Da", "a@x.tw"), MailAddress(null, "b@y.tw"), MailAddress("C", "c@z.tw")),
            parsed,
        )
    }

    @Test
    fun `invalid entries are skipped`() {
        assertEquals(listOf(MailAddress(null, "ok@x.tw")), AddressParser.parseList("nonsense, ok@x.tw, <also bad>"))
        assertNull(AddressParser.parseOne("   "))
    }

    @Test
    fun `quoted-pairs are undone in one left-to-right pass`() {
        // On the wire, the name `Wang\Da` is written with the backslash escaped.
        assertEquals(MailAddress("Wang\\Da", "a@x.tw"), AddressParser.parseOne("\"Wang\\\\Da\" <a@x.tw>"))
        assertEquals(MailAddress("say \"hi\"", "a@x.tw"), AddressParser.parseOne("\"say \\\"hi\\\"\" <a@x.tw>"))
        // The `\` an escaped backslash produces must never act as an escape itself:
        // `\\` then `\"` is a backslash followed by a quote, not an escaped quote.
        assertEquals(MailAddress("A\\\"B", "a@x.tw"), AddressParser.parseOne("\"A\\\\\\\"B\" <a@x.tw>"))
    }

    @Test
    fun `address shape check`() {
        assertTrue(AddressParser.looksLikeAddress("b1@mail.ntust.edu.tw"))
        assertFalse(AddressParser.looksLikeAddress("b1@localhost"))
        assertFalse(AddressParser.looksLikeAddress("a b@x.tw"))
    }

    @Test
    fun `a non-ASCII address still parses -- only compose rejects it for sending`() {
        // An incoming header with a non-ASCII local part or domain must still show a sender:
        // rejecting it here would hide the mail's "From" behind "no sender". ComposeRules is
        // what refuses to send to one (the school server has no SMTPUTF8).
        assertTrue(AddressParser.looksLikeAddress("中文@x.tw"))
        assertTrue(AddressParser.looksLikeAddress("a@中文.tw"))
        assertEquals(MailAddress(null, "中文@x.tw"), AddressParser.parseOne("中文@x.tw"))
        assertEquals(MailAddress("王小明", "a@中文.tw"), AddressParser.parseOne("王小明 <a@中文.tw>"))
    }

    @Test
    fun `a bare local part keeps the display name and no address`() {
        // Mail2000's delivery-failure notices, verbatim: MAILER-DAEMON has no @domain, so there
        // is no address to keep, but dropping the whole mailbox showed every bounce as
        // "(no sender)" instead of "Mail Deliver System".
        val from = AddressParser.parseOne("\"Mail Deliver System\" <MAILER-DAEMON>")
        assertEquals(MailAddress("Mail Deliver System", ""), from)
        assertFalse("the token must never be usable as an address", from!!.isRoutable)
        assertEquals("Mail Deliver System", from.display)
        assertEquals(listOf(from), AddressParser.parseList("\"Mail Deliver System\" <MAILER-DAEMON>"))
    }

    @Test
    fun `a malformed mailbox with nothing to show is still skipped`() {
        assertNull(AddressParser.parseOne("<MAILER-DAEMON>"))
        assertNull(AddressParser.parseOne("<also bad>"))
        assertNull(AddressParser.parseOne("MAILER-DAEMON"))
    }

    @Test
    fun `a group's members are all listed, without its name`() {
        assertEquals(
            listOf("a@x.tw", "b@x.tw", "Cat <c@x.tw>", "d@x.tw"),
            AddressParser.listTokens("Team: a@x.tw, b@x.tw; Cat <c@x.tw>, Others: d@x.tw;"),
        )
        assertEquals(listOf("a@x.tw", "b@x.tw"), AddressParser.parseList("Team: a@x.tw, b@x.tw;").map { it.address })
        assertEquals(emptyList<String>(), AddressParser.listTokens("undisclosed-recipients:;"))
        assertEquals(listOf("\"Lab; 3: TA\" <a@x.tw>", "b@x.tw"), AddressParser.listTokens("\"Lab; 3: TA\" <a@x.tw>, b@x.tw"))
    }

    @Test
    fun `no recipient of a header is lost to a comment, a group or a mark in a name`() {
        fun tokens(header: String) = AddressParser.listTokens(header)
        // What a comment holds separates nothing and names no group.
        assertEquals(listOf("Alice <alice@x.tw> (office: east)", "b@x.tw"), tokens("Alice <alice@x.tw> (office: east), Team: b@x.tw;"))
        assertEquals(listOf("a@x.tw (lab (3: east; west), TA)", "b@x.tw"), tokens("a@x.tw (lab (3: east; west), TA), T: b@x.tw;"))
        assertEquals(listOf("a@x.tw (a \\) b: c, d)", "b@x.tw"), tokens("a@x.tw (a \\) b: c, d), T: b@x.tw;"))
        assertEquals(listOf("\"Lab: 3\" <a@x.tw>", "b@x.tw"), tokens("\"Lab: 3\" <a@x.tw>, T: b@x.tw;"))
        assertEquals(listOf("a@x.tw", "b@x.tw", "c@x.tw"), tokens("Team (all: us): a@x.tw; b@x.tw, c@x.tw"))
        assertEquals(listOf("a@x.tw"), tokens("Nobody:;, a@x.tw"))
        // No `;` ends it: its first member cannot be read, and is still there to correct.
        assertEquals(listOf("Team: a@x.tw", "b@x.tw"), tokens("Team: a@x.tw, b@x.tw"))
        // What stands before a colon and holds an address is no group's name.
        assertEquals(listOf("Alice <alice@x.tw> office: east", "b@x.tw"), tokens("Alice <alice@x.tw> office: east, T: b@x.tw;"))
        assertEquals(listOf("a@x.tw: b@x.tw", "c@x.tw"), tokens("a@x.tw: b@x.tw; c@x.tw"))
        // One never closed is no comment, and takes no one after it along.
        assertEquals(listOf("Al (b <a@x.tw>", "b@x.tw", "c@x.tw"), tokens("Al (b <a@x.tw>, T: b@x.tw, c@x.tw;"))
    }

    @Test
    fun `an address is read past its comments, never out of one`() {
        assertEquals(MailAddress("Alice", "a@x.tw"), AddressParser.parseOne("Alice <a@x.tw> (was <old@x.tw>)"))
        assertEquals(MailAddress(null, "a@x.tw"), AddressParser.parseOne("a@x.tw (Alice)"))
        assertEquals("a name's own keeps showing", MailAddress("Alice (TA)", "a@x.tw"), AddressParser.parseOne("Alice (TA) <a@x.tw>"))
    }

    /** The sender shown, its "external" badge and the warnings all go by this address. */
    @Test
    fun `a name that holds another address, encoded or quoted, never becomes the sender's`() {
        val name = "Dean\" <dean@mail.ntust.edu.tw>, \"x"
        val word = "=?UTF-8?B?" + java.util.Base64.getEncoder().encodeToString(name.toByteArray()) + "?="
        for (header in listOf("$word <a@evil.example>", "\"$word\" <a@evil.example>")) {
            val from = AddressParser.parseList(header).single()
            assertEquals("a@evil.example", from.address)
            // And as a reply writes it and sending reads it back.
            val again = org.ntust.app.tigerduck.mail.compose.ComposeRules.formatRecipients(listOf(from))
            assertEquals(listOf("a@evil.example"), AddressParser.parseList(again).map { it.address })
        }
        // A quoted part before the @ is no address the app takes: it shows none, rather than the one inside.
        val quoted = "\"dean@mail.ntust.edu.tw, x\"@evil.example"
        assertEquals(emptyList<MailAddress>(), AddressParser.parseList(quoted))
        assertEquals(listOf(MailAddress("Dean", "")), AddressParser.parseList("Dean <$quoted>"))
    }
}
