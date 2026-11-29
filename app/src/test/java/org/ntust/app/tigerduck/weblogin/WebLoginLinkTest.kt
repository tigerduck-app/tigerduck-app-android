package org.ntust.app.tigerduck.weblogin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.AppUrls

/**
 * A TigerDuck Web sign-in link, `<site>/WEBLOGIN#<code>`, as scanned or typed: the site is the one
 * whose page showed the QR code, `https://web.tigerduck.app` for a release build.
 */
class WebLoginLinkTest {
    // 43 base64url characters, as the backend's codes are, in both letter cases.
    private val code = "aB3_-xYz09QwErTyUiOpAsDfGhJkLzXcVbNm1234567"

    private val site = "https://web.tigerduck.app"

    private fun read(text: String, site: String = this.site) = WebLoginLink.read(text, site)

    private fun codeOf(text: String, site: String = this.site) = (read(text, site) as WebLoginLink.Code).code.value

    @Test
    fun `a sign-in link gives its code as written`() {
        assertEquals(code, codeOf("https://web.tigerduck.app/WEBLOGIN#$code"))
        // As a scanner may hand it over, with the whitespace around it.
        assertEquals(code, codeOf("  https://web.tigerduck.app/WEBLOGIN#$code\n"))
    }

    @Test
    fun `the host and the path read in any letter case, and the code keeps its own`() {
        assertEquals(code, codeOf("HTTPS://WEB.TIGERDUCK.APP/WEBLOGIN#$code"))
        assertEquals(code, codeOf("https://Web.TigerDuck.app/WebLogin#$code"))
        assertEquals(code, codeOf("https://web.tigerduck.app/weblogin/#$code"))
        assertEquals(code, codeOf("web.tigerduck.app/weblogin#$code"))
    }

    @Test
    fun `a query a chat app tags on is dropped`() {
        assertEquals(code, codeOf("https://web.tigerduck.app/WEBLOGIN?fbclid=abc#$code"))
    }

    @Test
    fun `no fragment, an empty one or one no pairing has is an invalid code`() {
        assertEquals(WebLoginLink.Invalid, read("https://web.tigerduck.app/WEBLOGIN"))
        assertEquals(WebLoginLink.Invalid, read("https://web.tigerduck.app/WEBLOGIN#"))
        assertEquals(WebLoginLink.Invalid, read("https://web.tigerduck.app/WEBLOGIN#not a code"))
        assertEquals(WebLoginLink.Invalid, read("https://web.tigerduck.app/WEBLOGIN#" + "a".repeat(129)))
    }

    @Test
    fun `a share link, another path, another host or other text is not a sign-in link`() {
        assertNull(read("HTTPS://SHARE.TIGERDUCK.APP/CLASSTABLE/1ABCDEF"))
        // The share host carries no sign-in: the web's QR code names the web's own site.
        assertNull(read("https://share.tigerduck.app/WEBLOGIN#$code"))
        assertNull(read("https://web.tigerduck.app/WEBLOGINX#$code"))
        assertNull(read("https://web.tigerduck.app/WEBLOGIN/more#$code"))
        assertNull(read("https://web.tigerduck.app.example.com/WEBLOGIN#$code"))
        assertNull(read("https://example.com/WEBLOGIN#$code"))
        assertNull(read("hello"))
    }

    @Test
    fun `a local site reads the links on its own host and port alone`() {
        val local = "http://localhost:5173"
        assertEquals(code, codeOf("http://localhost:5173/WEBLOGIN#$code", local))
        assertEquals(code, codeOf("http://localhost:5173/WEBLOGIN#$code", "$local/"))
        assertNull(read("http://localhost:5174/WEBLOGIN#$code", local))
        assertNull(read("http://localhost/WEBLOGIN#$code", local))
        // A debug build takes no production code to its local backend.
        assertNull(read("https://web.tigerduck.app/WEBLOGIN#$code", local))
    }

    @Test
    fun `the build's own site is the one read`() {
        assertEquals(code, (WebLoginLink.read("${AppUrls.WEB}/WEBLOGIN#$code") as WebLoginLink.Code).code.value)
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
        val link = read("https://web.tigerduck.app/WEBLOGIN#$code")!!
        assertFalse(link.toString().contains(code))
        assertFalse((link as WebLoginLink.Code).code.toString().contains(code))
        assertFalse(WebLoginRequest.Link(link).toString().contains(code))
    }
}
