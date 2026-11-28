package org.ntust.app.tigerduck.weblogin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A TigerDuck Web sign-in link, `https://share.tigerduck.app/WEBLOGIN#<code>`, as scanned or typed. */
class WebLoginLinkTest {
    // 43 base64url characters, as the backend's codes are, in both letter cases.
    private val code = "aB3_-xYz09QwErTyUiOpAsDfGhJkLzXcVbNm1234567"

    private fun codeOf(text: String) = (WebLoginLink.read(text) as WebLoginLink.Code).code.value

    @Test
    fun `a sign-in link gives its code as written`() {
        assertEquals(code, codeOf("https://share.tigerduck.app/WEBLOGIN#$code"))
        // As a scanner may hand it over, with the whitespace around it.
        assertEquals(code, codeOf("  https://share.tigerduck.app/WEBLOGIN#$code\n"))
    }

    @Test
    fun `the host and the type read in any letter case, and the code keeps its own`() {
        assertEquals(code, codeOf("HTTPS://SHARE.TIGERDUCK.APP/WEBLOGIN#$code"))
        assertEquals(code, codeOf("https://Share.TigerDuck.app/WebLogin#$code"))
        assertEquals(code, codeOf("https://share.tigerduck.app/weblogin/#$code"))
        assertEquals(code, codeOf("share.tigerduck.app/weblogin#$code"))
    }

    @Test
    fun `a query a chat app tags on is dropped`() {
        assertEquals(code, codeOf("https://share.tigerduck.app/WEBLOGIN?fbclid=abc#$code"))
    }

    @Test
    fun `no fragment, an empty one or one no pairing has is an invalid code`() {
        assertEquals(WebLoginLink.Invalid, WebLoginLink.read("https://share.tigerduck.app/WEBLOGIN"))
        assertEquals(WebLoginLink.Invalid, WebLoginLink.read("https://share.tigerduck.app/WEBLOGIN#"))
        assertEquals(WebLoginLink.Invalid, WebLoginLink.read("https://share.tigerduck.app/WEBLOGIN#not a code"))
        assertEquals(WebLoginLink.Invalid, WebLoginLink.read("https://share.tigerduck.app/WEBLOGIN#" + "a".repeat(129)))
    }

    @Test
    fun `a class table link, another type, another host or other text is not a sign-in link`() {
        assertNull(WebLoginLink.read("HTTPS://SHARE.TIGERDUCK.APP/CLASSTABLE/1ABCDEF"))
        assertNull(WebLoginLink.read("https://share.tigerduck.app/WEBLOGINX#$code"))
        assertNull(WebLoginLink.read("https://share.tigerduck.app/WEBLOGIN/more#$code"))
        assertNull(WebLoginLink.read("https://share.tigerduck.app.example.com/WEBLOGIN#$code"))
        assertNull(WebLoginLink.read("https://example.com/WEBLOGIN#$code"))
        assertNull(WebLoginLink.read("hello"))
    }

    @Test
    fun `a share link of any type is one, and other text is not`() {
        assertTrue(WebLoginLink.isShareLink("HTTPS://SHARE.TIGERDUCK.APP/CLASSTABLE/1ABCDEF"))
        assertTrue(WebLoginLink.isShareLink("share.tigerduck.app/OTHER/x"))
        assertFalse(WebLoginLink.isShareLink("https://share.tigerduck.app.example.com/CLASSTABLE/1"))
        assertFalse(WebLoginLink.isShareLink("https://example.com"))
    }

    @Test
    fun `the code is left out of every printed form`() {
        val link = WebLoginLink.read("https://share.tigerduck.app/WEBLOGIN#$code")!!
        assertFalse(link.toString().contains(code))
        assertFalse((link as WebLoginLink.Code).code.toString().contains(code))
        assertFalse(WebLoginRequest.Link(link).toString().contains(code))
    }
}
